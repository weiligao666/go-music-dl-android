package com.gomusicdl.android.ui

import android.content.Context
import com.gomusicdl.android.BuildConfig
import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.data.AppUpdater
import com.gomusicdl.android.data.DiagnosticLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Cohesive coordinator extracted from [AppViewModel] managing GitHub Release update detection,
 * pre-install APK signature verification, and privacy-redacted diagnostic report preview/export.
 */
internal class UpdateAndDiagnosticCoordinator(
    private val appContext: Context,
    private val repository: AppRepository,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<MainUiState>,
    private val onToast: (String) -> Unit,
) {

    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null

    fun openUpdateDialog() {
        val st = uiState.value.updateState
        if (st.latestRelease == null && !st.isChecking) {
            checkForUpdates(userInitiated = true)
        } else {
            uiState.update { it.copy(updateState = it.updateState.copy(dialogVisible = true)) }
        }
    }

    fun dismissUpdateDialog() {
        uiState.update { it.copy(updateState = it.updateState.copy(dialogVisible = false)) }
    }

    fun checkForUpdates(userInitiated: Boolean) {
        if (uiState.value.updateState.isChecking) {
            if (userInitiated) {
                uiState.update { it.copy(updateState = it.updateState.copy(dialogVisible = true)) }
            }
            return
        }
        updateCheckJob?.cancel()
        uiState.update {
            it.copy(
                updateState = it.updateState.copy(
                    dialogVisible = if (userInitiated) true else it.updateState.dialogVisible,
                    isChecking = true,
                    checkError = "",
                )
            )
        }
        updateCheckJob = scope.launch {
            val result = AppUpdater.checkLatestRelease(BuildConfig.VERSION_NAME)
            result.onSuccess { check ->
                val cachedApk = AppUpdater.targetApkFile(appContext, check.release)
                val existingPath = if (AppUpdater.isValidCachedApk(appContext, cachedApk, check.release)) {
                    cachedApk.absolutePath
                } else {
                    ""
                }
                val ignoredVersion = repository.settings.value.ignoredUpdateVersion
                val shouldAutoPopup = !userInitiated &&
                    check.hasUpdate &&
                    !AppUpdater.normalizeVersion(ignoredVersion).equals(check.release.versionName, ignoreCase = true)

                uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            dialogVisible = userInitiated || shouldAutoPopup || it.updateState.dialogVisible,
                            isChecking = false,
                            currentVersion = check.currentVersion,
                            latestRelease = check.release,
                            hasUpdate = check.hasUpdate,
                            checkError = "",
                            downloadedApkPath = if (it.updateState.latestRelease?.versionName == check.release.versionName &&
                                it.updateState.downloadedApkPath.isNotBlank()
                            ) {
                                it.updateState.downloadedApkPath
                            } else {
                                existingPath
                            },
                            downloadError = "",
                        )
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) return@onFailure
                uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isChecking = false,
                            checkError = if (userInitiated) {
                                err.message ?: "检查更新失败，请检查网络连接"
                            } else {
                                ""
                            },
                        )
                    )
                }
            }
        }
    }

    fun startUpdateDownload() {
        val st = uiState.value.updateState
        val release = st.latestRelease ?: return
        if (st.isDownloading) return

        updateDownloadJob?.cancel()
        uiState.update {
            it.copy(
                updateState = it.updateState.copy(
                    isDownloading = true,
                    downloadBytes = 0L,
                    downloadTotalBytes = release.apkSizeBytes,
                    downloadProgress = 0f,
                    downloadError = "",
                    awaitingInstallPermission = false,
                )
            )
        }

        updateDownloadJob = scope.launch {
            val res = AppUpdater.downloadApk(appContext, release) { progress ->
                uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            downloadBytes = progress.bytesRead,
                            downloadTotalBytes = progress.totalBytes,
                            downloadProgress = progress.fraction,
                        )
                    )
                }
            }
            res.onSuccess { apkFile ->
                uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            downloadProgress = 1f,
                            downloadedApkPath = apkFile.absolutePath,
                            downloadError = "",
                        )
                    )
                }
                installDownloadedUpdate()
            }.onFailure { err ->
                if (err is CancellationException) {
                    uiState.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                isDownloading = false,
                                downloadProgress = 0f,
                                downloadBytes = 0L,
                            )
                        )
                    }
                    return@onFailure
                }
                uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            downloadError = err.message ?: "安装包下载失败，请稍后重试或点击打开发布页",
                        )
                    )
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        uiState.update {
            it.copy(
                updateState = it.updateState.copy(
                    isDownloading = false,
                    downloadBytes = 0L,
                    downloadProgress = 0f,
                    downloadError = "",
                )
            )
        }
        onToast("已取消更新下载")
    }

    fun installDownloadedUpdate() {
        val apkPath = uiState.value.updateState.downloadedApkPath
        val apkFile = File(apkPath)
        if (apkPath.isBlank() || !apkFile.exists() || apkFile.length() < 1024L) {
            uiState.update {
                it.copy(updateState = it.updateState.copy(downloadedApkPath = "", downloadError = "安装包文件不存在，请重新下载"))
            }
            return
        }
        val verifyRes = AppUpdater.verifyApkBeforeInstall(appContext, apkFile)
        if (verifyRes.isFailure) {
            runCatching { apkFile.delete() }
            val errMsg = verifyRes.exceptionOrNull()?.message ?: "安装包签名或包信息校验未通过，已阻止安装"
            uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        downloadedApkPath = "",
                        downloadError = errMsg,
                    )
                )
            }
            return
        }
        if (!AppUpdater.canRequestPackageInstalls(appContext)) {
            uiState.update { it.copy(updateState = it.updateState.copy(awaitingInstallPermission = true)) }
            onToast("请在系统设置中开启「允许安装未知应用」，返回后将自动继续安装")
            runCatching {
                appContext.startActivity(AppUpdater.createUnknownSourcesSettingsIntent(appContext))
            }.onFailure {
                onToast("无法自动打开安装权限设置，请前往系统设置授予安装未知应用权限")
            }
            return
        }
        runCatching {
            appContext.startActivity(AppUpdater.createInstallApkIntent(appContext, apkFile))
        }.onFailure { err ->
            uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        downloadError = "拉起系统安装器失败：${err.message ?: "未知错误"}",
                    )
                )
            }
        }
    }

    fun ignoreLatestUpdateVersion() {
        val release = uiState.value.updateState.latestRelease ?: return
        repository.updateSettings { it.copy(ignoredUpdateVersion = release.versionName) }
        uiState.update { it.copy(updateState = it.updateState.copy(dialogVisible = false)) }
        onToast("已忽略 ${release.displayTag} 自动提醒，仍可在设置中手动检查更新")
    }

    fun openReleasePage() {
        val url = uiState.value.updateState.latestRelease?.htmlUrl?.takeIf { it.isNotBlank() }
            ?: AppUpdater.RELEASES_PAGE_URL
        runCatching {
            appContext.startActivity(AppUpdater.createOpenUrlIntent(url))
        }.onFailure {
            onToast("无法打开浏览器访问发布页：$url")
        }
    }

    fun refreshDiagnosticSummary() {
        scope.launch(Dispatchers.IO) {
            val summary = DiagnosticLogger.getSummary(appContext)
            uiState.update { it.copy(diagnosticSummary = summary) }
        }
    }

    fun openDiagnosticViewer() {
        scope.launch(Dispatchers.IO) {
            val text = DiagnosticLogger.buildReportText(appContext, maxLines = 300)
            val summary = DiagnosticLogger.getSummary(appContext)
            uiState.update {
                it.copy(
                    diagnosticSummary = summary,
                    diagnosticPreviewText = text,
                    diagnosticViewerVisible = true,
                )
            }
        }
    }

    fun dismissDiagnosticViewer() {
        uiState.update { it.copy(diagnosticViewerVisible = false) }
    }

    fun shareDiagnosticReport() {
        scope.launch(Dispatchers.IO) {
            DiagnosticLogger.exportReportFile(appContext).onSuccess { reportFile ->
                val intent = DiagnosticLogger.createShareReportIntent(appContext, reportFile)
                withContext(Dispatchers.Main) {
                    runCatching { appContext.startActivity(intent) }
                        .onFailure { onToast("无法打开系统分享面板：${it.message ?: "未知错误"}") }
                }
            }.onFailure { err ->
                onToast("导出诊断文件失败：${err.message ?: "未知错误"}")
            }
        }
    }

    fun clearDiagnosticLogs() {
        scope.launch(Dispatchers.IO) {
            DiagnosticLogger.clearAll(appContext)
            val summary = DiagnosticLogger.getSummary(appContext)
            uiState.update {
                it.copy(
                    diagnosticSummary = summary,
                    diagnosticPreviewText = "",
                    diagnosticViewerVisible = false,
                )
            }
            onToast("已清空诊断与崩溃日志")
        }
    }
}
