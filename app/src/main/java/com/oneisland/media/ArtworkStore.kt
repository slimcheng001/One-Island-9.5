package com.oneisland.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.util.Log
import com.oneisland.core.diagnostics.DiagnosticsStore
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Persists real media artwork supplied by a MediaSession into app-private storage.
 *
 * Rules:
 *  - Only artwork that actually exists in the [MediaMetadata] is saved
 *    (METADATA_KEY_ART, then METADATA_KEY_ALBUM_ART, then METADATA_KEY_DISPLAY_ICON).
 *    Nothing is ever generated, downloaded or substituted from the source app icon.
 *  - The bitmap is downscaled so its longest side is at most [MAX_DIMENSION] px and
 *    encoded as a JPEG at quality [JPEG_QUALITY] under `<filesDir>/artwork/`.
 *  - The file name is a content hash of the downscaled pixels, so the same image
 *    maps to the same path and is never re-encoded on later callbacks. A weak
 *    reference to the last bitmap object short-circuits the common case where
 *    only playback state changed and the metadata bitmap is unchanged.
 *  - Out-of-memory and I/O failures are swallowed (reported to diagnostics and
 *    logcat with a generic reason, never any track metadata) and yield `null`, so
 *    a broken image can never prevent the music card from being shown.
 *  - The directory is pruned to the newest [MAX_FILES] JPEG files. Files that are
 *    currently displayed and no longer queried again eventually age out; this is
 *    best-effort only.
 */
class ArtworkStore(
    context: Context,
    private val diagnostics: DiagnosticsStore? = null
) {
    private val appContext = context.applicationContext
    private val directory = File(appContext.filesDir, DIRECTORY_NAME)
    private val lock = Any()

    /** Last source bitmap object and the path it produced, for the identity fast path. */
    private var lastSource: WeakReference<Bitmap>? = null
    private var lastPath: String? = null

    /** A bitmap object that already failed once is not retried on every callback. */
    private var failedSource: WeakReference<Bitmap>? = null

    /**
     * Saves the first available artwork bitmap from [metadata] and returns the
     * absolute JPEG path, or `null` when the metadata carries no artwork or the
     * image could not be saved. Safe to call on the main thread: the bitmap is
     * downscaled before hashing/encoding, so work is bounded by 256x256 pixels.
     */
    fun save(metadata: MediaMetadata?): String? {
        if (metadata == null) return null
        return synchronized(lock) {
            var attempted: Bitmap? = null
            try {
                val source = pickBitmapSafely(metadata) ?: return@synchronized null
                attempted = source
                if (failedSource?.get() === source) return@synchronized null
                val result = saveSourceLocked(source)
                if (result == null) {
                    failedSource = WeakReference(source)
                } else {
                    failedSource = null
                }
                result
            } catch (error: OutOfMemoryError) {
                attempted?.let { failedSource = WeakReference(it) }
                reportFailure("内存不足")
                null
            } catch (error: Exception) {
                attempted?.let { failedSource = WeakReference(it) }
                reportFailure(error.javaClass.simpleName)
                null
            }
        }
    }

    /** Drops remembered bitmap references, e.g. when the monitor stops. */
    fun clearCaches() {
        synchronized(lock) {
            lastSource = null
            lastPath = null
            failedSource = null
        }
    }

    // -- internals ------------------------------------------------------------

    private fun pickBitmapSafely(metadata: MediaMetadata): Bitmap? {
        for (key in ARTWORK_KEYS) {
            val bitmap = try {
                metadata.getBitmap(key)
            } catch (error: Exception) {
                null
            } ?: continue
            try {
                if (!bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) return bitmap
            } catch (error: Exception) {
                // Ignore this candidate and try the next artwork key.
            }
        }
        return null
    }

    private fun saveSourceLocked(source: Bitmap): String? {
        // Identity fast path: metadata was not replaced, only playback state changed.
        if (lastSource?.get() === source) {
            val cached = lastPath
            if (cached != null && File(cached).isFile) return cached
        }

        var softwareCopy: Bitmap? = null
        var scaled: Bitmap? = null
        try {
            var work: Bitmap = source
            if (work.config == Bitmap.Config.HARDWARE) {
                // Hardware bitmaps cannot be read with getPixels(); ask for a
                // software copy. If the platform refuses, report and give up.
                val copy = work.copy(Bitmap.Config.ARGB_8888, false)
                if (copy == null) {
                    reportFailure("封面位图无法读取")
                    return null
                }
                softwareCopy = copy
                work = copy
            }
            if (work.isRecycled || work.width <= 0 || work.height <= 0) return null
            scaled = scaleDown(work)
            val output = scaled ?: work

            val hash = hashPixels(output)
            if (hash == null) {
                reportFailure("封面位图无法读取")
                return null
            }
            if (!ensureDirectory()) return null
            val target = File(directory, "$ARTWORK_PREFIX$hash$EXTENSION")

            // Same pixels already on disk: reuse the file, never rewrite it.
            if (target.isFile && target.length() > 0L) {
                remember(source, target.absolutePath)
                return target.absolutePath
            }

            val temp = try {
                File.createTempFile(ARTWORK_PREFIX, TEMP_SUFFIX, directory)
            } catch (error: Exception) {
                reportFailure("无法创建封面临时文件")
                return null
            }
            val compressed = try {
                FileOutputStream(temp).use { stream ->
                    output.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, stream)
                }
            } catch (error: Exception) {
                temp.delete()
                reportFailure(error.javaClass.simpleName)
                return null
            } catch (error: OutOfMemoryError) {
                temp.delete()
                reportFailure("内存不足")
                return null
            }
            if (!compressed || temp.length() <= 0L) {
                temp.delete()
                reportFailure("JPEG 压缩失败")
                return null
            }
            if (!temp.renameTo(target)) {
                // A concurrent writer (or a leftover file) may already have
                // produced the same hash; accept it. Otherwise clean up.
                val existing = target.isFile && target.length() > 0L
                temp.delete()
                if (!existing) {
                    reportFailure("无法写入封面文件")
                    return null
                }
            }
            remember(source, target.absolutePath)
            pruneLocked(keep = target)
            return target.absolutePath
        } finally {
            if (scaled != null) {
                try {
                    scaled.recycle()
                } catch (error: Exception) {
                    // The scaled copy is ours; recycling is best-effort.
                }
            }
            if (softwareCopy != null) {
                try {
                    softwareCopy.recycle()
                } catch (error: Exception) {
                    // The copy is ours; recycling is best-effort.
                }
            }
        }
    }

    /** Returns a downscaled copy when the bitmap exceeds [MAX_DIMENSION], else null. */
    private fun scaleDown(source: Bitmap): Bitmap? {
        val width = source.width
        val height = source.height
        if (width <= MAX_DIMENSION && height <= MAX_DIMENSION) return null
        val longest = maxOf(width, height)
        val factor = MAX_DIMENSION.toFloat() / longest.toFloat()
        val targetWidth = maxOf(1, (width * factor + 0.5f).toInt())
        val targetHeight = maxOf(1, (height * factor + 0.5f).toInt())
        return Bitmap.createScaledBitmap(source, targetWidth, targetHeight, true)
    }

    /**
     * SHA-256 over the downscaled pixels, truncated to 128 bits and rendered as
     * 32 lowercase hex characters. Returns null if pixels cannot be read.
     */
    private fun hashPixels(bitmap: Bitmap): String? {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return null
        val count = width * height
        val pixels = IntArray(count)
        try {
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        } catch (error: Exception) {
            return null
        }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteBuffer.allocate(count * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (pixel in pixels) buffer.putInt(pixel)
        digest.update(buffer.array())
        val bytes = digest.digest()
        val builder = StringBuilder(HASH_HEX_LENGTH)
        for (index in 0 until HASH_HEX_LENGTH / 2) {
            val value = bytes[index].toInt() and 0xFF
            builder.append(HEX_DIGITS[value ushr 4]).append(HEX_DIGITS[value and 0x0F])
        }
        return builder.toString()
    }

    private fun ensureDirectory(): Boolean {
        if (directory.isDirectory) return true
        val created = try {
            directory.mkdirs()
        } catch (error: Exception) {
            false
        }
        if (!created && !directory.isDirectory) {
            reportFailure("无法创建封面目录")
            return false
        }
        return true
    }

    private fun remember(source: Bitmap, path: String) {
        lastSource = WeakReference(source)
        lastPath = path
    }

    /** Best-effort cleanup: keep the newest [MAX_FILES] JPEGs and the file just saved. */
    private fun pruneLocked(keep: File) {
        try {
            val files = directory.listFiles() ?: return
            val artwork = files.filter { it.isFile && it.name.endsWith(EXTENSION) }
            if (artwork.size <= MAX_FILES) return
            val keepPath = keep.absolutePath
            val newestFirst = artwork.sortedWith(
                compareByDescending<File> { it.lastModified() }.thenByDescending { it.name }
            )
            for ((index, file) in newestFirst.withIndex()) {
                if (index < MAX_FILES || file.absolutePath == keepPath) continue
                if (!file.delete()) {
                    Log.w(TAG, "Could not prune an old artwork file")
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "Artwork pruning failed", error)
        }
    }

    private fun reportFailure(reason: String) {
        // Generic reasons only: never artwork bytes or track metadata.
        Log.w(TAG, "Artwork not saved: $reason")
        try {
            diagnostics?.log("媒体封面保存失败：$reason", "W")
        } catch (error: Exception) {
            // Diagnostics must never break artwork handling.
        }
    }

    companion object {
        /** Longest side of the stored JPEG. */
        const val MAX_DIMENSION = 256
        /** JPEG quality used for stored artwork. */
        const val JPEG_QUALITY = 86
        /** Upper bound on retained artwork files under filesDir/artwork. */
        const val MAX_FILES = 80

        private const val DIRECTORY_NAME = "artwork"
        private const val ARTWORK_PREFIX = "art_"
        private const val EXTENSION = ".jpg"
        private const val TEMP_SUFFIX = ".tmp"
        private const val HASH_HEX_LENGTH = 32
        private const val HEX_DIGITS = "0123456789abcdef"
        private const val TAG = "OneIslandArtwork"

        private val ARTWORK_KEYS = arrayOf(
            MediaMetadata.METADATA_KEY_ART,
            MediaMetadata.METADATA_KEY_ALBUM_ART,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON
        )
    }
}
