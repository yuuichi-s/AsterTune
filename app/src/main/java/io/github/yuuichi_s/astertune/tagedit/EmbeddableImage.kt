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
import java.io.ByteArrayOutputStream

/** An image to embed in a song file, as JPEG or PNG data. */
class EmbeddableImage(val data: ByteArray, val mimeType: String) {
    companion object {
        private const val JPEG_QUALITY = 95
        private const val BYTES_PER_PIXEL = 4
        private const val MAX_SAMPLE_SIZE = 64

        /**
         * Keeps JPEG and PNG data unchanged and converts other images to JPEG.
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

            if (data.isJpeg()) return EmbeddableImage(data, "image/jpeg")
            if (data.isPng()) return EmbeddableImage(data, "image/png")

            val runtime = Runtime.getRuntime()
            val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
            var sampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, available)
            while (sampleSize <= MAX_SAMPLE_SIZE) {
                try {
                    return convertToJpeg(data, sampleSize)
                } catch (_: OutOfMemoryError) {
                    sampleSize *= 2
                }
            }
            return null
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

        private fun convertToJpeg(data: ByteArray, sampleSize: Int): EmbeddableImage? {
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
            try {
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
