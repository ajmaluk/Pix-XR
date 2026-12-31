package dev.kurucan.vision

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File

/**
 * Lists Pix's own saved screenshots (Pictures/Pix), demo videos (Movies/Pix), and session logs
 * with ZERO storage permissions required (uses scoped MediaStore ownership + app-private files).
 */
object MediaLibrary {
    enum class Kind(val badge: String) {
        SCREENSHOT("PNG"),
        VIDEO("MP4"),
        LOG("CSV"),
    }

    data class Item(
        val kind: Kind,
        val name: String,
        val sizeBytes: Long,
        val modifiedMs: Long,
        val uri: Uri?,
        val file: File?,
    ) {
        fun sizeLabel(): String = when {
            sizeBytes >= 1_048_576L -> "%.1f MB".format(sizeBytes / 1_048_576.0)
            sizeBytes >= 1024L -> "${sizeBytes / 1024L} KB"
            else -> "$sizeBytes B"
        }
    }

    fun loadRecent(context: Context, limit: Int = 12): List<Item> {
        val out = ArrayList<Item>()
        queryMedia(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures/Pix", Kind.SCREENSHOT, out)
        queryMedia(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "Movies/Pix", Kind.VIDEO, out)
        runCatching {
            val dir = context.getExternalFilesDir("logs") ?: context.filesDir.resolve("logs")
            dir.listFiles()?.filter { it.isFile }?.forEach { f ->
                out.add(Item(Kind.LOG, f.name, f.length(), f.lastModified(), null, f))
            }
        }
        return out.sortedByDescending { it.modifiedMs }.take(limit)
    }

    private fun queryMedia(context: Context, collection: Uri, relPrefix: String, kind: Kind, out: MutableList<Item>) {
        runCatching {
            val proj = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.RELATIVE_PATH,
            )
            context.contentResolver.query(
                collection,
                proj,
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("$relPrefix%"),
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
            )?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val dateIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                var count = 0
                while (c.moveToNext() && count++ < 10) {
                    val id = c.getLong(idIdx)
                    val uri = Uri.withAppendedPath(collection, id.toString())
                    out.add(Item(kind, c.getString(nameIdx) ?: "file", c.getLong(sizeIdx), c.getLong(dateIdx) * 1000L, uri, null))
                }
            }
        }
    }
}
