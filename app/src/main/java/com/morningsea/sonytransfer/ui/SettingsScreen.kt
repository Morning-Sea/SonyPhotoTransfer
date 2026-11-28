package com.morningsea.sonytransfer.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.morningsea.sonytransfer.BuildConfig
import com.morningsea.sonytransfer.R
import com.morningsea.sonytransfer.storage.AppSettings
import com.morningsea.sonytransfer.storage.MediaSaver
import com.morningsea.sonytransfer.storage.SavedCamera
import com.morningsea.sonytransfer.storage.StorageMode
import com.morningsea.sonytransfer.storage.ThemeMode
import com.morningsea.sonytransfer.transfer.formatFileSize
import com.morningsea.sonytransfer.util.PermissionHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    savedCameras: List<SavedCamera>,
    cacheSizeBytes: Long,
    onBack: () -> Unit,
    onSetAutoConnect: (Boolean) -> Unit,
    onOpenQrScanner: () -> Unit,
    onDeleteCamera: (String) -> Unit,
    onSelectMediaStorePath: (String) -> Unit,
    onSelectSafFolder: (uriString: String, displayName: String) -> Unit,
    onSetOrganizeByDate: (Boolean) -> Unit,
    onClearCache: () -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetDynamicColor: (Boolean) -> Unit,
    onSetLanguage: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showStorageDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var permSnapshot by remember { mutableStateOf(PermissionHelper.readSnapshot(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permSnapshot = PermissionHelper.readSnapshot(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val multiPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permSnapshot = PermissionHelper.readSnapshot(context)
    }

    val singlePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        permSnapshot = PermissionHelper.readSnapshot(context)
    }

    val safFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val name = DocumentFile.fromTreeUri(context, treeUri)?.name
                ?: treeUri.lastPathSegment
                ?: "Custom Folder"
            onSelectSafFolder(treeUri.toString(), name)
        }
    }

    val currentStorageLabel = remember(settings) {
        if (settings.storageMode == StorageMode.SAF_TREE) {
            val valid = MediaSaver.isSafUriValid(context, settings.safTreeUri)
            if (valid) {
                context.getString(R.string.settings_storage_saf_label, settings.safDisplayName ?: "SAF")
            } else {
                context.getString(R.string.settings_storage_saf_invalid)
            }
        } else {
            when (settings.mediaStoreRelativePath) {
                AppSettings.DEFAULT_RELATIVE_PATH -> context.getString(R.string.settings_storage_preset_dcim)
                AppSettings.PRESET_PICTURES -> context.getString(R.string.settings_storage_preset_pictures)
                AppSettings.PRESET_CAMERA -> context.getString(R.string.settings_storage_preset_camera)
                else -> settings.mediaStoreRelativePath
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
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
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Section 1: Camera & Connection
            item {
                SettingsGroupCard(title = stringResource(R.string.settings_section_connection)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_auto_connect_title),
                        subtitle = stringResource(R.string.settings_auto_connect_desc),
                        checked = settings.autoConnectCamera,
                        onCheckedChange = onSetAutoConnect
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.settings_saved_cameras_title, savedCameras.size),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium
                        )
                        TextButton(onClick = onOpenQrScanner) {
                            Icon(Icons.Default.QrCodeScanner, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.connect_add_camera))
                        }
                    }
                    if (savedCameras.isEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_saved_cameras_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                        )
                    } else {
                        savedCameras.forEach { cam ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(cam.displayTitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text(cam.ssid, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { onDeleteCamera(cam.id) }) {
                                    Icon(
                                        Icons.Default.DeleteOutline,
                                        contentDescription = stringResource(R.string.action_delete),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }

            // Section 2: Storage & Deduplication
            item {
                SettingsGroupCard(title = stringResource(R.string.settings_section_storage)) {
                    SettingsClickableRow(
                        icon = Icons.Default.FolderOpen,
                        title = stringResource(R.string.settings_storage_location_title),
                        subtitle = currentStorageLabel,
                        onClick = { showStorageDialog = true }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_organize_date_title),
                        subtitle = stringResource(R.string.settings_organize_date_desc),
                        checked = settings.organizeByDate,
                        onCheckedChange = onSetOrganizeByDate
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SettingsClickableRow(
                        icon = Icons.Default.CleaningServices,
                        title = stringResource(R.string.settings_clear_cache_title),
                        subtitle = stringResource(R.string.settings_clear_cache_desc, formatFileSize(cacheSizeBytes)),
                        onClick = onClearCache
                    )
                }
            }

            // Section 3: Appearance & Language
            item {
                SettingsGroupCard(title = stringResource(R.string.settings_section_appearance)) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Palette,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.settings_theme_title),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        val modes = listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK)
                        val labels = listOf(
                            stringResource(R.string.settings_theme_system),
                            stringResource(R.string.settings_theme_light),
                            stringResource(R.string.settings_theme_dark)
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            modes.forEachIndexed { idx, mode ->
                                SegmentedButton(
                                    selected = settings.themeMode == mode,
                                    onClick = { onSetThemeMode(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(idx, modes.size)
                                ) {
                                    Text(labels[idx], maxLines = 1)
                                }
                            }
                        }
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_dynamic_color_title),
                            subtitle = stringResource(R.string.settings_dynamic_color_desc),
                            checked = settings.useDynamicColor,
                            onCheckedChange = onSetDynamicColor
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SettingsClickableRow(
                        icon = Icons.Default.Language,
                        title = stringResource(R.string.settings_language_title),
                        subtitle = languageDisplayLabel(settings.languageTag),
                        onClick = { showLanguageDialog = true }
                    )
                }
            }

            // Section 3.5: Permissions & Background Keep-Alive (explicit active request triggers)
            item {
                SettingsGroupCard(title = stringResource(R.string.settings_section_permissions)) {
                    PermissionActionRow(
                        icon = Icons.Default.BatteryChargingFull,
                        title = stringResource(R.string.perm_battery_title),
                        subtitle = stringResource(R.string.perm_battery_desc),
                        granted = permSnapshot.batteryOptimizationIgnored,
                        onRequest = {
                            runCatching {
                                context.startActivity(PermissionHelper.buildBatteryOptimizationIntent(context))
                            }.onFailure {
                                runCatching {
                                    context.startActivity(PermissionHelper.buildAppDetailsIntent(context))
                                }
                            }
                        }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    PermissionActionRow(
                        icon = Icons.Default.LocationOn,
                        title = stringResource(R.string.perm_wifi_location_title),
                        subtitle = stringResource(R.string.perm_wifi_location_desc),
                        granted = permSnapshot.wifiLocationGranted,
                        onRequest = { multiPermLauncher.launch(PermissionHelper.wifiLocationPermissions()) }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    PermissionActionRow(
                        icon = Icons.Default.CameraAlt,
                        title = stringResource(R.string.perm_camera_title),
                        subtitle = stringResource(R.string.perm_camera_desc),
                        granted = permSnapshot.cameraGranted,
                        onRequest = { singlePermLauncher.launch(Manifest.permission.CAMERA) }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    PermissionActionRow(
                        icon = Icons.Default.PhotoLibrary,
                        title = stringResource(R.string.perm_storage_title),
                        subtitle = stringResource(R.string.perm_storage_desc),
                        granted = permSnapshot.storageGranted,
                        onRequest = { multiPermLauncher.launch(PermissionHelper.storagePermissions()) }
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        PermissionActionRow(
                            icon = Icons.Default.Notifications,
                            title = stringResource(R.string.perm_notifications_title),
                            subtitle = stringResource(R.string.perm_notifications_desc),
                            granted = permSnapshot.notificationsGranted,
                            onRequest = { multiPermLauncher.launch(PermissionHelper.notificationPermissions()) }
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                runCatching { context.startActivity(PermissionHelper.buildAppDetailsIntent(context)) }
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.perm_open_system_details),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Section 4: About
            item {
                SettingsGroupCard(title = stringResource(R.string.settings_section_about)) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(stringResource(R.string.settings_version_title), style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = stringResource(R.string.settings_protocol_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showStorageDialog) {
        StorageLocationDialog(
            settings = settings,
            onDismiss = { showStorageDialog = false },
            onSelectPreset = { path ->
                showStorageDialog = false
                onSelectMediaStorePath(path)
            },
            onPickCustomSaf = {
                showStorageDialog = false
                safFolderPicker.launch(null)
            }
        )
    }

    if (showLanguageDialog) {
        LanguagePickerDialog(
            currentTag = settings.languageTag,
            onDismiss = { showLanguageDialog = false },
            onSelect = { tag ->
                showLanguageDialog = false
                onSetLanguage(tag)
            }
        )
    }
}

@Composable
private fun SettingsGroupCard(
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
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsClickableRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PermissionActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    onRequest: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !granted, onClick = onRequest)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(10.dp))
        if (granted) {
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
                        text = stringResource(R.string.perm_status_granted),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        } else {
            FilledTonalButton(
                onClick = onRequest,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(stringResource(R.string.perm_status_request))
            }
        }
    }
}

@Composable
private fun StorageLocationDialog(
    settings: AppSettings,
    onDismiss: () -> Unit,
    onSelectPreset: (String) -> Unit,
    onPickCustomSaf: () -> Unit
) {
    val presets = listOf(
        AppSettings.DEFAULT_RELATIVE_PATH to stringResource(R.string.settings_storage_preset_dcim),
        AppSettings.PRESET_PICTURES to stringResource(R.string.settings_storage_preset_pictures),
        AppSettings.PRESET_CAMERA to stringResource(R.string.settings_storage_preset_camera)
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_storage_location_title)) },
        text = {
            Column {
                presets.forEach { (path, label) ->
                    val selected = settings.storageMode == StorageMode.MEDIA_STORE &&
                        settings.mediaStoreRelativePath == path
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectPreset(path) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selected, onClick = { onSelectPreset(path) })
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onPickCustomSaf)
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = settings.storageMode == StorageMode.SAF_TREE,
                        onClick = onPickCustomSaf
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.settings_storage_custom_folder),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        }
    )
}

@Composable
private fun LanguagePickerDialog(
    currentTag: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    val options = listOf(
        "" to stringResource(R.string.settings_language_system),
        "zh-CN" to stringResource(R.string.settings_language_zh_cn),
        "zh-TW" to stringResource(R.string.settings_language_zh_tw),
        "en" to stringResource(R.string.settings_language_en),
        "ja" to stringResource(R.string.settings_language_ja)
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_language_title)) },
        text = {
            Column {
                options.forEach { (tag, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(tag) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = currentTag == tag, onClick = { onSelect(tag) })
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        }
    )
}

@Composable
private fun languageDisplayLabel(tag: String): String = when (tag) {
    "zh-CN" -> stringResource(R.string.settings_language_zh_cn)
    "zh-TW" -> stringResource(R.string.settings_language_zh_tw)
    "en" -> stringResource(R.string.settings_language_en)
    "ja" -> stringResource(R.string.settings_language_ja)
    else -> stringResource(R.string.settings_language_system)
}
