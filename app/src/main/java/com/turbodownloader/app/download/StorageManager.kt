package com.turbodownloader.app.download

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.turbodownloader.app.data.DownloadEntity
import com.turbodownloader.app.data.FileCategory
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Places finished downloads into shared storage:
 *  - Android 10+: MediaStore (Movies/TurboDownloader, Music/TurboDownloader, Download/TurboDownloader)
 *  - Android 8–9: the same public folders on disk
 *  - or a user-chosen folder (Storage Access Framework tree)
 * and handles rename / delete / share for the library.
 */
class StorageManager(private val context: Context) {

    data class Published(val contentUri: String?, val filePath: String?, val displayName: String, val size: Long)

    val tempDir: File
        get() = (context.getExternalFilesDir("downloads_tmp") ?: File(context.filesDir, "downloads_tmp")).apply { mkdirs() }

    fun tempFileFor(id: Long, suffix: String): File = File(tempDir, "dl_${id}_$suffix")

    fun availableBytes(dir: File = tempDir): Long = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)

    fun ensureSpace(needed: Long) {
        if (needed <= 0) return
        val free = availableBytes()
        val margin = 20L * 1024 * 1024
        if (free < needed + margin) throw InsufficientStorage(needed + margin, free)
    }

    private fun subFolder(category: FileCategory): Pair<String, String> = when (category) {
        FileCategory.VIDEO -> Environment.DIRECTORY_MOVIES to "TurboDownloader"
        FileCategory.MUSIC -> Environment.DIRECTORY_MUSIC to "TurboDownloader"
        FileCategory.DOCUMENT -> Environment.DIRECTORY_DOWNLOADS to "TurboDownloader/Documents"
        FileCategory.OTHER -> Environment.DIRECTORY_DOWNLOADS to "TurboDownloader"
    }

    fun publish(temp: File, displayName: String, mime: String, category: FileCategory, customTree: String?): Published {
        val size = temp.length()
        val result = when {
            customTree != null -> publishToTree(temp, displayName, mime, Uri.parse(customTree))
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> publishToMediaStore(temp, displayName, mime, category)
            else -> publishLegacy(temp, displayName, category)
        }
        temp.delete()
        return result.copy(size = size)
    }

    private fun publishToTree(temp: File, name: String, mime: String, tree: Uri): Published {
        val dir = DocumentFile.fromTreeUri(context, tree)
            ?: throw IOException("The chosen download folder is no longer available. Pick it again in Settings.")
        if (!dir.canWrite()) throw IOException("No permission to write to the chosen folder. Pick it again in Settings.")
        val doc = dir.createFile(mime, name) ?: throw IOException("Could not create the file in the chosen folder.")
        context.contentResolver.openOutputStream(doc.uri)?.use { out ->
            FileInputStream(temp).use { it.copyTo(out, 256 * 1024) }
        } ?: throw IOException("Could not write to the chosen folder.")
        return Published(doc.uri.toString(), null, doc.name ?: name, 0)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun publishToMediaStore(temp: File, name: String, mime: String, category: FileCategory): Published {
        val (root, sub) = subFolder(category)
        val collection = when (category) {
            FileCategory.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            FileCategory.MUSIC -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$root/$sub")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: throw IOException("Could not create the file in shared storage.")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(temp).use { it.copyTo(out, 256 * 1024) }
            } ?: throw IOException("Could not open shared storage for writing.")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        val finalName = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: name
        return Published(uri.toString(), null, finalName, 0)
    }

    @Suppress("DEPRECATION")
    private fun publishLegacy(temp: File, name: String, category: FileCategory): Published {
        val (root, sub) = subFolder(category)
        val dir = File(Environment.getExternalStoragePublicDirectory(root), sub).apply { mkdirs() }
        var target = File(dir, name)
        var i = 1
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "")
        while (target.exists()) {
            target = File(dir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
            i++
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = false)
        }
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), null, null)
        return Published(null, target.absolutePath, target.name, 0)
    }

    /** A content:// Uri suitable for playing or sharing with other apps. */
    fun uriFor(e: DownloadEntity): Uri? = when {
        e.contentUri != null -> Uri.parse(e.contentUri)
        e.filePath != null -> {
            val f = File(e.filePath)
            if (f.exists()) FileProvider.getUriForFile(context, context.packageName + ".files", f) else null
        }
        else -> null
    }

    fun exists(e: DownloadEntity): Boolean = when {
        e.filePath != null -> File(e.filePath).exists()
        e.contentUri != null -> runCatching {
            context.contentResolver.openFileDescriptor(Uri.parse(e.contentUri), "r")?.use { true } ?: false
        }.getOrDefault(false)
        else -> false
    }

    /** Renames the stored file; returns the updated (contentUri, filePath, displayName). */
    fun rename(e: DownloadEntity, newBaseName: String): Published {
        val ext = e.fileName.substringAfterLast('.', "")
        val newName = if (ext.isEmpty()) newBaseName else "$newBaseName.$ext"
        when {
            e.filePath != null -> {
                val f = File(e.filePath)
                val target = File(f.parentFile, newName)
                if (target.exists()) throw IOException("A file with that name already exists.")
                if (!f.renameTo(target)) throw IOException("Could not rename the file.")
                MediaScannerConnection.scanFile(context, arrayOf(f.absolutePath, target.absolutePath), null, null)
                return Published(null, target.absolutePath, newName, e.finalSize)
            }
            e.contentUri != null -> {
                val uri = Uri.parse(e.contentUri)
                if (DocumentsContract.isDocumentUri(context, uri) && uri.authority != MediaStore.AUTHORITY) {
                    val renamed = DocumentsContract.renameDocument(context.contentResolver, uri, newName)
                        ?: throw IOException("Could not rename the file.")
                    return Published(renamed.toString(), null, newName, e.finalSize)
                }
                val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
                val n = context.contentResolver.update(uri, values, null, null)
                if (n <= 0) throw IOException("Could not rename the file.")
                return Published(e.contentUri, null, newName, e.finalSize)
            }
            else -> throw IOException("The file no longer exists.")
        }
    }

    /** Deletes the stored file. Returns true if it is gone. */
    fun delete(e: DownloadEntity): Boolean = runCatching {
        when {
            e.filePath != null -> File(e.filePath).let { !it.exists() || it.delete() }.also {
                MediaScannerConnection.scanFile(context, arrayOf(e.filePath), null, null)
            }
            e.contentUri != null -> {
                val uri = Uri.parse(e.contentUri)
                if (DocumentsContract.isDocumentUri(context, uri) && uri.authority != MediaStore.AUTHORITY) {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                } else {
                    context.contentResolver.delete(uri, null, null) > 0
                }
            }
            else -> true
        }
    }.getOrDefault(false)

    fun shareIntent(e: DownloadEntity): Intent? {
        val uri = uriFor(e) ?: return null
        val send = Intent(Intent.ACTION_SEND).apply {
            type = e.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, e.fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Share ${e.fileName}")
    }

    fun openIntent(e: DownloadEntity): Intent? {
        val uri = uriFor(e) ?: return null
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, e.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(view, "Open ${e.fileName}")
    }

    fun persistTreePermission(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
    }
}
