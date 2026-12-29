package com.gomusicdl.android.ui

import android.content.Context
import com.gomusicdl.android.BuildConfig
import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.data.AppUpdater
import com.gomusicdl.android.data.DiagnosticLogger
import com.gomusicdl.android.data.UpdateStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    // A cancelled download may still be cleaning up staging files when the user retries.
    private val updateMutex = Mutex()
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
        val st = uiState.value.updateState
        if (st.isBusy || (!userInitiated && (st.dialogVisible || st.awaitingInstallPermission))) {
            if (userInitiated) {
                uiState.update { it.copy(updateState = it.updateState.copy(dialogVisible = true)) }
            }
            return
        }
        uiState.update {
            it.copy(
                updateState = AppUpdateUiState(
                    dialogVisible = userInitiated || it.updateState.dialogVisible,
                    isChecking = true,
                )
            )
        }
        scope.launch {
            val result = updateMutex.withLock {
                AppUpdater.checkLatestRelease(
                    currentVersion = BuildConfig.VERSION_NAME,
                    installedApk = File(appContext.applicationInfo.sourceDir),
                )
            }
            ensureActive()
            result.onSuccess { check ->
                val existingPath = if (check.hasUpdate && check.release.hasDirectApk) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            AppUpdater.targetApkFile(appContext, check.release)
                                .takeIf { AppUpdater.isValidCachedApk(appContext, it, check.release) }
                                ?.absolutePath
                        }.getOrNull().orEmpty()
                    }
                } else ""
                val ignoredVersion = repository.settings.value.ignoredUpdateVersion
                val shouldAutoPopup = !userInitiated &&
                    check.hasUpdate &&
                    !AppUpdater.normalizeVersion(ignoredVersion).equals(check.release.versionName, ignoreCase = true)

                uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            dialogVisible = shouldAutoPopup || it.updateState.dialogVisible,
                            isChecking = false,
                            currentVersion = check.currentVersion,
                            latestRelease = check.release,
                            hasUpdate = check.hasUpdate,
                            checkError = "",
                            downloadedApkPath = existingPath,
                            downloadError = "",
                        )
                    )
                }
            }.onFailure { err ->
                uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isChecking = false,
                            checkError = if (userInitiated || it.updateState.dialogVisible) {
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
        if (st.isBusy || !st.hasUpdate || !release.hasDirectApk) return

        val delta = release.delta
        uiState.update {
            it.copy(
                updateState = it.updateState.copy(
                    isDownloading = true,
                    downloadStage = if (delta != null) UpdateStage.PATCH else UpdateStage.FULL,
                    downloadBytes = 0L,
                    downloadTotalBytes = delta?.sizeBytes ?: release.apkSizeBytes,
                    downloadProgress = 0f,
                    downloadedApkPath = "",
                    downloadError = "",
                    awaitingInstallPermission = false,
                )
            )
        }

        updateDownloadJob = scope.launch {
            val res = updateMutex.withLock {
                AppUpdater.downloadApk(appContext, release) { progress ->
                    // Dispatch IO callbacks on the UI job so cancellation also drops queued progress.
                    launch {
                        uiState.update {
                            if (!it.updateState.isDownloading) return@update it
                            it.copy(
                                updateState = it.updateState.copy(
                                    downloadStage = progress.stage,
                                    downloadBytes = progress.bytesRead,
                                    downloadTotalBytes = progress.totalBytes,
                                    downloadProgress = progress.fraction,
                                )
                            )
                        }
                    }
                }
            }
            ensureActive()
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
                uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            downloadError = if (err is CancellationException) {
                                ""
                            } else {
                                err.message ?: "安装包下载失败，请稍后重试或点击打开发布页"
                            },
                        )
                    )
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        if (!uiState.value.updateState.isDownloading) return
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        uiState.update {
            it.copy(
                updateState = it.updateState.copy(
                    isDownloading = false,
                    downloadStage = UpdateStage.FULL,
                    downloadBytes = 0L,
                    downloadTotalBytes = 0L,
                    downloadProgress = 0f,
                    downloadError = "",
                )
            )
        }
        onToast("已取消更新")
    }

    fun installDownloadedUpdate() {
        val st = uiState.value.updateState
        if (st.isBusy || st.downloadedApkPath.isBlank()) return
        val apkFile = File(st.downloadedApkPath)
        uiState.update {
            it.copy(
                updateState = it.updateState.copy(
                    isVerifyingInstall = true,
                    awaitingInstallPermission = false,
                    downloadError = "",
                )
            )
        }
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                AppUpdater.verifyApkBeforeInstall(appContext, apkFile).exceptionOrNull()?.also {
                    runCatching { apkFile.delete() }
                }
            }
            uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        isVerifyingInstall = false,
                        downloadedApkPath = if (error == null) apkFile.absolutePath else "",
                        downloadError = if (error == null) "" else error.message ?: "安装包签名或包信息校验未通过，已阻止安装",
                    )
                )
            }
            if (error == null) requestInstall(apkFile)
        }
    }

    private fun requestInstall(apkFile: File) {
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
