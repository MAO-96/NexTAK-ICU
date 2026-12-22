package io.github.mao96.pushstreamer

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.location.Location
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saves photos and recordings into the shared gallery under "NexTAK ICU". */
object MediaSaver {
    private const val FOLDER = "NexTAK ICU"
    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    fun savePhoto(context: Context, bmp: Bitmap, location: Location?): Boolean = runCatching {
        val name = "ICU_${stamp()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) { put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER"); put(MediaStore.Images.Media.IS_PENDING, 1) }
        }
        val cr = context.contentResolver
        val uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        // Write JPEG to a temp file first so EXIF (GPS) can be added, then copy into the gallery entry.
        val tmp = File(context.cacheDir, name)
        tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        location?.let { l -> ExifInterface(tmp.path).apply { setGpsInfo(l); saveAttributes() } }
        cr.openOutputStream(uri)?.use { out -> tmp.inputStream().use { it.copyTo(out) } }
        tmp.delete()
        if (Build.VERSION.SDK_INT >= 29) cr.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        true
    }.getOrDefault(false)

    /** Where to record before moving into the gallery. */
    fun newRecordingFile(context: Context): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "ICU_${stamp()}.mp4").also { it.parentFile?.mkdirs() }

    /** Bytes a recording may still use, counting cache the system can clear for it. */
    @SuppressLint("UsableSpace") // only the fallback when the allocatable query fails
    fun freeBytes(context: Context): Long {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
        val sm = context.getSystemService(StorageManager::class.java)
        return runCatching { sm.getAllocatableBytes(sm.getUuidForPath(dir)) }.getOrElse { dir.usableSpace }
    }

    /**
     * True while a recording of [fileBytes] can keep growing with [freeBytes] left: it must still
     * fit a second time (it is copied into the gallery when it stops) plus a safety margin.
     */
    fun roomToKeepRecording(fileBytes: Long, freeBytes: Long): Boolean = freeBytes > fileBytes + MIN_FREE_BYTES

    const val MIN_FREE_BYTES = 500L * 1024 * 1024

    /** The service-side hooks for local recording; holds only the application context. */
    fun store(app: Context) = object : io.github.mao96.streamcore.service.StreamService.RecordingStore {
        override fun newFile() = newRecordingFile(app)
        override fun freeBytes() = freeBytes(app)
        override fun roomToKeep(fileBytes: Long, freeBytes: Long) = roomToKeepRecording(fileBytes, freeBytes)
        override fun keep(file: File) = moveRecordingToGallery(app, file)
    }

    /**
     * Moves recordings left in the app folder (the app was killed before filing them) into the
     * gallery. [busy] marks files a recording still owns. Empty files are dropped.
     */
    fun recoverLeftovers(context: Context, busy: (File) -> Boolean): Int {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: return 0
        val left = dir.listFiles { f -> f.isFile && f.name.startsWith("ICU_") && f.name.endsWith(".mp4") }.orEmpty()
        return left.count { f ->
            when {
                busy(f) -> false
                f.length() == 0L -> { f.delete(); false }
                else -> moveRecordingToGallery(context, f)
            }
        }
    }

    fun moveRecordingToGallery(context: Context, file: File): Boolean = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) { put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER"); put(MediaStore.Video.Media.IS_PENDING, 1) }
        }
        val cr = context.contentResolver
        val uri = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        cr.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
        if (Build.VERSION.SDK_INT >= 29) cr.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        file.delete()
    }.getOrDefault(false)
}
