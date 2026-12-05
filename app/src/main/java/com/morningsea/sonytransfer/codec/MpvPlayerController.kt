package com.morningsea.sonytransfer.codec

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.Surface
import dev.jdtech.mpv.MPVLib
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "MpvPlayerCtrl"

data class MpvPlaybackState(
    val isReady: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val hwModeAuto: Boolean = true,
    val hwdecCurrent: String = "",
    val videoCodec: String = "",
    val audioCodec: String = "",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val errorMessage: String? = null
)

/**
 * Clean lifecycle wrapper around `MPVLib` for playing local `content://` videos via `fdclose://`
 * with live hardware/software decoder fallback and non-blocking `StateFlow` updates.
 */
class MpvPlayerController : MPVLib.EventObserver, MPVLib.LogObserver {

    private val _state = MutableStateFlow(MpvPlaybackState())
    val state: StateFlow<MpvPlaybackState> = _state.asStateFlow()

    @Volatile
    private var mpv: MPVLib? = null
    @Volatile
    private var surfaceAttached = false
    @Volatile
    private var pendingSurface: Surface? = null
    @Volatile
    private var pendingSurfaceSize: String? = null
    @Volatile
    private var pendingUri: Uri? = null
    @Volatile
    private var appContext: Context? = null
    private val released = AtomicBoolean(false)
    private val opLock = Any()

    fun initialize(context: Context, hwModeAuto: Boolean = true): Result<Unit> {
        val ctx = context.applicationContext
        appContext = ctx
        released.set(false)

        val loadRes = NativePackLoader.ensureLoaded(ctx, CodecCatalog.VIDEO_MPV_SPEC)
        if (loadRes.isFailure) {
            val err = loadRes.exceptionOrNull()?.message ?: "Failed to load video decoder pack"
            _state.update { it.copy(errorMessage = err) }
            return loadRes
        }

        val deferredSurface: Surface?
        val deferredUri: Uri?
        val initRes = synchronized(opLock) {
            if (mpv != null) return Result.success(Unit)
            try {
                val instance = MPVLib.create(ctx)
                    ?: return Result.failure(IllegalStateException("mpv_create returned null"))

                // Start with vo=null until Android SurfaceHolder delivers a valid ANativeWindow
                instance.setOptionString("vo", "null")
                instance.setOptionString("force-window", "yes")
                instance.setOptionString("keepaspect", "yes")
                instance.setOptionString("gpu-context", "android")
                instance.setOptionString("opengl-es", "yes")
                instance.setOptionString("ao", "audiotrack,opensles")
                instance.setOptionString("hwdec", if (hwModeAuto) "mediacodec-copy" else "no")
                instance.setOptionString("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1")
                instance.setOptionString("keep-open", "yes")
                instance.setOptionString("video-rotate", "auto")
                instance.setOptionString("framedrop", "vo")
                instance.setOptionString("vd-lavc-threads", "0")
                instance.setOptionString("audio-channels", "stereo")
                instance.setOptionString("demuxer-max-bytes", "32MiB")
                instance.setOptionString("demuxer-max-back-bytes", "8MiB")
                instance.requestLogMessages("warn")

                instance.init()
                instance.addObserver(this)
                instance.addLogObserver(this)

                instance.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
                instance.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
                instance.observeProperty("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
                instance.observeProperty("eof-reached", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
                instance.observeProperty("paused-for-cache", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
                instance.observeProperty("hwdec-current", MPVLib.MpvFormat.MPV_FORMAT_STRING)
                instance.observeProperty("video-codec", MPVLib.MpvFormat.MPV_FORMAT_STRING)
                instance.observeProperty("audio-codec-name", MPVLib.MpvFormat.MPV_FORMAT_STRING)
                instance.observeProperty("video-params/w", MPVLib.MpvFormat.MPV_FORMAT_INT64)
                instance.observeProperty("video-params/h", MPVLib.MpvFormat.MPV_FORMAT_INT64)

                mpv = instance
                deferredSurface = pendingSurface
                pendingSurface = null
                if (deferredSurface != null) {
                    instance.attachSurface(deferredSurface)
                    pendingSurfaceSize?.let { instance.setPropertyString("android-surface-size", it) }
                    instance.setPropertyString("vo", "gpu")
                    surfaceAttached = true
                    deferredUri = pendingUri
                    pendingUri = null
                } else {
                    deferredUri = null
                }

                _state.update {
                    it.copy(
                        isReady = true,
                        hwModeAuto = hwModeAuto,
                        errorMessage = null
                    )
                }
                Result.success(Unit)
            } catch (t: Throwable) {
                Log.e(TAG, "initialize failed: ${t.message}", t)
                _state.update { it.copy(errorMessage = t.message ?: "mpv init failed") }
                return Result.failure(t)
            }
        }
        if (deferredUri != null) {
            openUriInternal(deferredUri)
        }
        return initRes
    }

    fun attachSurface(surface: Surface) {
        val pendingToLoad: Uri?
        synchronized(opLock) {
            val instance = mpv
            if (instance == null) {
                pendingSurface = surface
                return
            }
            pendingSurface = null
            instance.attachSurface(surface)
            pendingSurfaceSize?.let { instance.setPropertyString("android-surface-size", it) }
            instance.setPropertyString("vo", "gpu")
            surfaceAttached = true
            pendingToLoad = pendingUri
            pendingUri = null
        }
        if (pendingToLoad != null) {
            openUriInternal(pendingToLoad)
        }
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val size = "${width}x${height}"
        synchronized(opLock) {
            pendingSurfaceSize = size
            val instance = mpv ?: return
            if (surfaceAttached) {
                instance.setPropertyString("android-surface-size", size)
            }
        }
    }

    fun detachSurface() {
        synchronized(opLock) {
            pendingSurface = null
            val instance = mpv ?: return
            if (!surfaceAttached) return
            surfaceAttached = false
            runCatching { instance.setPropertyString("vo", "null") }
            runCatching { instance.detachSurface() }
        }
    }

    fun openUri(context: Context, uri: Uri) {
        appContext = context.applicationContext
        val readyToOpen = synchronized(opLock) {
            if (mpv == null || !surfaceAttached) {
                pendingUri = uri
                false
            } else {
                true
            }
        }
        if (readyToOpen) {
            openUriInternal(uri)
        }
    }

    private fun openUriInternal(uri: Uri) {
        val ctx = appContext ?: return
        val instance = mpv ?: return
        var detachedFd = -1
        try {
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "r")
                ?: throw IllegalStateException("Cannot open video URI")
            detachedFd = pfd.detachFd()
            _state.update {
                it.copy(
                    isBuffering = true,
                    isEnded = false,
                    positionSec = 0.0,
                    errorMessage = null
                )
            }
            val fdTarget = "fdclose://$detachedFd"
            detachedFd = -1 // mpv fdclose:// protocol now owns closing the fd
            instance.command(arrayOf("loadfile", fdTarget, "replace"))
            instance.setPropertyBoolean("pause", false)
        } catch (t: Throwable) {
            if (detachedFd >= 0) {
                runCatching { ParcelFileDescriptor.adoptFd(detachedFd).close() }
            }
            Log.e(TAG, "openUri failed for $uri: ${t.message}", t)
            _state.update {
                it.copy(
                    isBuffering = false,
                    errorMessage = t.message ?: "Failed to open video"
                )
            }
        }
    }

    fun togglePlayPause() {
        val instance = mpv ?: return
        val cur = _state.value
        if (cur.isEnded) {
            instance.command(arrayOf("seek", "0", "absolute"))
            instance.setPropertyBoolean("pause", false)
            _state.update { it.copy(isEnded = false, isPlaying = true) }
        } else {
            val nextPause = cur.isPlaying
            instance.setPropertyBoolean("pause", nextPause)
        }
    }

    fun pause() {
        val instance = mpv ?: return
        runCatching { instance.setPropertyBoolean("pause", true) }
    }

    fun seekTo(seconds: Double) {
        val instance = mpv ?: return
        val clamped = seconds.coerceAtLeast(0.0)
        instance.command(arrayOf("seek", clamped.toString(), "absolute"))
        _state.update { it.copy(positionSec = clamped, isEnded = false) }
    }

    fun seekRelative(deltaSeconds: Double) {
        val cur = _state.value
        val target = (cur.positionSec + deltaSeconds)
            .coerceIn(0.0, if (cur.durationSec > 0.0) cur.durationSec else Double.MAX_VALUE)
        seekTo(target)
    }

    fun toggleHardwareDecode() {
        val instance = mpv ?: return
        val nextAuto = !_state.value.hwModeAuto
        val mode = if (nextAuto) "mediacodec-copy" else "no"
        instance.setPropertyString("hwdec", mode)
        _state.update { it.copy(hwModeAuto = nextAuto) }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        // Detach event reference cleanly outside mpv_terminate_destroy's pthread_join deadlock zone
        val instance: MPVLib?
        synchronized(opLock) {
            instance = mpv
            mpv = null
            surfaceAttached = false
            pendingSurface = null
            pendingSurfaceSize = null
            pendingUri = null
        }
        if (instance != null) {
            runCatching { instance.removeObserver(this) }
            runCatching { instance.removeLogObserver(this) }
            runCatching { instance.setPropertyString("vo", "null") }
            runCatching { instance.detachSurface() }
            runCatching { instance.destroy() }
        }
    }

    // ── MPVLib.EventObserver (invoked on mpv event_thread — keep lock-free!) ───

    override fun event(eventId: Int) {
        when (eventId) {
            MPVLib.MpvEvent.MPV_EVENT_START_FILE -> {
                _state.update { it.copy(isBuffering = true, isEnded = false, errorMessage = null) }
            }
            MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
                _state.update { it.copy(isBuffering = false, errorMessage = null) }
            }
            MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
                _state.update { it.copy(isBuffering = false) }
            }
        }
    }

    override fun eventEndFile(reason: Int, error: Int) {
        when (reason) {
            MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_EOF -> {
                _state.update { it.copy(isPlaying = false, isBuffering = false, isEnded = true) }
            }
            MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR -> {
                _state.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = "Playback error ($error)"
                    )
                }
            }
        }
    }

    override fun eventProperty(property: String, value: Double) {
        when (property) {
            "time-pos" -> _state.update { it.copy(positionSec = value.coerceAtLeast(0.0)) }
            "duration" -> _state.update { it.copy(durationSec = value.coerceAtLeast(0.0)) }
        }
    }

    override fun eventProperty(property: String, value: Boolean) {
        when (property) {
            "pause" -> _state.update { it.copy(isPlaying = !value) }
            "eof-reached" -> _state.update { cur ->
                cur.copy(isEnded = value, isPlaying = if (value) false else cur.isPlaying)
            }
            "paused-for-cache" -> _state.update { it.copy(isBuffering = value) }
        }
    }

    override fun eventProperty(property: String, value: Long) {
        when (property) {
            "video-params/w" -> _state.update { it.copy(videoWidth = value.toInt().coerceAtLeast(0)) }
            "video-params/h" -> _state.update { it.copy(videoHeight = value.toInt().coerceAtLeast(0)) }
        }
    }

    override fun eventProperty(property: String, value: String) {
        when (property) {
            "hwdec-current" -> _state.update { it.copy(hwdecCurrent = value) }
            "video-codec" -> _state.update { it.copy(videoCodec = value) }
            "audio-codec-name" -> _state.update { it.copy(audioCodec = value) }
        }
    }

    override fun logMessage(prefix: String, level: Int, text: String) {
        if (level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_WARN) {
            Log.w(TAG, "[$prefix] ${text.trimEnd()}")
        }
    }
}
