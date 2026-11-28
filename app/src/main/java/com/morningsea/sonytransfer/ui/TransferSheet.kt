package com.morningsea.sonytransfer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morningsea.sonytransfer.R
import com.morningsea.sonytransfer.TransferStatus
import com.morningsea.sonytransfer.TransferTask
import com.morningsea.sonytransfer.UiState
import com.morningsea.sonytransfer.transfer.formatFileSize
import com.morningsea.sonytransfer.transfer.formatTransferSpeed

/**
 * Per-file transfer queue bottom sheet displaying live speed, remaining time (ETA),
 * automatic network-recovery status, and non-destructive pause/resume controls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferQueueSheet(
    state: UiState,
    formatEta: (Long?) -> String,
    onMinimize: () -> Unit,
    onRequestCancel: () -> Unit,
    onResumeRemaining: () -> Unit,
    onRetryFailed: () -> Unit,
    onRemoveQueued: (String) -> Unit,
    onClearDone: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tasks = state.transferTasks
    val completed = tasks.count { it.status == TransferStatus.COMPLETED }
    val failed = tasks.count { it.status == TransferStatus.FAILED }
    val pausedOrRemaining = tasks.count {
        it.status == TransferStatus.PAUSED || it.status == TransferStatus.FAILED || it.status == TransferStatus.QUEUED
    }

    ModalBottomSheet(
        onDismissRequest = onMinimize,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
        ) {
            // Sheet header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = when {
                        state.isTransferring && state.reconnectAttempt > 0 ->
                            stringResource(R.string.transfer_title_reconnecting, completed, tasks.size)
                        state.isTransferring ->
                            stringResource(R.string.transfer_title_active, completed, tasks.size)
                        pausedOrRemaining > 0 -> stringResource(R.string.transfer_title_paused)
                        else -> stringResource(R.string.transfer_title_done)
                    },
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onMinimize) {
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.transfer_minimize)
                    )
                }
            }

            // Overall summary card (speed + total ETA)
            if (state.isTransferring) {
                Spacer(Modifier.height(8.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.transfer_summary_speed,
                                    formatTransferSpeed(state.overallSpeedBytesPerSec)
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = stringResource(
                                    R.string.transfer_summary_eta,
                                    formatEta(state.overallEtaSeconds)
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        if (state.stopAfterCurrentRequested) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.transfer_stop_after_current_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Per-file transfer list
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(tasks, key = { it.item.fingerprint }) { task ->
                    TransferTaskRow(
                        task = task,
                        formatEta = formatEta,
                        onRemove = { onRemoveQueued(task.item.fingerprint) }
                    )
                }
            }

            // Action footer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (state.isTransferring) {
                    OutlinedButton(
                        onClick = onMinimize,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.transfer_minimize))
                    }
                    FilledTonalButton(
                        onClick = onRequestCancel,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                } else {
                    if (pausedOrRemaining > 0) {
                        Button(
                            onClick = onResumeRemaining,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (failed == pausedOrRemaining && failed > 0) {
                                    stringResource(R.string.transfer_retry_failed, failed)
                                } else {
                                    stringResource(R.string.transfer_resume_remaining, pausedOrRemaining)
                                }
                            )
                        }
                    }
                    if (failed > 0 && failed < pausedOrRemaining) {
                        FilledTonalButton(
                            onClick = onRetryFailed,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                        }
                    }
                    OutlinedButton(
                        onClick = onClearDone,
                        shape = RoundedCornerShape(14.dp),
                        modifier = if (pausedOrRemaining == 0) Modifier.fillMaxWidth() else Modifier
                    ) {
                        Text(
                            if (pausedOrRemaining == 0) stringResource(R.string.action_done)
                            else stringResource(R.string.transfer_clear_done)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferTaskRow(
    task: TransferTask,
    formatEta: (Long?) -> String,
    onRemove: () -> Unit
) {
    val containerColor = when (task.status) {
        TransferStatus.DOWNLOADING -> MaterialTheme.colorScheme.secondaryContainer
        TransferStatus.RECONNECTING -> MaterialTheme.colorScheme.tertiaryContainer
        TransferStatus.FAILED -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val (icon, tint) = when (task.status) {
                    TransferStatus.COMPLETED -> Icons.Default.CheckCircle to MaterialTheme.colorScheme.primary
                    TransferStatus.DOWNLOADING -> Icons.Default.Download to MaterialTheme.colorScheme.primary
                    TransferStatus.RECONNECTING -> Icons.Default.Sync to MaterialTheme.colorScheme.tertiary
                    TransferStatus.FAILED -> Icons.Default.Error to MaterialTheme.colorScheme.error
                    TransferStatus.PAUSED -> Icons.Default.PauseCircle to MaterialTheme.colorScheme.onSurfaceVariant
                    TransferStatus.QUEUED, TransferStatus.SKIPPED ->
                        Icons.Default.Schedule to MaterialTheme.colorScheme.onSurfaceVariant
                }
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.item.safeFilename,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when (task.status) {
                            TransferStatus.QUEUED -> "${stringResource(R.string.transfer_status_queued)} · ${formatFileSize(task.totalBytes)}"
                            TransferStatus.DOWNLOADING -> "${formatFileSize(task.bytesTransferred)} / ${formatFileSize(task.totalBytes)} (${(task.progress * 100).toInt()}%)"
                            TransferStatus.RECONNECTING -> stringResource(R.string.transfer_status_reconnecting)
                            TransferStatus.COMPLETED -> "${stringResource(R.string.transfer_status_completed)} · ${formatFileSize(task.totalBytes)}"
                            TransferStatus.FAILED -> task.errorMessage ?: stringResource(R.string.transfer_status_failed)
                            TransferStatus.PAUSED -> "${stringResource(R.string.transfer_status_paused)} · ${formatFileSize(task.totalBytes)}"
                            TransferStatus.SKIPPED -> stringResource(R.string.transfer_status_skipped)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (task.status == TransferStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (task.status == TransferStatus.QUEUED || task.status == TransferStatus.PAUSED || task.status == TransferStatus.FAILED) {
                    IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.action_cancel),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (task.status == TransferStatus.DOWNLOADING || task.status == TransferStatus.RECONNECTING) {
                Spacer(Modifier.height(10.dp))
                if (task.status == TransferStatus.RECONNECTING) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { task.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = formatTransferSpeed(task.speedBytesPerSec),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = formatEta(task.etaSeconds),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
        }
    }
}

/**
 * Anti-mistouch confirmation dialog.
 *
 * When the active file already has meaningful progress (>10% or >10MB), offers
 * "Stop After Current File" so users never waste a half-transferred 4K video.
 */
@Composable
fun CancelTransferConfirmDialog(
    activeTask: TransferTask?,
    onKeepGoing: () -> Unit,
    onStopAfterCurrent: () -> Unit,
    onStopImmediately: () -> Unit
) {
    val significantProgress = activeTask != null &&
        (activeTask.progress >= 0.10f || activeTask.bytesTransferred >= 10L * 1024L * 1024L)

    AlertDialog(
        onDismissRequest = onKeepGoing,
        title = { Text(stringResource(R.string.cancel_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = if (significantProgress && activeTask != null) {
                        stringResource(
                            R.string.cancel_dialog_body_progress,
                            activeTask.item.safeFilename,
                            (activeTask.progress * 100).toInt()
                        )
                    } else {
                        stringResource(R.string.cancel_dialog_body_simple)
                    },
                    style = MaterialTheme.typography.bodyMedium
                )

                // Prominent vertical choices make mistouching the destructive action virtually impossible
                Button(
                    onClick = onKeepGoing,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.cancel_dialog_keep_going))
                }

                if (significantProgress) {
                    FilledTonalButton(
                        onClick = onStopAfterCurrent,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.cancel_dialog_stop_after_current))
                    }
                }

                TextButton(
                    onClick = onStopImmediately,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.cancel_dialog_stop_now),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {}
    )
}
