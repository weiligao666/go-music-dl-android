package com.gomusicdl.android.ui.components

import android.content.ClipData
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.gomusicdl.android.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.util.concurrent.TimeUnit

internal object SongSharing {
    private const val MIME = "image/png"

    suspend fun render(context: Context, info: SongShareInfo, cover: String): Bitmap = withContext(Dispatchers.Default) {
        // Reuse the image cache. Sharing does not make a new network request for artwork.
        val art = if (cover.startsWith("https://") || cover.startsWith("http://")) {
            try {
                val request = ImageRequest.Builder(context)
                    .data(cover).size(600).allowHardware(false)
                    .networkCachePolicy(CachePolicy.DISABLED)
                    .build()
                val result = context.imageLoader.execute(request) as? SuccessResult
                (result?.drawable as? BitmapDrawable)?.bitmap
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } else null
        SongSharePoster.render(info, art)
    }

    private fun writePng(poster: Bitmap, stream: OutputStream?) {
        checkNotNull(stream).use { check(poster.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    suspend fun temporaryImage(context: Context, poster: Bitmap): Uri = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "song_posters").apply { mkdirs() }
        val expiry = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        directory.listFiles()?.filter { it.lastModified() < expiry }?.forEach { it.delete() }
        val file = File.createTempFile("music-", ".png", directory)
        try {
            writePng(poster, file.outputStream())
            FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    suspend fun saveToGallery(context: Context, poster: Bitmap) = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "GoMusic-" + System.currentTimeMillis() + ".png")
            put(MediaStore.Images.Media.MIME_TYPE, MIME)
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/GoMusic")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        try {
            writePng(poster, resolver.openOutputStream(uri))
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            check(resolver.update(uri, values, null, null) == 1)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    suspend fun saveToDocument(context: Context, poster: Bitmap, uri: Uri) = withContext(Dispatchers.IO) {
        writePng(poster, context.contentResolver.openOutputStream(uri))
    }

    private fun payload(info: SongShareInfo, image: Uri?) = Intent(Intent.ACTION_SEND).apply {
        if (image == null) {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, info.text)
        } else {
            type = MIME
            putExtra(Intent.EXTRA_STREAM, image)
            clipData = ClipData.newRawUri("音乐海报", image)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** A handoff merely opened another app. The person sharing still chooses whether to send. */
    fun launch(context: Context, info: SongShareInfo, image: Uri?, target: SongShareTarget?): Boolean {
        val send = payload(info, image)
        if (target == null) {
            val chooser = Intent.createChooser(send, if (image == null) "分享音乐" else "分享音乐海报")
            // This app also handles imported text links.
            chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java)))
            return start(context, chooser)
        }
        if (target.needsImage(info) && image == null) return false
        val pm = context.packageManager
        for (pkg in target.packages) {
            val scoped = Intent(send).setPackage(pkg)
            @Suppress("DEPRECATION")
            val handlers = pm.queryIntentActivities(scoped, PackageManager.MATCH_DEFAULT_ONLY)
            for (handler in handlers) {
                val activity = handler.activityInfo ?: continue
                if (!activity.exported || !activity.enabled || activity.packageName != pkg) continue
                if (!target.matches(pkg, activity.name, handler.loadLabel(pm).toString())) continue
                if (start(context, Intent(scoped).setClassName(pkg, activity.name))) return true
            }
        }
        return false
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: android.content.ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
