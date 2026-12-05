package com.morningsea.sonytransfer.codec

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * SharedPreferences-backed settings store for codec download sources & playback/decode preferences.
 */
class CodecPreferences(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<CodecSettings> = _settings.asStateFlow()

    private fun load(): CodecSettings {
        val sourceMode = runCatching {
            CodecSourceMode.valueOf(prefs.getString(KEY_SOURCE_MODE, CodecSourceMode.OFFICIAL.name)!!)
        }.getOrDefault(CodecSourceMode.OFFICIAL)

        val rawQuality = runCatching {
            RawDecodeQuality.valueOf(prefs.getString(KEY_RAW_QUALITY, RawDecodeQuality.BALANCED_HD.name)!!)
        }.getOrDefault(RawDecodeQuality.BALANCED_HD)

        return CodecSettings(
            sourceMode = sourceMode,
            mirrorPresetId = prefs.getString(KEY_MIRROR_PRESET, "ghproxy_org")
                ?.ifBlank { "ghproxy_org" } ?: "ghproxy_org",
            customBaseUrl = prefs.getString(KEY_CUSTOM_URL, "").orEmpty(),
            preferExtensionPlayer = prefs.getBoolean(KEY_PREFER_EXT_PLAYER, true),
            rawDecodeQuality = rawQuality
        )
    }

    fun setSourceMode(mode: CodecSourceMode) {
        prefs.edit().putString(KEY_SOURCE_MODE, mode.name).apply()
        _settings.value = load()
    }

    fun setMirrorPreset(presetId: String) {
        prefs.edit().putString(KEY_MIRROR_PRESET, presetId).apply()
        _settings.value = load()
    }

    fun setCustomBaseUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        prefs.edit().putString(KEY_CUSTOM_URL, clean).apply()
        _settings.value = load()
    }

    fun setPreferExtensionPlayer(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PREFER_EXT_PLAYER, enabled).apply()
        _settings.value = load()
    }

    fun setRawDecodeQuality(quality: RawDecodeQuality) {
        prefs.edit().putString(KEY_RAW_QUALITY, quality.name).apply()
        _settings.value = load()
    }

    companion object {
        private const val PREFS_NAME = "sony_transfer_codecs"
        private const val KEY_SOURCE_MODE = "source_mode"
        private const val KEY_MIRROR_PRESET = "mirror_preset_id"
        private const val KEY_CUSTOM_URL = "custom_base_url"
        private const val KEY_PREFER_EXT_PLAYER = "prefer_ext_player"
        private const val KEY_RAW_QUALITY = "raw_decode_quality"
    }
}
