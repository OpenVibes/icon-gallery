package com.openvibes.icongallery

import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** The things a picture can do on this phone: be saved, shared, hung as the wallpaper, or brought in. */
object Phone {
    private val PHOTOS = setOf("png", "jpg", "webp", "gif", "avif", "heic")
    private val DRAWN = setOf("png", "jpg", "webp", "gif", "heic", "bmp")

    private fun scratch(c: Context, dir: String) = File(c.cacheDir, dir).apply { mkdirs() }

    /** Saves the original. Returns where it went, for the message. */
    suspend fun save(c: Context, api: Api, i: Item): String = withContext(Dispatchers.IO) {
        val name = safeName(i.filename, "${i.id}.${i.ext}")
        val tmp = File.createTempFile("save", null, scratch(c, "saving"))
        try {
            api.download(i, tmp)
            val photo = i.ext in PHOTOS
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, i.mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, (if (photo) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS) + "/Icon Gallery")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val cr = c.contentResolver
            val uri = cr.insert(if (photo) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("This phone wouldn't make the file.")
            try {
                (cr.openOutputStream(uri) ?: throw IOException("This phone wouldn't make the file.")).use { out -> tmp.inputStream().use { it.copyTo(out) } }
                cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                cr.delete(uri, null, null)
                throw e
            }
            if (photo) "Pictures" else "Downloads"
        } finally {
            tmp.delete()
        }
    }

    suspend fun wallpaper(c: Context, api: Api, i: Item, home: Boolean, lock: Boolean) = withContext(Dispatchers.IO) {
        val tmp = File.createTempFile("wall", null, scratch(c, "saving"))
        try {
            api.download(i, tmp, png = i.ext !in DRAWN)
            val which = (if (home) WallpaperManager.FLAG_SYSTEM else 0) or (if (lock) WallpaperManager.FLAG_LOCK else 0)
            val m = WallpaperManager.getInstance(c)
            if (!m.isWallpaperSupported || !m.isSetWallpaperAllowed) throw IOException("This phone doesn't allow changing the wallpaper.")
            tmp.inputStream().use { if (m.setStream(it, null, true, which) == 0) throw IOException("This phone couldn't use that picture as a wallpaper.") }
        } finally {
            tmp.delete()
        }
    }

    /** An intent that shares the original with another app. */
    suspend fun share(c: Context, api: Api, i: Item): Intent = withContext(Dispatchers.IO) {
        val dir = scratch(c, "shared")
        dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 3_600_000 }?.forEach { it.deleteRecursively() }
        val f = File(File(dir, i.id).apply { mkdirs() }, safeName(i.filename, "${i.id}.${i.ext}"))
        api.download(i, f)
        val uri = FileProvider.getUriForFile(c, c.packageName + ".files", f)
        val send = Intent(Intent.ACTION_SEND).setType(i.mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newUri(c.contentResolver, i.title, uri)
        Intent.createChooser(send, i.title).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(c, MainActivity::class.java)))
    }

    class Incoming(val file: File, val name: String, val mime: String?)

    /** Copies a picked or shared picture into our own cache, where its size is known. */
    suspend fun bring(c: Context, uri: Uri): Incoming = withContext(Dispatchers.IO) {
        if (uri.scheme != "content") throw IOException("That picture can't be opened.")
        val cr = c.contentResolver
        val mime = cr.getType(uri)
        var name = ""
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0).orEmpty() }
        if (!name.contains('.')) name = name.ifEmpty { "Picture" } + "." + (android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "png")
        val f = File.createTempFile("incoming", null, scratch(c, "incoming"))
        try {
            (cr.openInputStream(uri) ?: throw IOException("That picture can't be opened.")).use { input -> f.outputStream().use { input.copyTo(it) } }
        } catch (e: Exception) {
            f.delete()
            throw e
        }
        Incoming(f, safeName(name, "picture.png"), mime)
    }
}
