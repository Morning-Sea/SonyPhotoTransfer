package com.morningsea.sonytransfer.ui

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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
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
import com.morningsea.sonytransfer.util.LocationWifiReadiness
import com.morningsea.sonytransfer.util.PermissionHelper

private const val GITHUB_REPO_RELEASES_BASE =
    "https://github.com/Morning-Sea/SonyPhotoTransfer/releases/tag/v"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    savedCameras: List<SavedCamera>,
    cacheSizeBytes: Long,
    installedPacksCount: Int = 0,
    installedPacksBytes: Long = 0L,
    listState: LazyListState = rememberLazyListState(),
    bottomBarPadding: Dp = 0.dp,
    onSetAutoConnect: (Boolean) -> Unit,
    onOpenQrScanner: () -> Unit,
    onDeleteCamera: (String) -> Unit,
    onSelectMediaStorePath: (String) -> Unit,
    onSelectSafFolder: (uriString: String, displayName: String) -> Unit,
    onSetOrganizeByDate: (Boolean) -> Unit,
    onClearCache: () -> Unit,
    onOpenExtensionManager: () -> Unit = {},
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
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = 18.dp,
                end = 18.dp,
                top = 12.dp,
                bottom = bottomBarPadding + 20.dp
            ),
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
                                    Text(
                                        cam.displayTitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        cam.ssid,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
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

            // Section 2.5: Optional Codec Extension Packs & Mirrors
            item {
                val extSummary = if (installedPacksCount > 0) {
                    stringResource(
                        R.string.ext_settings_summary_installed,
                        installedPacksCount,
                        formatFileSize(installedPacksBytes)
                    )
                } else {
                    stringResource(R.string.ext_settings_summary_none)
                }
                SettingsGroupCard(title = stringResource(R.string.settings_section_extensions)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenExtensionManager)
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Extension,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.ext_manager_title),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = extSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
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

            // Section 4: Permissions & Background (checks both app permissions AND system toggles)
            item {
                val locReadiness = permSnapshot.locationReadiness
                val locSubtitle = when (locReadiness) {
                    LocationWifiReadiness.READY -> stringResource(R.string.perm_wifi_location_desc)
                    LocationWifiReadiness.NEED_PERMISSION -> stringResource(R.string.perm_wifi_location_desc)
                    LocationWifiReadiness.NEED_PRECISE_PERMISSION ->
                        stringResource(R.string.perm_wifi_location_need_precise)
                    LocationWifiReadiness.NEED_LOCATION_SERVICE ->
                        stringResource(R.string.perm_wifi_location_need_service)
                    LocationWifiReadiness.NEED_WIFI_ENABLED ->
                        stringResource(R.string.perm_wifi_location_need_wifi)
                }
                val locActionLabel = when (locReadiness) {
                    LocationWifiReadiness.READY -> stringResource(R.string.perm_status_granted)
                    LocationWifiReadiness.NEED_PERMISSION -> stringResource(R.string.perm_status_request)
                    LocationWifiReadiness.NEED_PRECISE_PERMISSION -> stringResource(R.string.perm_status_upgrade_precise)
                    LocationWifiReadiness.NEED_LOCATION_SERVICE -> stringResource(R.string.perm_status_enable_location)
                    LocationWifiReadiness.NEED_WIFI_ENABLED -> stringResource(R.string.perm_status_enable_wifi)
                }

                SettingsGroupCard(title = stringResource(R.string.settings_section_permissions)) {
                    PermissionActionRow(
                        icon = Icons.Default.BatteryChargingFull,
                        title = stringResource(R.string.perm_battery_title),
                        subtitle = stringResource(R.string.perm_battery_desc),
                        granted = permSnapshot.batteryOptimizationIgnored,
                        actionLabel = stringResource(R.string.perm_status_request),
                        onAction = {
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
                        subtitle = locSubtitle,
                        granted = locReadiness == LocationWifiReadiness.READY,
                        actionLabel = locActionLabel,
                        onAction = {
                            when (locReadiness) {
                                LocationWifiReadiness.NEED_PERMISSION,
                                LocationWifiReadiness.NEED_PRECISE_PERMISSION ->
                                    multiPermLauncher.launch(PermissionHelper.wifiLocationPermissions())
                                LocationWifiReadiness.NEED_LOCATION_SERVICE ->
                                    runCatching { context.startActivity(PermissionHelper.buildLocationSettingsIntent()) }
                                LocationWifiReadiness.NEED_WIFI_ENABLED ->
                                    runCatching { context.startActivity(PermissionHelper.buildWifiSettingsIntent()) }
                                LocationWifiReadiness.READY -> Unit
                            }
                        }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    PermissionActionRow(
                        icon = Icons.Default.PhotoLibrary,
                        title = stringResource(R.string.perm_storage_title),
                        subtitle = stringResource(R.string.perm_storage_desc),
                        granted = permSnapshot.storageGranted,
                        actionLabel = stringResource(R.string.perm_status_request),
                        onAction = { multiPermLauncher.launch(PermissionHelper.storagePermissions()) }
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        PermissionActionRow(
                            icon = Icons.Default.Notifications,
                            title = stringResource(R.string.perm_notifications_title),
                            subtitle = stringResource(R.string.perm_notifications_desc),
                            granted = permSnapshot.notificationsGranted,
                            actionLabel = stringResource(R.string.perm_status_request),
                            onAction = { multiPermLauncher.launch(PermissionHelper.notificationPermissions()) }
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
                            Icons.AutoMirrored.Filled.OpenInNew,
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

            // Section 5: About (Version + GitHub Release direct jump)
            item {
                val releaseUrl = "$GITHUB_REPO_RELEASES_BASE${BuildConfig.VERSION_NAME}"
                SettingsGroupCard(title = stringResource(R.string.settings_section_about)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl)))
                                }
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = GitHubIcon,
                            contentDescription = "GitHub",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${stringResource(R.string.settings_version_title)} v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = stringResource(R.string.settings_github_release),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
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

/** Clean vector GitHub mark (24x24) matching Material iconography */
private val GitHubIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "GitHub",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 2f)
            curveTo(6.477f, 2f, 2f, 6.484f, 2f, 12.017f)
            curveTo(2f, 16.442f, 4.865f, 20.197f, 8.839f, 21.522f)
            curveTo(9.339f, 21.614f, 9.521f, 21.305f, 9.521f, 21.039f)
            curveTo(9.521f, 20.802f, 9.512f, 20.011f, 9.508f, 19.172f)
            curveTo(6.726f, 19.778f, 6.139f, 17.99f, 6.139f, 17.99f)
            curveTo(5.684f, 16.832f, 5.029f, 16.524f, 5.029f, 16.524f)
            curveTo(4.121f, 15.902f, 5.098f, 15.915f, 5.098f, 15.915f)
            curveTo(6.101f, 15.985f, 6.629f, 16.947f, 6.629f, 16.947f)
            curveTo(7.521f, 18.478f, 8.97f, 18.036f, 9.539f, 17.779f)
            curveTo(9.631f, 17.132f, 9.889f, 16.69f, 10.175f, 16.44f)
            curveTo(7.954f, 16.187f, 5.62f, 15.327f, 5.62f, 11.49f)
            curveTo(5.62f, 10.397f, 6.01f, 9.503f, 6.649f, 8.803f)
            curveTo(6.546f, 8.55f, 6.203f, 7.532f, 6.747f, 6.153f)
            curveTo(6.747f, 6.153f, 7.586f, 5.884f, 9.497f, 7.18f)
            curveTo(10.295f, 6.958f, 11.15f, 6.847f, 12f, 6.843f)
            curveTo(12.85f, 6.847f, 13.705f, 6.958f, 14.505f, 7.18f)
            curveTo(16.414f, 5.884f, 17.251f, 6.153f, 17.251f, 6.153f)
            curveTo(17.797f, 7.532f, 17.454f, 8.55f, 17.351f, 8.803f)
            curveTo(17.991f, 9.503f, 18.379f, 10.397f, 18.379f, 11.49f)
            curveTo(18.379f, 15.337f, 16.041f, 16.184f, 13.813f, 16.432f)
            curveTo(14.172f, 16.742f, 14.492f, 17.354f, 14.492f, 18.29f)
            curveTo(14.492f, 19.632f, 14.48f, 20.715f, 14.48f, 21.039f)
            curveTo(14.48f, 21.308f, 14.66f, 21.62f, 15.167f, 21.521f)
            curveTo(19.137f, 20.193f, 22f, 16.44f, 22f, 12.017f)
            curveTo(22f, 6.484f, 17.522f, 2f, 12f, 2f)
            close()
        }
    }.build()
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
    icon: ImageVector,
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
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !granted, onClick = onAction)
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
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(actionLabel)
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
