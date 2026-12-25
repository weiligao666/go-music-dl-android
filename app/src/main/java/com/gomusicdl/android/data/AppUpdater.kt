package com.gomusicdl.android.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.gomusicdl.android.engine.HttpClientFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

data class ReleaseUpdateInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkDownloadUrl: String,
    val apkFileName: String,
    val apkSizeBytes: Long,
    val apkSha256: String,
    val publishedAt: String,
) {
    val displayTag: String
        get() = AppUpdater.displayVersionTag(versionName.ifBlank { tagName })

    val hasDirectApk: Boolean
        get() = apkDownloadUrl.isNotBlank()
}

data class UpdateCheckResult(
    val currentVersion: String,
    val release: ReleaseUpdateInfo,
    val hasUpdate: Boolean,
    val checkedAtMs: Long = System.currentTimeMillis(),
)

data class UpdateDownloadProgress(
    val bytesRead: Long,
    val totalBytes: Long,
) {
    val fraction: Float
        get() = if (totalBytes > 0L) {
            (bytesRead.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
}

data class ApkArchiveInspection(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val signerSha256Digests: Set<String>,
)

data class ApkPreInstallValidation(
    val isValid: Boolean,
    val errorMessage: String = "",
)

object AppUpdater {

    const val REPO_OWNER = "weiligao666"
    const val REPO_NAME = "go-music-dl-android"
    const val DEFAULT_APK_ASSET_NAME = "go-music-android.apk"
    const val RELEASES_PAGE_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"
    const val LATEST_API_URL = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    const val LATEST_WEB_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/latest"
    private const val UPDATE_CACHE_DIR = "apk_updates"

    private val SHA256_BODY_REGEX = Regex(
        pattern = """SHA-256[：:\s`*]*([0-9a-fA-F]{64})""",
        option = RegexOption.IGNORE_CASE,
    )
    private val RELEASE_TAG_LOCATION_REGEX = Regex("""/releases/tag/([^/?#]+)""")

    fun normalizeVersion(raw: String): String {
        return raw.trim().removePrefix("v").removePrefix("V").trim()
    }

    fun displayVersionTag(raw: String): String {
        val cleaned = normalizeVersion(raw)
        return if (cleaned.isBlank()) "" else "v$cleaned"
    }

    fun isNewerVersion(remote: String, current: String): Boolean {
        return compareVersions(remote, current) > 0
    }

    /**
     * Semantic version comparison (supports leading 'v', arbitrary dot segments, and pre-release tags).
     * Returns >0 when [left] is newer than [right], <0 when older, 0 when equal.
     */
    fun compareVersions(left: String, right: String): Int {
        val normLeft = normalizeVersion(left)
        val normRight = normalizeVersion(right)
        if (normLeft == normRight) return 0
        if (normLeft.isBlank()) return -1
        if (normRight.isBlank()) return 1

        val (leftCoreRaw, leftPre) = splitCoreAndPreRelease(normLeft)
        val (rightCoreRaw, rightPre) = splitCoreAndPreRelease(normRight)

        val leftParts = leftCoreRaw.split('.').map { extractLeadingInt(it) }
        val rightParts = rightCoreRaw.split('.').map { extractLeadingInt(it) }
        val maxLen = maxOf(leftParts.size, rightParts.size)
        for (i in 0 until maxLen) {
            val l = leftParts.getOrElse(i) { 0 }
            val r = rightParts.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }

        // Release version is newer than pre-release of the same core version
        if (leftPre.isEmpty() && rightPre.isEmpty()) return 0
        if (leftPre.isEmpty()) return 1
        if (rightPre.isEmpty()) return -1

        val leftPreParts = leftPre.split('.')
        val rightPreParts = rightPre.split('.')
        val maxPre = maxOf(leftPreParts.size, rightPreParts.size)
        for (i in 0 until maxPre) {
            val lp = leftPreParts.getOrNull(i)
            val rp = rightPreParts.getOrNull(i)
            if (lp == null) return -1
            if (rp == null) return 1
            val li = lp.toIntOrNull()
            val ri = rp.toIntOrNull()
            val cmp = if (li != null && ri != null) {
                li.compareTo(ri)
            } else {
                lp.compareTo(rp, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    private fun splitCoreAndPreRelease(version: String): Pair<String, String> {
        val withoutBuild = version.substringBefore('+')
        val dashIdx = withoutBuild.indexOf('-')
        return if (dashIdx >= 0) {
            withoutBuild.substring(0, dashIdx) to withoutBuild.substring(dashIdx + 1)
        } else {
            withoutBuild to ""
        }
    }

    private fun extractLeadingInt(segment: String): Int {
        val digits = segment.trim().takeWhile { it.isDigit() }
        return digits.toIntOrNull() ?: 0
    }

    suspend fun checkLatestRelease(currentVersion: String): Result<UpdateCheckResult> = withContext(Dispatchers.IO) {
        runCatching {
            val normalizedCurrent = normalizeVersion(currentVersion)
            val release = fetchViaGitHubApi(normalizedCurrent)
                ?: fetchViaLatestRedirect(normalizedCurrent)
                ?: throw IOException("无法连接 GitHub 获取最新版本，请检查网络或稍后重试")

            val hasUpdate = isNewerVersion(release.versionName, normalizedCurrent)
            DiagnosticLogger.info(
                "Updater",
                "Checked latest release: current=v$normalizedCurrent latest=${release.displayTag} hasUpdate=$hasUpdate sha256Present=${release.apkSha256.isNotBlank()}",
            )
            UpdateCheckResult(
                currentVersion = normalizedCurrent,
                release = release,
                hasUpdate = hasUpdate,
            )
        }.onFailure { err ->
            DiagnosticLogger.warn("Updater", "Check latest release failed", err)
        }
    }

    private fun fetchViaGitHubApi(currentVersion: String): ReleaseUpdateInfo? {
        val req = Request.Builder()
            .url(LATEST_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "GoMusicAndroid/$currentVersion")
            .get()
            .build()

        return runCatching {
            HttpClientFactory.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                parseReleaseApiJson(body)
            }
        }.getOrNull()
    }

    private fun fetchViaLatestRedirect(currentVersion: String): ReleaseUpdateInfo? {
        var currentUrl = LATEST_WEB_URL
        repeat(3) {
            val req = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", "GoMusicAndroid/$currentVersion")
                .get()
                .build()
            val location = runCatching {
                HttpClientFactory.noRedirectClient.newCall(req).execute().use { resp ->
                    resp.header("Location").orEmpty()
                }
            }.getOrNull().orEmpty()
            if (location.isBlank()) return null
            parseReleaseRedirectLocation(location)?.let { return it }
            currentUrl = if (location.startsWith("http://") || location.startsWith("https://")) {
                location
            } else {
                "https://github.com$location"
            }
        }
        return null
    }

    internal fun parseReleaseApiJson(jsonText: String): ReleaseUpdateInfo? {
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val tagName = obj.optString("tag_name").trim()
        if (tagName.isBlank()) return null

        val versionName = normalizeVersion(tagName)
        val title = obj.optString("name").trim().ifBlank { "Go Music Android ${displayVersionTag(versionName)}" }
        val body = obj.optString("body").trim()
        val htmlUrl = obj.optString("html_url").trim()
            .ifBlank { "https://github.com/$REPO_OWNER/$REPO_NAME/releases/tag/$tagName" }
        val publishedAt = obj.optString("published_at").trim()

        var apkUrl = ""
        var apkName = ""
        var apkSize = 0L
        var apkSha256 = ""

        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name").trim()
                val downloadUrl = asset.optString("browser_download_url").trim()
                if (!name.endsWith(".apk", ignoreCase = true) || downloadUrl.isBlank()) continue

                val isPreferred = name.equals(DEFAULT_APK_ASSET_NAME, ignoreCase = true)
                if (apkUrl.isBlank() || isPreferred) {
                    apkUrl = downloadUrl
                    apkName = name
                    apkSize = asset.optLong("size", 0L).coerceAtLeast(0L)
                    val rawDigest = asset.optString("digest").trim()
                    apkSha256 = extractSha256(rawDigest)
                    if (isPreferred) break
                }
            }
        }

        if (apkSha256.isBlank() && body.isNotBlank()) {
            apkSha256 = SHA256_BODY_REGEX.find(body)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty()
        }

        return ReleaseUpdateInfo(
            tagName = tagName,
            versionName = versionName,
            title = title,
            releaseNotes = body,
            htmlUrl = htmlUrl,
            apkDownloadUrl = apkUrl,
            apkFileName = apkName.ifBlank { DEFAULT_APK_ASSET_NAME },
            apkSizeBytes = apkSize,
            apkSha256 = apkSha256,
            publishedAt = publishedAt,
        )
    }

    internal fun parseReleaseRedirectLocation(location: String): ReleaseUpdateInfo? {
        if (location.isBlank()) return null
        val tagName = RELEASE_TAG_LOCATION_REGEX.find(location)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (tagName.isBlank()) return null
        val versionName = normalizeVersion(tagName)
        val htmlUrl = if (location.startsWith("http://") || location.startsWith("https://")) {
            location
        } else {
            "https://github.com$location"
        }
        return ReleaseUpdateInfo(
            tagName = tagName,
            versionName = versionName,
            title = "Go Music Android ${displayVersionTag(versionName)}",
            releaseNotes = "",
            htmlUrl = htmlUrl,
            apkDownloadUrl = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/download/$tagName/$DEFAULT_APK_ASSET_NAME",
            apkFileName = DEFAULT_APK_ASSET_NAME,
            apkSizeBytes = 0L,
            apkSha256 = "",
            publishedAt = "",
        )
    }

    private fun extractSha256(rawDigest: String): String {
        val cleaned = rawDigest.trim().removePrefix("sha256:").removePrefix("SHA256:").trim()
        return if (cleaned.length == 64 && cleaned.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            cleaned.lowercase(Locale.ROOT)
        } else {
            ""
        }
    }

    fun formatReleaseNotes(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        val lines = rawBody.replace("\r\n", "\n").split('\n')
        val out = mutableListOf<String>()
        for (raw in lines) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed == "---" || trimmed == "***") break
            if (trimmed.startsWith("## ") || trimmed.startsWith("# ")) {
                // Skip top version title line that repeats dialog header
                if (out.isEmpty()) continue
                out.add(trimmed.trimStart('#', ' '))
                continue
            }
            val cleaned = trimmed
                .replace(Regex("""\*\*(.+?)\*\*"""), "$1")
                .replace("`", "")
            val formatted = when {
                cleaned.startsWith("- ") -> "• " + cleaned.removePrefix("- ").trim()
                cleaned.startsWith("* ") -> "• " + cleaned.removePrefix("* ").trim()
                else -> cleaned
            }
            if (formatted.isNotBlank()) out.add(formatted)
        }
        return out.joinToString("\n")
    }

    fun updateDir(context: Context): File =
        File(context.cacheDir, UPDATE_CACHE_DIR).apply { mkdirs() }

    fun targetApkFile(context: Context, release: ReleaseUpdateInfo): File {
        val safeTag = release.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_").ifBlank { "latest" }
        return File(updateDir(context), "go-music-android-v$safeTag.apk")
    }

    /**
     * Pure pre-install validation checking package identity, non-downgrade versionCode, and
     * signing certificate SHA-256 match against the currently installed application.
     */
    internal fun validateApkAgainstInstalled(
        archive: ApkArchiveInspection?,
        installedPackageName: String,
        installedVersionCode: Long,
        installedSignerSha256Digests: Set<String>,
        allowSameOrNewerOnly: Boolean = true,
    ): ApkPreInstallValidation {
        if (archive == null) {
            return ApkPreInstallValidation(
                isValid = false,
                errorMessage = "安装包解析失败，文件可能已损坏或不完整，请重新下载",
            )
        }
        if (archive.packageName != installedPackageName) {
            return ApkPreInstallValidation(
                isValid = false,
                errorMessage = "安装包应用包名不匹配（${archive.packageName}），已拒绝安装",
            )
        }
        val archiveSigners = normalizeDigestSet(archive.signerSha256Digests)
        if (archiveSigners.isEmpty()) {
            return ApkPreInstallValidation(
                isValid = false,
                errorMessage = "安装包缺少有效签名证书，已拒绝安装",
            )
        }
        val installedSigners = normalizeDigestSet(installedSignerSha256Digests)
        if (installedSigners.isNotEmpty() && archiveSigners.intersect(installedSigners).isEmpty()) {
            return ApkPreInstallValidation(
                isValid = false,
                errorMessage = "安装包签名证书与当前版本不一致，无法覆盖安装，请前往发布页核实",
            )
        }
        if (allowSameOrNewerOnly &&
            archive.versionCode > 0L &&
            installedVersionCode > 0L &&
            archive.versionCode < installedVersionCode
        ) {
            return ApkPreInstallValidation(
                isValid = false,
                errorMessage = "安装包内部版本号（${archive.versionCode}）低于当前已安装版本（$installedVersionCode），已阻止降级覆盖",
            )
        }
        return ApkPreInstallValidation(isValid = true)
    }

    private fun normalizeDigestSet(digests: Set<String>): Set<String> {
        return digests
            .map { it.trim().replace(":", "").lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() }
            .toSet()
    }

    internal fun sha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    /**
     * Inspects [apkFile] with Android [PackageManager] and validates its packageName, versionCode,
     * and signing certificate SHA-256 against the currently running app before invoking the system installer.
     */
    fun verifyApkBeforeInstall(context: Context, apkFile: File): Result<ApkArchiveInspection> {
        return runCatching {
            if (!apkFile.exists() || !apkFile.isFile || apkFile.length() < 1024L) {
                throw IOException("安装包文件不存在或大小异常，请重新下载")
            }
            val archive = inspectApkArchive(context, apkFile)
            val installed = inspectInstalledPackage(context)
            val validation = validateApkAgainstInstalled(
                archive = archive,
                installedPackageName = installed?.packageName ?: context.packageName,
                installedVersionCode = installed?.versionCode ?: 0L,
                installedSignerSha256Digests = installed?.signerSha256Digests.orEmpty(),
            )
            if (!validation.isValid) {
                DiagnosticLogger.error(
                    "Updater",
                    "APK pre-install verification rejected: reason=${validation.errorMessage} " +
                        "archivePkg=${archive?.packageName} archiveVc=${archive?.versionCode} " +
                        "archiveSigners=${archive?.signerSha256Digests}",
                )
                throw SecurityException(validation.errorMessage)
            }
            requireNotNull(archive)
            DiagnosticLogger.info(
                "Updater",
                "APK signature & metadata verified: pkg=${archive.packageName} " +
                    "v=${archive.versionName}(${archive.versionCode}) signer=${archive.signerSha256Digests.firstOrNull()?.take(16)}...",
            )
            archive
        }
    }

    private fun inspectInstalledPackage(context: Context): ApkArchiveInspection? {
        val pm = context.packageManager
        val pkgName = context.packageName
        val info = runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                    pm.getPackageInfo(
                        pkgName,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                    )
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
                }
                else -> {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
                }
            }
        }.getOrNull() ?: return null

        var signers = extractSignerDigests(info)
        if (signers.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val legacy = runCatching {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
            }.getOrNull()
            if (legacy != null) {
                signers = extractSignerDigests(legacy)
            }
        }
        return ApkArchiveInspection(
            packageName = info.packageName.orEmpty(),
            versionCode = extractVersionCode(info),
            versionName = info.versionName.orEmpty(),
            signerSha256Digests = signers,
        )
    }

    private fun inspectApkArchive(context: Context, apkFile: File): ApkArchiveInspection? {
        val pm = context.packageManager
        val path = apkFile.absolutePath
        val primaryInfo = runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                    pm.getPackageArchiveInfo(
                        path,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                    )
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
                }
                else -> {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)
                }
            }
        }.getOrNull()

        var signers = primaryInfo?.let { extractSignerDigests(it) }.orEmpty()
        var effectiveInfo = primaryInfo

        // Fallback for Android 9–11 ROMs where getPackageArchiveInfo only populates legacy GET_SIGNATURES
        if (signers.isEmpty()) {
            val legacyInfo = runCatching {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)
            }.getOrNull()
            if (legacyInfo != null) {
                if (effectiveInfo == null) effectiveInfo = legacyInfo
                signers = extractSignerDigests(legacyInfo)
            }
        }

        val info = effectiveInfo ?: return null
        return ApkArchiveInspection(
            packageName = info.packageName.orEmpty(),
            versionCode = extractVersionCode(info),
            versionName = info.versionName.orEmpty(),
            signerSha256Digests = signers,
        )
    }

    private fun extractVersionCode(info: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    }

    private fun extractSignerDigests(info: PackageInfo): Set<String> {
        val signatures = mutableListOf<Signature>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            if (signingInfo != null) {
                signingInfo.apkContentsSigners?.let { signatures.addAll(it) }
                if (!signingInfo.hasMultipleSigners()) {
                    signingInfo.signingCertificateHistory?.let { signatures.addAll(it) }
                }
            }
        }
        if (signatures.isEmpty()) {
            @Suppress("DEPRECATION")
            info.signatures?.let { signatures.addAll(it) }
        }
        return signatures
            .mapNotNull { sig ->
                runCatching { sha256Hex(sig.toByteArray()) }.getOrNull()
            }
            .toSet()
    }

    suspend fun downloadApk(
        context: Context,
        release: ReleaseUpdateInfo,
        onProgress: (UpdateDownloadProgress) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val url = release.apkDownloadUrl.trim()
            if (url.isBlank()) throw IOException("该版本未提供 APK 直链，请点击「打开发布页」手动下载")

            val dir = updateDir(context)
            val targetFile = targetApkFile(context, release)

            // Reuse verified cached APK (checks ZIP magic, SHA-256, and APK signing certificate)
            if (isValidCachedApk(context, targetFile, release)) {
                val len = targetFile.length()
                DiagnosticLogger.info("Updater", "Reusing verified cached update APK: ${targetFile.name} ($len bytes)")
                onProgress(UpdateDownloadProgress(bytesRead = len, totalBytes = len))
                return@runCatching targetFile
            }

            // Clean stale files in apk_updates
            dir.listFiles()?.forEach { existing ->
                if (existing.isFile && existing.name != targetFile.name) {
                    runCatching { existing.delete() }
                }
            }

            // Keep .apk suffix on staging file so OEM PackageManager archive parsers inspect it cleanly
            val stagingFile = File(dir, "staging_${targetFile.name}")
            if (stagingFile.exists()) stagingFile.delete()

            val req = Request.Builder()
                .url(url)
                .header("User-Agent", HttpClientFactory.UA_CHROME)
                .header("Accept", "application/octet-stream, application/vnd.android.package-archive, */*")
                .get()
                .build()

            try {
                HttpClientFactory.downloadClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("下载安装包失败（HTTP ${resp.code}），可改用「打开发布页」下载")
                    }
                    val body = resp.body ?: throw IOException("安装包响应为空")
                    val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buf = ByteArray(32 * 1024)
                    var bytesRead = 0L
                    var lastEmitMs = 0L
                    var checkedMagic = false

                    body.byteStream().use { input ->
                        FileOutputStream(stagingFile).use { output ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n <= 0) break
                                if (!checkedMagic) {
                                    checkedMagic = true
                                    if (n < 4 || !isZipMagic(buf)) {
                                        throw IOException("下载内容不是有效的 APK 安装包，请点击「打开发布页」下载")
                                    }
                                }
                                output.write(buf, 0, n)
                                digest.update(buf, 0, n)
                                bytesRead += n
                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 120L) {
                                    lastEmitMs = now
                                    onProgress(UpdateDownloadProgress(bytesRead, totalBytes))
                                }
                            }
                            output.flush()
                        }
                    }

                    if (bytesRead <= 0L) {
                        throw IOException("安装包下载不完整（0 字节）")
                    }

                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (release.apkSha256.isNotBlank() && !actualSha.equals(release.apkSha256, ignoreCase = true)) {
                        DiagnosticLogger.error(
                            "Updater",
                            "APK SHA-256 mismatch: expected=${release.apkSha256} actual=$actualSha",
                        )
                        throw IOException("安装包 SHA-256 校验失败，请重试或前往发布页下载")
                    }

                    // Pre-install package & signing certificate verification before promoting to cache
                    verifyApkBeforeInstall(context, stagingFile).getOrThrow()

                    onProgress(UpdateDownloadProgress(bytesRead, maxOf(bytesRead, totalBytes)))
                }

                if (targetFile.exists()) targetFile.delete()
                if (!stagingFile.renameTo(targetFile)) {
                    stagingFile.copyTo(targetFile, overwrite = true)
                    stagingFile.delete()
                }
                DiagnosticLogger.info("Updater", "Update APK downloaded & verified: ${targetFile.name}")
                targetFile
            } catch (e: Throwable) {
                runCatching { stagingFile.delete() }
                if (e !is kotlinx.coroutines.CancellationException) {
                    DiagnosticLogger.warn("Updater", "Download update APK failed", e)
                }
                throw e
            }
        }
    }

    internal fun isValidCachedApk(context: Context, file: File, release: ReleaseUpdateInfo): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 1024L) return false
        val head = ByteArray(4)
        val readHead = runCatching {
            FileInputStream(file).use { it.read(head) }
        }.getOrDefault(0)
        if (readHead < 4 || !isZipMagic(head)) return false

        val hashOrSizeMatches = if (release.apkSha256.isNotBlank()) {
            computeFileSha256(file).equals(release.apkSha256, ignoreCase = true)
        } else {
            release.apkSizeBytes > 0L && file.length() == release.apkSizeBytes
        }
        if (!hashOrSizeMatches) return false

        return verifyApkBeforeInstall(context, file).isSuccess
    }

    private fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isZipMagic(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun createInstallApkIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun createUnknownSourcesSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun createOpenUrlIntent(url: String): Intent {
        return Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return if (mb >= 1.0) {
            String.format(Locale.ROOT, "%.1f MB", mb)
        } else {
            String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
        }
    }
}
