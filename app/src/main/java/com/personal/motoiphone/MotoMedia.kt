package com.personal.motoiphone

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import kotlin.math.max

/** One saved item. liveVideo is the short clip paired with a Live photo, if any. */
data class MediaItem(val uri: Uri, val isVideo: Boolean, val dateAdded: Long, val liveVideo: Uri? = null)

/** Finds and decodes the photos and videos this app saved (Pictures/MotoCam and Movies/MotoCam). */
object MotoMedia {

    private data class Row(val uri: Uri, val name: String, val date: Long)

    /** Newest first. LIVE clips are shown as part of their photo, not as separate items. */
    fun list(context: Context): List<MediaItem> {
        val photos = query(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        val videos = query(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        val liveClips = videos.filter { it.name.startsWith("LIVE_") }.associateBy { stem(it.name) }

        val items = mutableListOf<MediaItem>()
        for (p in photos) {
            items += MediaItem(p.uri, isVideo = false, dateAdded = p.date, liveVideo = liveClips[stem(p.name)]?.uri)
        }
        for (v in videos) {
            if (!v.name.startsWith("LIVE_")) items += MediaItem(v.uri, isVideo = true, dateAdded = v.date)
        }
        return items.sortedByDescending { it.dateAdded }
    }

    private fun stem(name: String): String = name.substringBeforeLast('.')

    private fun query(context: Context, collection: Uri): List<Row> {
        val result = mutableListOf<Row>()
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED
        )
        @Suppress("DEPRECATION")
        val selection = "${MediaStore.MediaColumns.DATA} LIKE ?"
        @Suppress("DEPRECATION")
        val args = arrayOf("%/MotoCam/%")
        context.contentResolver.query(
            collection, projection, selection, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            while (cursor.moveToNext()) {
                val uri = ContentUris.withAppendedId(collection, cursor.getLong(idCol))
                result.add(Row(uri, cursor.getString(nameCol) ?: "", cursor.getLong(dateCol)))
            }
        }
        return result
    }

    /** Decodes a photo at reduced size (at most maxSide px) and applies its EXIF rotation. */
    fun decodeSampled(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2

        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null

        val degrees = orientationDegrees(context, uri)
        if (degrees == 0) return decoded
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    }

    private fun orientationDegrees(context: Context, uri: Uri): Int {
        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        return when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    }
}
