package com.xdm.app

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.xdm.app.engine.FileTypes
import java.io.File
import java.io.IOException

/**
 * Finished downloads are copied into the phone's public Downloads folder, in a folder called
 * "Comet Downloads". Files in progress stay in the app's own folder, where they can be resumed.
 */
object Storage {
    const val FOLDER = "Comet Downloads"
    const val WHERE = "Downloads/$FOLDER"

    /** [uri] opens the file in other apps (a content address). It can be null for older phones. */
    class Saved(val uri: String?, val where: String)

    /** Copies a finished file, or a whole folder from a torrent, into Download/Comet Downloads. */
    fun publish(ctx: Context, src: File, mime: String?): Saved {
        if (!src.exists()) throw IOException("The finished file is missing")
        if (src.isDirectory) {
            val parent = src.parentFile ?: throw IOException("Bad folder")
            var first: String? = null
            src.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.parentFile!!.relativeTo(parent).path.replace('\\', '/')
                val saved = copyOne(ctx, f, rel, null)
                if (first == null) first = saved.uri
            }
            return Saved(first, "$WHERE/${src.name}")
        }
        return copyOne(ctx, src, "", mime)
    }

    private fun copyOne(ctx: Context, f: File, relDir: String, mimeHint: String?): Saved {
        val ext = FileTypes.extOf(f.name)
        val mime = FileTypes.mimeFromExt(ext) ?: mimeHint?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        return if (Build.VERSION.SDK_INT >= 29) copyViaMediaStore(ctx, f, relDir, mime) else copyLegacy(ctx, f, relDir)
    }

    private fun copyViaMediaStore(ctx: Context, f: File, relDir: String, mime: String): Saved {
        val resolver = ctx.contentResolver
        val path = Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER + (if (relDir.isNotEmpty()) "/$relDir" else "")
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, path)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create the file in Downloads")
        try {
            // Kernel-level copy: much faster than moving the bytes through the app.
            resolver.openFileDescriptor(uri, "w")?.use { pfd ->
                java.io.FileOutputStream(pfd.fileDescriptor).channel.use { out ->
                    java.io.FileInputStream(f).channel.use { input ->
                        val size = input.size()
                        var pos = 0L
                        while (pos < size) {
                            val n = input.transferTo(pos, size - pos, out)
                            if (n <= 0) break
                            pos += n
                        }
                        if (pos < size) throw IOException("Could not finish writing to Downloads")
                        out.force(false)
                    }
                }
            } ?: throw IOException("Could not write to Downloads")
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            // Android can tack ".bin" onto a name whose type it doesn't recognise. Put the real name back.
            val shown = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            if (shown != null && shown != f.name) {
                try {
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, f.name) }, null, null)
                } catch (_: Exception) { /* keep the system's name if it refuses */ }
            }
        } catch (e: Exception) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) { }
            throw if (e is IOException) e else IOException(e.message ?: "Could not save the file")
        }
        return Saved(uri.toString(), "$WHERE/" + (if (relDir.isNotEmpty()) "$relDir/" else "") + f.name)
    }

    /** Android 8 and 9: write straight into the public folder. Needs the storage permission. */
    private fun copyLegacy(ctx: Context, f: File, relDir: String): Saved {
        if (ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            throw IOException("Allow storage access for Comet to save into Downloads")
        }
        @Suppress("DEPRECATION")
        val root = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER)
        val dir = if (relDir.isNotEmpty()) File(root, relDir) else root
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Could not create the Comet Downloads folder")
        val ext = FileTypes.extOf(f.name)
        val stem = f.name.removeSuffix(if (ext.isNotEmpty()) ".$ext" else "")
        var target = File(dir, f.name)
        var n = 1
        while (target.exists()) {
            target = File(dir, "$stem ($n)" + (if (ext.isNotEmpty()) ".$ext" else ""))
            n++
        }
        f.inputStream().use { input -> target.outputStream().use { input.copyTo(it, 1 shl 20) } }
        MediaScannerConnection.scanFile(ctx, arrayOf(target.path), null, null)
        val uri = try {
            FileProvider.getUriForFile(ctx, ctx.packageName + ".files", target).toString()
        } catch (_: Exception) {
            null
        }
        return Saved(uri, "$WHERE/" + (if (relDir.isNotEmpty()) "$relDir/" else "") + target.name)
    }
}
