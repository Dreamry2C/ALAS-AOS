package com.aliothmoon.maafw.update

import android.app.Application
import android.content.Intent
import androidx.core.content.FileProvider
import com.aliothmoon.maafw.BuildConfig
import com.aliothmoon.maafw.MaaDispatchers
import com.aliothmoon.maafw.settings.AppSettingsGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

sealed interface AppUpdateCheckStatus {
    data object Idle : AppUpdateCheckStatus
    data object Checking : AppUpdateCheckStatus
    data object UpToDate : AppUpdateCheckStatus
    data class UpdateAvailable(
        val release: AppReleaseInfo,
        val apkAsset: AppReleaseAsset?,
    ) : AppUpdateCheckStatus
    data class Failed(val detail: String?) : AppUpdateCheckStatus
}

enum class DownloadError {
    NO_ASSET,
    INSUFFICIENT_STORAGE,
    NETWORK_OR_VERIFY,
}

sealed interface AppUpdateDownloadState {
    data object Idle : AppUpdateDownloadState
    data class Downloading(
        val doneBytes: Long,
        val totalBytes: Long,
        val bytesPerSecond: Long,
    ) : AppUpdateDownloadState
    data class Downloaded(val apkFile: File) : AppUpdateDownloadState
    data class Failed(val reason: DownloadError, val detail: String? = null) : AppUpdateDownloadState
}

data class AppUpdateUiState(
    val checkStatus: AppUpdateCheckStatus = AppUpdateCheckStatus.Idle,
    val downloadState: AppUpdateDownloadState = AppUpdateDownloadState.Idle,
    val promptVisible: Boolean = false,
    val lastCheckManual: Boolean = false,
)

class AppUpdateManager(
    private val app: Application,
    private val scope: CoroutineScope,
    private val appSettings: AppSettingsGateway,
    private val client: AppUpdateClient = AppUpdateClient(),
) {

    private val _state = MutableStateFlow(AppUpdateUiState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    private val startupChecked = AtomicBoolean(false)
    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    private val updatesDir: File get() = File(app.cacheDir, "updates")

    fun checkOnStartupIfNeeded() {
        if (!appSettings.appUpdatePromptEnabled.value) return
        if (!startupChecked.compareAndSet(false, true)) return
        runCheck(manual = false)
    }

    fun checkManually() {
        if (_state.value.checkStatus is AppUpdateCheckStatus.Checking) return
        if (_state.value.downloadState is AppUpdateDownloadState.Downloading) return
        runCheck(manual = true)
    }

    private fun runCheck(manual: Boolean) {
        checkJob?.cancel()
        checkJob = scope.launch(MaaDispatchers.IO) {
            _state.update {
                it.copy(
                    checkStatus = AppUpdateCheckStatus.Checking,
                    lastCheckManual = manual,
                )
            }
            try {
                val release = client.fetchLatestRelease()
                val current = AppVersion.parse(BuildConfig.VERSION_NAME)
                val isNewer = release != null && current != null && release.version > current
                if (isNewer) {
                    val edition = detectEdition()
                    val asset = AppReleaseAssetSelector.selectApkAsset(
                        release = release,
                        runtimeAbi = BuildConfig.RUNTIME_ABI,
                        edition = edition,
                    )
                    _state.update {
                        it.copy(
                            checkStatus = AppUpdateCheckStatus.UpdateAvailable(release, asset),
                            downloadState = AppUpdateDownloadState.Idle,
                            promptVisible = true,
                            lastCheckManual = manual,
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            checkStatus = AppUpdateCheckStatus.UpToDate,
                            promptVisible = false,
                            lastCheckManual = manual,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "AOS update check failed (manual=%s)", manual)
                _state.update {
                    it.copy(
                        checkStatus = if (manual) AppUpdateCheckStatus.Failed(e.message) else AppUpdateCheckStatus.Idle,
                        lastCheckManual = manual,
                    )
                }
            }
        }
    }

    fun showPrompt() {
        if (_state.value.checkStatus is AppUpdateCheckStatus.UpdateAvailable) {
            _state.update { it.copy(promptVisible = true) }
        }
    }

    fun dismissPrompt() {
        if (_state.value.downloadState is AppUpdateDownloadState.Downloading) return
        _state.update { it.copy(promptVisible = false) }
    }

    fun disableUpdatePrompts() {
        if (_state.value.downloadState is AppUpdateDownloadState.Downloading) return
        _state.update { it.copy(promptVisible = false) }
        scope.launch {
            appSettings.setAppUpdatePromptEnabled(false)
        }
    }

    fun startDownload() {
        val available = _state.value.checkStatus as? AppUpdateCheckStatus.UpdateAvailable ?: return
        if (_state.value.downloadState is AppUpdateDownloadState.Downloading) return
        val asset = available.apkAsset
        if (asset == null) {
            _state.update {
                it.copy(downloadState = AppUpdateDownloadState.Failed(DownloadError.NO_ASSET))
            }
            return
        }

        val dir = updatesDir
        dir.mkdirs()
        if (asset.sizeBytes > 0L) {
            val required = asset.sizeBytes + STORAGE_HEADROOM_BYTES
            if (dir.usableSpace < required) {
                _state.update {
                    it.copy(downloadState = AppUpdateDownloadState.Failed(DownloadError.INSUFFICIENT_STORAGE))
                }
                return
            }
        }

        downloadJob?.cancel()
        downloadJob = scope.launch(MaaDispatchers.IO) {
            _state.update {
                it.copy(
                    promptVisible = true,
                    downloadState = AppUpdateDownloadState.Downloading(
                        doneBytes = 0L,
                        totalBytes = asset.sizeBytes,
                        bytesPerSecond = 0L,
                    ),
                )
            }
            try {
                dir.listFiles()?.forEach { old -> runCatching { old.deleteRecursively() } }
                val useMirror = appSettings.rootfsUseMirror.value
                val mirrors = appSettings.rootfsMirrors.value
                val apkCandidates = AppReleaseAssetSelector.candidateDownloadUrls(
                    directUrl = asset.downloadUrl,
                    useMirror = useMirror,
                    mirrors = mirrors,
                )
                val expectedSha256 = available.release.checksumsUrl?.let { checksumsUrl ->
                    val checksumCandidates = AppReleaseAssetSelector.candidateDownloadUrls(
                        directUrl = checksumsUrl,
                        useMirror = useMirror,
                        mirrors = mirrors,
                    )
                    client.fetchExpectedSha256(checksumCandidates, asset.name)
                }
                val file = client.downloadApk(
                    workDir = dir,
                    fileName = asset.name,
                    candidates = apkCandidates,
                    expectedSizeBytes = asset.sizeBytes,
                    expectedSha256 = expectedSha256,
                    isCancelled = { !isActive },
                    onProgress = { progress ->
                        _state.update {
                            it.copy(
                                downloadState = AppUpdateDownloadState.Downloading(
                                    doneBytes = progress.doneBytes,
                                    totalBytes = progress.totalBytes,
                                    bytesPerSecond = progress.bytesPerSecond,
                                ),
                            )
                        }
                    },
                )
                _state.update {
                    it.copy(downloadState = AppUpdateDownloadState.Downloaded(file))
                }
            } catch (e: CancellationException) {
                cleanPartFiles()
                _state.update {
                    if (it.downloadState is AppUpdateDownloadState.Downloading) {
                        it.copy(downloadState = AppUpdateDownloadState.Idle)
                    } else {
                        it
                    }
                }
                throw e
            } catch (e: Exception) {
                Timber.w(e, "AOS update download failed")
                cleanPartFiles()
                _state.update {
                    it.copy(
                        downloadState = AppUpdateDownloadState.Failed(
                            reason = DownloadError.NETWORK_OR_VERIFY,
                            detail = e.message,
                        ),
                    )
                }
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        scope.launch(MaaDispatchers.IO) {
            cleanPartFiles()
        }
        _state.update { it.copy(downloadState = AppUpdateDownloadState.Idle) }
    }

    fun createInstallIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, MIME_APK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun detectEdition(): AppEdition {
        if (BuildConfig.RUNTIME_ABI == "universal") return AppEdition.LITE
        val hasBundledRootfs = runCatching {
            app.assets.open(ASSET_ARCHIVE).use { }
            true
        }.getOrDefault(false)
        return if (hasBundledRootfs) AppEdition.FULL else AppEdition.LITE
    }

    private fun cleanPartFiles() {
        runCatching {
            updatesDir.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
        }
    }

    private companion object {
        const val ASSET_ARCHIVE = "rootfs/rootfs.tar.xz"
        const val MIME_APK = "application/vnd.android.package-archive"
        const val STORAGE_HEADROOM_BYTES = 64L * 1024 * 1024
    }
}
