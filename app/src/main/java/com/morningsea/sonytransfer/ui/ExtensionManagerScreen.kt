package com.morningsea.sonytransfer.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.RawOn
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morningsea.sonytransfer.R
import com.morningsea.sonytransfer.codec.CodecCatalog
import com.morningsea.sonytransfer.codec.CodecManagerUiState
import com.morningsea.sonytransfer.codec.CodecPackId
import com.morningsea.sonytransfer.codec.CodecPackSpec
import com.morningsea.sonytransfer.codec.CodecPackState
import com.morningsea.sonytransfer.codec.CodecSettings
import com.morningsea.sonytransfer.codec.CodecSourceMode
import com.morningsea.sonytransfer.codec.PackInstallStatus
import com.morningsea.sonytransfer.codec.RawDecodeQuality
import com.morningsea.sonytransfer.transfer.formatFileSize
import com.morningsea.sonytransfer.transfer.formatTransferSpeed

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExtensionManagerScreen(
    settings: CodecSettings,
    uiState: CodecManagerUiState,
    onBack: () -> Unit,
    onSelectSourceMode: (CodecSourceMode) -> Unit,
    onSelectMirrorPreset: (String) -> Unit,
    onSaveCustomUrl: (String) -> Boolean,
    onProbeSource: () -> Unit,
    onDownloadPack: (CodecPackId) -> Unit,
    onCancelDownload: (CodecPackId) -> Unit,
    onRequestDeletePack: (CodecPackId) -> Unit,
    onConfirmDeletePack: () -> Unit,
    onDismissDeleteDialog: () -> Unit,
    onSetPreferExtensionPlayer: (Boolean) -> Unit,
    onSetRawDecodeQuality: (RawDecodeQuality) -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    var customInput by remember(settings.customBaseUrl) { mutableStateOf(settings.customBaseUrl) }
    var showSelfHostGuide by remember { mutableStateOf(false) }

    LaunchedEffect(settings.customBaseUrl) {
        if (customInput != settings.customBaseUrl) {
            customInput = settings.customBaseUrl
        }
    }

    val videoInstalled = uiState.isInstalled(CodecPackId.VIDEO_MPV)
    val rawInstalled = uiState.isInstalled(CodecPackId.RAW_LIBRAW)

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.ext_manager_title))
                        if (uiState.installedCount > 0) {
                            Text(
                                text = stringResource(
                                    R.string.ext_installed_header_summary,
                                    uiState.installedCount,
                                    formatFileSize(uiState.totalInstalledBytes)
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Section 1: Download Source Selector
            item {
                ExtSectionCard(title = stringResource(R.string.ext_section_source)) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        val modes = listOf(
                            CodecSourceMode.OFFICIAL,
                            CodecSourceMode.MIRROR,
                            CodecSourceMode.CUSTOM
                        )
                        val modeLabels = listOf(
                            stringResource(R.string.ext_source_official),
                            stringResource(R.string.ext_source_mirror),
                            stringResource(R.string.ext_source_custom)
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            modes.forEachIndexed { idx, mode ->
                                SegmentedButton(
                                    selected = settings.sourceMode == mode,
                                    onClick = { onSelectSourceMode(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(idx, modes.size)
                                ) {
                                    Text(modeLabels[idx], maxLines = 1)
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = settings.sourceMode == CodecSourceMode.OFFICIAL,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Text(
                                text = stringResource(R.string.ext_source_official_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 12.dp)
                            )
                        }

                        AnimatedVisibility(
                            visible = settings.sourceMode == CodecSourceMode.MIRROR,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column(modifier = Modifier.padding(top = 12.dp)) {
                                Text(
                                    text = stringResource(R.string.ext_source_mirror_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CodecCatalog.MIRROR_PRESETS.forEach { preset ->
                                        FilterChip(
                                            selected = settings.mirrorPresetId == preset.id,
                                            onClick = { onSelectMirrorPreset(preset.id) },
                                            label = { Text(preset.label) }
                                        )
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = settings.sourceMode == CodecSourceMode.CUSTOM,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column(modifier = Modifier.padding(top = 12.dp)) {
                                OutlinedTextField(
                                    value = customInput,
                                    onValueChange = { customInput = it },
                                    label = { Text(stringResource(R.string.ext_source_custom_label)) },
                                    placeholder = { Text("https://example.com/sonytransfer-codecs") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Uri,
                                        imeAction = ImeAction.Done
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            keyboard?.hide()
                                            onSaveCustomUrl(customInput)
                                        }
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(onClick = { showSelfHostGuide = true }) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.HelpOutline,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.ext_self_host_guide))
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            keyboard?.hide()
                                            onSaveCustomUrl(customInput)
                                        }
                                    ) {
                                        Text(stringResource(R.string.action_save))
                                    }
                                }
                            }
                        }

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            modifier = Modifier.padding(vertical = 12.dp)
                        )

                        // Connectivity & latency probe row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val probe = uiState.probeResult
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                when {
                                    uiState.isProbingSource -> {
                                        CircularProgressIndicator(
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(R.string.ext_probe_testing),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    probe == null -> {
                                        Icon(
                                            Icons.Default.Speed,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(R.string.ext_probe_idle),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    probe.ok -> {
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(R.string.ext_probe_ok, probe.latencyMs),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    else -> {
                                        Icon(
                                            Icons.Default.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = probe.errorMessage
                                                ?: stringResource(R.string.ext_probe_failed),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            FilledTonalButton(
                                enabled = !uiState.isProbingSource,
                                onClick = {
                                    if (settings.sourceMode == CodecSourceMode.CUSTOM &&
                                        customInput.trim() != settings.customBaseUrl
                                    ) {
                                        if (!onSaveCustomUrl(customInput)) return@FilledTonalButton
                                    }
                                    onProbeSource()
                                }
                            ) {
                                Text(stringResource(R.string.ext_probe_action))
                            }
                        }
                    }
                }
            }

            // Section 2: Downloadable Extension Packs
            item {
                Text(
                    text = stringResource(R.string.ext_section_packs),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 6.dp, bottom = 2.dp)
                )
            }

            item {
                ExtensionPackCard(
                    spec = CodecCatalog.VIDEO_MPV_SPEC,
                    packState = uiState.packs[CodecPackId.VIDEO_MPV]
                        ?: CodecPackState(CodecPackId.VIDEO_MPV),
                    icon = Icons.Default.Movie,
                    title = stringResource(R.string.ext_pack_video_title),
                    description = stringResource(R.string.ext_pack_video_desc),
                    onDownload = { onDownloadPack(CodecPackId.VIDEO_MPV) },
                    onCancel = { onCancelDownload(CodecPackId.VIDEO_MPV) },
                    onDelete = { onRequestDeletePack(CodecPackId.VIDEO_MPV) }
                )
            }

            item {
                ExtensionPackCard(
                    spec = CodecCatalog.RAW_LIBRAW_SPEC,
                    packState = uiState.packs[CodecPackId.RAW_LIBRAW]
                        ?: CodecPackState(CodecPackId.RAW_LIBRAW),
                    icon = Icons.Default.RawOn,
                    title = stringResource(R.string.ext_pack_raw_title),
                    description = stringResource(R.string.ext_pack_raw_desc),
                    onDownload = { onDownloadPack(CodecPackId.RAW_LIBRAW) },
                    onCancel = { onCancelDownload(CodecPackId.RAW_LIBRAW) },
                    onDelete = { onRequestDeletePack(CodecPackId.RAW_LIBRAW) }
                )
            }

            // Section 3: Extension Behavior Preferences (appears smoothly when at least one pack installed)
            item {
                AnimatedVisibility(
                    visible = videoInstalled || rawInstalled,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    ExtSectionCard(title = stringResource(R.string.ext_section_preferences)) {
                        if (videoInstalled) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.ext_pref_video_default_title),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = stringResource(R.string.ext_pref_video_default_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Switch(
                                    checked = settings.preferExtensionPlayer,
                                    onCheckedChange = onSetPreferExtensionPlayer
                                )
                            }
                        }

                        if (videoInstalled && rawInstalled) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        }

                        if (rawInstalled) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = stringResource(R.string.ext_pref_raw_quality_title),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = stringResource(R.string.ext_pref_raw_quality_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(10.dp))
                                val qualities = listOf(
                                    RawDecodeQuality.BALANCED_HD,
                                    RawDecodeQuality.FULL_RESOLUTION
                                )
                                val labels = listOf(
                                    stringResource(R.string.ext_pref_raw_balanced),
                                    stringResource(R.string.ext_pref_raw_full)
                                )
                                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                    qualities.forEachIndexed { idx, q ->
                                        SegmentedButton(
                                            selected = settings.rawDecodeQuality == q,
                                            onClick = { onSetRawDecodeQuality(q) },
                                            shape = SegmentedButtonDefaults.itemShape(idx, qualities.size)
                                        ) {
                                            Text(labels[idx], maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Security & SHA-256 footer badge
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.ext_security_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showSelfHostGuide) {
        ModalBottomSheet(onDismissRequest = { showSelfHostGuide = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Text(
                    text = stringResource(R.string.ext_self_host_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.ext_self_host_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = buildString {
                            appendLine("python3 scripts/build_codec_packs.py --out ./codecs")
                            appendLine("# Upload ./codecs/* to Nginx / S3 / OSS:")
                            appendLine("manifest.json")
                            appendLine("sonytransfer-video-mpv-1.1.0-arm64-v8a.zip")
                            append("sonytransfer-raw-libraw-2.0.7-arm64-v8a.zip")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(14.dp)
                    )
                }
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { showSelfHostGuide = false }) {
                        Text(stringResource(R.string.action_close))
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    val pendingDelete = uiState.pendingDeletePackId
    if (pendingDelete != null) {
        val packName = when (pendingDelete) {
            CodecPackId.VIDEO_MPV -> stringResource(R.string.ext_pack_video_title)
            CodecPackId.RAW_LIBRAW -> stringResource(R.string.ext_pack_raw_title)
        }
        val freed = formatFileSize(uiState.packs[pendingDelete]?.installedBytes ?: 0L)
        AlertDialog(
            onDismissRequest = onDismissDeleteDialog,
            title = { Text(stringResource(R.string.ext_delete_confirm_title, packName)) },
            text = { Text(stringResource(R.string.ext_delete_confirm_msg, freed)) },
            dismissButton = {
                TextButton(onClick = onDismissDeleteDialog) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            confirmButton = {
                Button(
                    onClick = onConfirmDeletePack,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            }
        )
    }
}

@Composable
private fun ExtSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            content()
        }
    }
}

@Composable
private fun ExtensionPackCard(
    spec: CodecPackSpec,
    packState: CodecPackState,
    icon: ImageVector,
    title: String,
    description: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val artifact = packState.artifact
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.size(44.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (artifact != null) {
                            "v${spec.version} · ${artifact.abi}"
                        } else {
                            stringResource(R.string.ext_abi_unsupported)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (packState.status == PackInstallStatus.INSTALLED) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.ext_status_installed),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(14.dp))

            AnimatedContent(
                targetState = packState.status,
                label = "pack_state_${spec.id.id}"
            ) { status ->
                when (status) {
                    PackInstallStatus.NOT_INSTALLED -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (artifact != null) {
                                    stringResource(
                                        R.string.ext_size_estimate,
                                        formatFileSize(artifact.zipSizeBytes),
                                        formatFileSize(artifact.extractedSizeBytes)
                                    )
                                } else {
                                    stringResource(R.string.ext_abi_unsupported)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                enabled = artifact != null,
                                onClick = onDownload
                            ) {
                                Icon(
                                    Icons.Default.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.ext_action_download))
                            }
                        }
                    }

                    PackInstallStatus.DOWNLOADING,
                    PackInstallStatus.VERIFYING,
                    PackInstallStatus.EXTRACTING -> {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            if (status == PackInstallStatus.DOWNLOADING) {
                                LinearProgressIndicator(
                                    progress = { packState.progress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val statusLabel = when (status) {
                                    PackInstallStatus.DOWNLOADING -> {
                                        val speedStr = if (packState.speedBytesPerSec > 0L) {
                                            " · ${formatTransferSpeed(packState.speedBytesPerSec)}"
                                        } else ""
                                        "${formatFileSize(packState.downloadedBytes)} / ${formatFileSize(packState.totalBytes)}$speedStr"
                                    }
                                    PackInstallStatus.VERIFYING -> stringResource(R.string.ext_status_verifying)
                                    else -> stringResource(R.string.ext_status_extracting)
                                }
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(onClick = onCancel) {
                                    Text(stringResource(R.string.action_cancel))
                                }
                            }
                        }
                    }

                    PackInstallStatus.INSTALLED -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.ext_disk_usage,
                                    formatFileSize(packState.installedBytes)
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(
                                onClick = onDelete,
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                )
                            ) {
                                Icon(
                                    Icons.Default.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.ext_action_remove))
                            }
                        }
                    }

                    PackInstallStatus.ERROR -> {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = packState.errorMessage ?: stringResource(R.string.ext_download_failed),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                FilledTonalButton(onClick = onDownload) {
                                    Text(stringResource(R.string.ext_action_retry))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
