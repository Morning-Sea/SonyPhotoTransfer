package com.morningsea.sonytransfer.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.morningsea.sonytransfer.local.LocalMediaItem

/**
 * Opens a local photo, RAW, or video in the device's default viewer/player or system chooser.
 * Grants temporary read URI permission cleanly for both MediaStore and SAF documents.
 */
fun openMediaExternally(
    context: Context,
    uriString: String,
    mimeType: String,
    forceChooser: Boolean,
    chooserTitle: String
): Boolean {
    return try {
        val uri = Uri.parse(uriString)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, "media", uri)
        }
        val targetIntent = if (forceChooser) {
            Intent.createChooser(viewIntent, chooserTitle)
        } else {
            viewIntent
        }
        context.startActivity(targetIntent)
        true
    } catch (_: Exception) {
        false
    }
}

/**
 * Shares one or more local media items via the Android system share sheet.
 */
fun shareMediaItems(
    context: Context,
    items: List<LocalMediaItem>,
    chooserTitle: String
): Boolean {
    if (items.isEmpty()) return false
    return try {
        val uris = ArrayList<Uri>(items.size)
        var hasImage = false
        var hasVideo = false
        for (item in items) {
            uris.add(Uri.parse(item.uriString))
            if (item.isVideo) hasVideo = true else hasImage = true
        }
        val resolvedMime = when {
            items.size == 1 -> items.first().mimeType.ifBlank { "*/*" }
            hasImage && !hasVideo -> "image/*"
            hasVideo && !hasImage -> "video/*"
            else -> "*/*"
        }

        val shareIntent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = resolvedMime
                putExtra(Intent.EXTRA_STREAM, uris.first())
                clipData = ClipData.newUri(context.contentResolver, "media", uris.first())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            val clip = ClipData.newUri(context.contentResolver, "media", uris.first()).apply {
                for (i in 1 until uris.size) {
                    addItem(ClipData.Item(uris[i]))
                }
            }
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = resolvedMime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        context.startActivity(Intent.createChooser(shareIntent, chooserTitle))
        true
    } catch (_: Exception) {
        false
    }
}
