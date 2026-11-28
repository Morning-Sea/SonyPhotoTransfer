package com.morningsea.sonytransfer.storage

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class StorageMode {
    /** Android MediaStore (DCIM/..., Pictures/...) — zero extra permissions, instant gallery indexing */
    MEDIA_STORE,
    /** User-picked arbitrary directory via Storage Access Framework (ACTION_OPEN_DOCUMENT_TREE) */
    SAF_TREE
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val storageMode: StorageMode = StorageMode.MEDIA_STORE,
    val mediaStoreRelativePath: String = DEFAULT_RELATIVE_PATH,
    val safTreeUri: String? = null,
    val safDisplayName: String? = null,
    val organizeByDate: Boolean = false,
    val autoConnectCamera: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val useDynamicColor: Boolean = true,
    /** Empty string = follow system language; otherwise BCP-47 tag (en, zh-CN, zh-TW, ja) */
    val languageTag: String = ""
) {
    companion object {
        const val DEFAULT_RELATIVE_PATH = "DCIM/SonyTransfer"
        const val PRESET_PICTURES = "Pictures/SonyTransfer"
        const val PRESET_CAMERA = "DCIM/Camera"
    }
}

/**
 * Clean SharedPreferences-backed reactive settings store.
 */
class AppPreferences(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun load(): AppSettings {
        val mode = runCatching {
            StorageMode.valueOf(prefs.getString(KEY_STORAGE_MODE, StorageMode.MEDIA_STORE.name)!!)
        }.getOrDefault(StorageMode.MEDIA_STORE)

        val theme = runCatching {
            ThemeMode.valueOf(prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name)!!)
        }.getOrDefault(ThemeMode.SYSTEM)

        return AppSettings(
            storageMode = mode,
            mediaStoreRelativePath = prefs.getString(KEY_RELATIVE_PATH, AppSettings.DEFAULT_RELATIVE_PATH)
                ?.ifBlank { AppSettings.DEFAULT_RELATIVE_PATH }
                ?: AppSettings.DEFAULT_RELATIVE_PATH,
            safTreeUri = prefs.getString(KEY_SAF_URI, null)?.takeIf { it.isNotBlank() },
            safDisplayName = prefs.getString(KEY_SAF_NAME, null)?.takeIf { it.isNotBlank() },
            organizeByDate = prefs.getBoolean(KEY_ORGANIZE_BY_DATE, false),
            autoConnectCamera = prefs.getBoolean(KEY_AUTO_CONNECT, true),
            themeMode = theme,
            useDynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, true),
            languageTag = prefs.getString(KEY_LANGUAGE_TAG, "").orEmpty()
        )
    }

    fun setMediaStorePath(relativePath: String) {
        val clean = relativePath.trim().trim('/')
            .ifBlank { AppSettings.DEFAULT_RELATIVE_PATH }
        prefs.edit()
            .putString(KEY_STORAGE_MODE, StorageMode.MEDIA_STORE.name)
            .putString(KEY_RELATIVE_PATH, clean)
            .apply()
        _settings.value = load()
    }

    fun setSafFolder(uriString: String, displayName: String) {
        prefs.edit()
            .putString(KEY_STORAGE_MODE, StorageMode.SAF_TREE.name)
            .putString(KEY_SAF_URI, uriString)
            .putString(KEY_SAF_NAME, displayName)
            .apply()
        _settings.value = load()
    }

    fun setOrganizeByDate(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ORGANIZE_BY_DATE, enabled).apply()
        _settings.value = load()
    }

    fun setAutoConnectCamera(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CONNECT, enabled).apply()
        _settings.value = load()
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
        _settings.value = load()
    }

    fun setUseDynamicColor(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
        _settings.value = load()
    }

    fun setLanguageTag(tag: String) {
        prefs.edit().putString(KEY_LANGUAGE_TAG, tag).apply()
        _settings.value = load()
    }

    companion object {
        private const val PREFS_NAME = "sony_transfer_settings"
        private const val KEY_STORAGE_MODE = "storage_mode"
        private const val KEY_RELATIVE_PATH = "relative_path"
        private const val KEY_SAF_URI = "saf_uri"
        private const val KEY_SAF_NAME = "saf_name"
        private const val KEY_ORGANIZE_BY_DATE = "organize_by_date"
        private const val KEY_AUTO_CONNECT = "auto_connect_camera"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DYNAMIC_COLOR = "use_dynamic_color"
        private const val KEY_LANGUAGE_TAG = "language_tag"
    }
}
