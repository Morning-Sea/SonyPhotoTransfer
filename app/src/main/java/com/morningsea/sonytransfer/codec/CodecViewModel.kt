package com.morningsea.sonytransfer.codec

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.morningsea.sonytransfer.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CodecManagerUiState(
    val packs: Map<CodecPackId, CodecPackState> = emptyMap(),
    val totalInstalledBytes: Long = 0L,
    val isProbingSource: Boolean = false,
    val probeResult: SourceProbeResult? = null,
    val pendingDeletePackId: CodecPackId? = null,
    val snackbarMessage: String? = null
) {
    val installedCount: Int
        get() = packs.values.count { it.status == PackInstallStatus.INSTALLED }

    fun isInstalled(packId: CodecPackId): Boolean =
        packs[packId]?.status == PackInstallStatus.INSTALLED
}

/**
 * Standalone ViewModel managing optional downloadable codec extension packs and mirror sources.
 */
class CodecViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext get() = getApplication<Application>()
    private val preferences = CodecPreferences(application)

    val settings: StateFlow<CodecSettings> = preferences.settings

    private val _uiState = MutableStateFlow(CodecManagerUiState())
    val uiState: StateFlow<CodecManagerUiState> = _uiState.asStateFlow()

    private val activeDownloads = LinkedHashMap<CodecPackId, Job>()
    private var probeJob: Job? = null

    init {
        NativePackLoader.purgeTempDownloads(appContext)
        refreshPackStates()
    }

    fun refreshPackStates() {
        val currentMap = _uiState.value.packs
        val updated = LinkedHashMap<CodecPackId, CodecPackState>()
        var totalBytes = 0L

        for (spec in CodecCatalog.ALL_PACKS) {
            val artifact = NativePackLoader.resolveArtifactForDevice(spec)
            val existing = currentMap[spec.id]
            val activeJob = activeDownloads[spec.id]
            val isRunning = activeJob?.isActive == true

            if (isRunning && existing != null) {
                updated[spec.id] = existing
                continue
            }

            val installed = NativePackLoader.isPackInstalled(appContext, spec)
            val diskBytes = if (installed) NativePackLoader.installedBytes(appContext, spec) else 0L
            totalBytes += diskBytes

            val status = when {
                installed -> PackInstallStatus.INSTALLED
                existing?.status == PackInstallStatus.ERROR -> PackInstallStatus.ERROR
                else -> PackInstallStatus.NOT_INSTALLED
            }
            updated[spec.id] = CodecPackState(
                packId = spec.id,
                status = status,
                supportedAbi = artifact?.abi,
                artifact = artifact,
                downloadedBytes = if (installed) diskBytes else 0L,
                totalBytes = artifact?.zipSizeBytes ?: 0L,
                speedBytesPerSec = 0L,
                installedBytes = diskBytes,
                errorMessage = if (status == PackInstallStatus.ERROR) existing?.errorMessage else null
            )
        }

        _uiState.update {
            it.copy(
                packs = updated,
                totalInstalledBytes = totalBytes
            )
        }
    }

    fun startDownload(packId: CodecPackId) {
        if (activeDownloads[packId]?.isActive == true) return
        val spec = CodecCatalog.specFor(packId)
        val artifact = NativePackLoader.resolveArtifactForDevice(spec) ?: return
        val currentSettings = settings.value

        if (currentSettings.sourceMode == CodecSourceMode.CUSTOM &&
            CodecSourceResolver.normalizeBaseUrl(currentSettings.customBaseUrl) == null
        ) {
            _uiState.update {
                it.copy(snackbarMessage = appContext.getString(R.string.ext_source_custom_invalid))
            }
            return
        }

        updatePackState(packId) {
            it.copy(
                status = PackInstallStatus.DOWNLOADING,
                downloadedBytes = 0L,
                totalBytes = artifact.zipSizeBytes,
                speedBytesPerSec = 0L,
                errorMessage = null
            )
        }

        val job = viewModelScope.launch {
            try {
                val res = CodecPackManager.downloadAndInstall(
                    context = appContext,
                    spec = spec,
                    settings = currentSettings
                ) { prog ->
                    updatePackState(packId) { cur ->
                        cur.copy(
                            status = prog.status,
                            downloadedBytes = prog.downloadedBytes,
                            totalBytes = prog.totalBytes,
                            speedBytesPerSec = prog.speedBytesPerSec,
                            errorMessage = null
                        )
                    }
                }
                res.fold(
                    onSuccess = {
                        if (packId == CodecPackId.RAW_LIBRAW) {
                            RawDecoderEngine.clearCache()
                        }
                        _uiState.update {
                            it.copy(
                                snackbarMessage = appContext.getString(R.string.ext_install_success)
                            )
                        }
                    },
                    onFailure = { err ->
                        updatePackState(packId) { cur ->
                            cur.copy(
                                status = PackInstallStatus.ERROR,
                                speedBytesPerSec = 0L,
                                errorMessage = err.message ?: err::class.java.simpleName
                            )
                        }
                    }
                )
            } catch (_: CancellationException) {
                updatePackState(packId) { cur ->
                    cur.copy(
                        status = PackInstallStatus.NOT_INSTALLED,
                        downloadedBytes = 0L,
                        speedBytesPerSec = 0L,
                        errorMessage = null
                    )
                }
            } finally {
                activeDownloads.remove(packId)
                refreshPackStates()
            }
        }
        activeDownloads[packId] = job
    }

    fun cancelDownload(packId: CodecPackId) {
        activeDownloads.remove(packId)?.cancel()
    }

    fun requestDeletePack(packId: CodecPackId) {
        _uiState.update { it.copy(pendingDeletePackId = packId) }
    }

    fun dismissDeleteDialog() {
        _uiState.update { it.copy(pendingDeletePackId = null) }
    }

    fun confirmDeletePack() {
        val packId = _uiState.value.pendingDeletePackId ?: return
        _uiState.update { it.copy(pendingDeletePackId = null) }
        cancelDownload(packId)

        val spec = CodecCatalog.specFor(packId)
        NativePackLoader.deletePack(appContext, spec)
        if (packId == CodecPackId.RAW_LIBRAW) {
            RawDecoderEngine.clearCache()
        }
        updatePackState(packId) {
            it.copy(
                status = PackInstallStatus.NOT_INSTALLED,
                downloadedBytes = 0L,
                installedBytes = 0L,
                errorMessage = null
            )
        }
        refreshPackStates()
        _uiState.update {
            it.copy(snackbarMessage = appContext.getString(R.string.ext_deleted_notice))
        }
    }

    fun setSourceMode(mode: CodecSourceMode) {
        preferences.setSourceMode(mode)
        _uiState.update { it.copy(probeResult = null) }
    }

    fun setMirrorPreset(presetId: String) {
        preferences.setMirrorPreset(presetId)
        _uiState.update { it.copy(probeResult = null) }
    }

    fun setCustomBaseUrl(rawUrl: String): Boolean {
        val normalized = CodecSourceResolver.normalizeBaseUrl(rawUrl)
        if (normalized == null) {
            _uiState.update {
                it.copy(snackbarMessage = appContext.getString(R.string.ext_source_custom_invalid))
            }
            return false
        }
        preferences.setCustomBaseUrl(normalized)
        _uiState.update {
            it.copy(
                probeResult = null,
                snackbarMessage = appContext.getString(R.string.ext_source_custom_saved)
            )
        }
        return true
    }

    fun setPreferExtensionPlayer(enabled: Boolean) {
        preferences.setPreferExtensionPlayer(enabled)
    }

    fun setRawDecodeQuality(quality: RawDecodeQuality) {
        preferences.setRawDecodeQuality(quality)
        RawDecoderEngine.clearCache()
    }

    fun probeCurrentSource() {
        probeJob?.cancel()
        val current = settings.value
        if (current.sourceMode == CodecSourceMode.CUSTOM &&
            CodecSourceResolver.normalizeBaseUrl(current.customBaseUrl) == null
        ) {
            _uiState.update {
                it.copy(
                    isProbingSource = false,
                    probeResult = SourceProbeResult(
                        ok = false,
                        errorMessage = appContext.getString(R.string.ext_source_custom_invalid)
                    )
                )
            }
            return
        }

        _uiState.update { it.copy(isProbingSource = true, probeResult = null) }
        probeJob = viewModelScope.launch {
            val result = CodecPackManager.probeSource(appContext, current)
            _uiState.update { it.copy(isProbingSource = false, probeResult = result) }
        }
    }

    fun dismissSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun updatePackState(packId: CodecPackId, transform: (CodecPackState) -> CodecPackState) {
        _uiState.update { state ->
            val current = state.packs[packId] ?: CodecPackState(packId = packId)
            val nextMap = state.packs.toMutableMap()
            nextMap[packId] = transform(current)
            state.copy(packs = nextMap)
        }
    }
}
