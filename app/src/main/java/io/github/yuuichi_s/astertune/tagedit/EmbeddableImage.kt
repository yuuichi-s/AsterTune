/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.tagedit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** An image to embed in a song file, as JPEG or PNG data. */
class EmbeddableImage(val data: ByteArray, val mimeType: String) {
    private val reducedForFlac by lazy { convertToJpeg(data, maxBytes = MAX_FLAC_IMAGE_BYTES) }

    /**
     * Returns this image, or a JPEG version small enough for a FLAC file if it is too large.
     *
     * @return null if the image is too large and conversion fails
     */
    fun forFlac(): EmbeddableImage? = if (data.size <= MAX_FLAC_IMAGE_BYTES) this else reducedForFlac

    companion object {
        // A FLAC metadata block holds up to 0xFFFFFF bytes, including the picture's header.
        internal const val MAX_FLAC_IMAGE_BYTES = 0xFFFFFF - 1024
        private const val JPEG_QUALITY = 95
        private const val BYTES_PER_PIXEL = 4
        private const val MAX_SAMPLE_SIZE = 64

        /**
         * Keeps PNG data and upright JPEG data unchanged and converts other images to JPEG.
         * JPEG images with an EXIF orientation are rotated or flipped upright.
         * Transparent areas become white when an image is converted.
         *
         * Conversion uses the first frame of animated images and may reduce the
         * image dimensions to limit memory use.
         *
         * @return null if the image dimensions cannot be read or conversion fails
         */
        fun from(data: ByteArray): EmbeddableImage? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            if (data.isPng()) return EmbeddableImage(data, "image/png")
            if (!data.isJpeg()) return convertToJpeg(data)
            val orientation = orientationMatrix(data) ?: return EmbeddableImage(data, "image/jpeg")
            return convertToJpeg(data, orientation)
        }

        /** Returns null if the image cannot be decoded or reduced to [maxBytes]. */
        private fun convertToJpeg(
            data: ByteArray,
            orientation: Matrix? = null,
            maxBytes: Int = Int.MAX_VALUE,
        ): EmbeddableImage? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)

            val runtime = Runtime.getRuntime()
            val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
            var sampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, available)
            while (sampleSize <= MAX_SAMPLE_SIZE) {
                try {
                    val image = decodeAndCompress(data, sampleSize, orientation) ?: return null
                    if (image.data.size <= maxBytes) return image
                } catch (_: OutOfMemoryError) {
                    // Retry with fewer pixels.
                }
                sampleSize *= 2
            }
            return null
        }

        /** The transformation that turns the JPEG [data] upright, or null if it needs none. */
        private fun orientationMatrix(data: ByteArray): Matrix? {
            val orientation = try {
                ExifInterface(ByteArrayInputStream(data))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.setRotate(90f)
                    matrix.postScale(-1f, 1f)
                }

                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.setRotate(-90f)
                    matrix.postScale(-1f, 1f)
                }

                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
                else -> return null
            }
            return matrix
        }

        private fun sampleSizeFor(width: Int, height: Int, availableBytes: Long): Int {
            var sampleSize = 1
            while (
                sampleSize <= MAX_SAMPLE_SIZE &&
                (width / sampleSize).toLong() * (height / sampleSize) * BYTES_PER_PIXEL > availableBytes
            ) {
                sampleSize *= 2
            }
            return sampleSize
        }

        private fun decodeAndCompress(data: ByteArray, sampleSize: Int, orientation: Matrix?): EmbeddableImage? {
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inMutable = true
            }
            var bitmap = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
            try {
                if (orientation != null) {
                    val decoded = bitmap
                    bitmap = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, orientation, true)
                    if (bitmap !== decoded) decoded.recycle()
                }
                if (bitmap.hasAlpha()) Canvas(bitmap).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
                val out = ByteArrayOutputStream()
                val compressed = bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                return if (compressed) EmbeddableImage(out.toByteArray(), "image/jpeg") else null
            } finally {
                bitmap.recycle()
            }
        }

        private fun ByteArray.isJpeg() =
            size >= 3 && this[0] == 0xFF.toByte() && this[1] == 0xD8.toByte() && this[2] == 0xFF.toByte()

        private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        private fun ByteArray.isPng() = size >= PNG_SIGNATURE.size && PNG_SIGNATURE.indices.all { this[it] == PNG_SIGNATURE[it] }
    }
}
