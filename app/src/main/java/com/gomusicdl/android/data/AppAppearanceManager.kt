package com.gomusicdl.android.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.webkit.MimeTypeMap
import com.gomusicdl.android.model.AppIconPreset
import com.gomusicdl.android.model.SplashCoverMode
import java.io.File

/**
 * Manages launcher icon alias switching and user-selected custom splash media storage.
 */
object AppAppearanceManager {

    private const val APPEARANCE_DIR = "appearance"
    private const val CUSTOM_SPLASH_PREFIX = "custom_splash_"
    private const val MAX_CUSTOM_SPLASH_BYTES = 15L * 1024L * 1024L

    fun isAliasEnabled(context: Context, preset: AppIconPreset): Boolean {
        val pm = context.packageManager
        val component = ComponentName(context, preset.aliasClassName)
        return when (pm.getComponentEnabledSetting(component)) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> false
            else -> preset == AppIconPreset.GIRL
        }
    }

    fun activeLauncherIcon(context: Context): AppIconPreset {
        return AppIconPreset.entries.firstOrNull { isAliasEnabled(context, it) } ?: AppIconPreset.GIRL
    }

    /**
     * Enables the target launcher alias before disabling others so the app is never left without
     * a launcher entry. Uses DONT_KILL_APP and is best invoked in Activity.onStop() so switching
     * icons never interrupts the user while editing Settings.
     */
    fun syncLauncherIcon(context: Context, desired: AppIconPreset): Boolean {
        val appContext = context.applicationContext
        val pm = appContext.packageManager
        val alreadyMatched = AppIconPreset.entries.all { preset ->
            isAliasEnabled(appContext, preset) == (preset == desired)
        }
        if (alreadyMatched) return false

        val desiredComponent = ComponentName(appContext, desired.aliasClassName)
        pm.setComponentEnabledSetting(
            desiredComponent,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
        AppIconPreset.entries
            .filter { it != desired }
            .forEach { other ->
                pm.setComponentEnabledSetting(
                    ComponentName(appContext, other.aliasClassName),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        return true
    }

    fun resolveEffectiveSplashMode(mode: SplashCoverMode, customSplashPath: String): SplashCoverMode {
        if (mode == SplashCoverMode.CUSTOM) {
            if (customSplashPath.isNotBlank() && File(customSplashPath).let { it.exists() && it.length() > 0L }) {
                return SplashCoverMode.CUSTOM
            }
            return SplashCoverMode.GIRL
        }
        return mode
    }

    fun importCustomSplash(context: Context, uri: Uri): Result<String> = runCatching {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri).orEmpty()
        val ext = extensionForMime(mime)
        val dir = File(context.filesDir, APPEARANCE_DIR).apply { mkdirs() }
        val target = File(dir, "${CUSTOM_SPLASH_PREFIX}${System.currentTimeMillis()}.$ext")

        var totalBytes = 0L
        resolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    totalBytes += read
                    if (totalBytes > MAX_CUSTOM_SPLASH_BYTES) {
                        throw IllegalArgumentException("所选图片超过 15 MB，请换一张小一点的图片或动图")
                    }
                    output.write(buf, 0, read)
                }
            }
        } ?: throw IllegalArgumentException("无法读取所选图片")

        if (totalBytes == 0L || !isValidImageFile(target)) {
            target.delete()
            throw IllegalArgumentException("不支持该文件格式，请选择 PNG / JPG / WebP / GIF 图片")
        }

        // Clean up older custom splash files so private storage stays lean
        dir.listFiles()?.forEach { old ->
            if (old.name.startsWith(CUSTOM_SPLASH_PREFIX) && old.absolutePath != target.absolutePath) {
                old.delete()
            }
        }
        target.absolutePath
    }

    fun clearCustomSplash(context: Context) {
        val dir = File(context.filesDir, APPEARANCE_DIR)
        dir.listFiles()?.forEach { f ->
            if (f.name.startsWith(CUSTOM_SPLASH_PREFIX)) {
                f.delete()
            }
        }
    }

    private fun extensionForMime(mime: String): String {
        val normalized = mime.lowercase()
        return when {
            normalized.contains("webp") -> "webp"
            normalized.contains("gif") -> "gif"
            normalized.contains("png") -> "png"
            normalized.contains("jpeg") || normalized.contains("jpg") -> "jpg"
            else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(normalized)
                ?.takeIf { it.isNotBlank() && it.length <= 5 }
                ?: "img"
        }
    }

    private fun isValidImageFile(file: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(file))
            }.isSuccess
            if (decoded) return true
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        return opts.outWidth > 0 && opts.outHeight > 0
    }
}
