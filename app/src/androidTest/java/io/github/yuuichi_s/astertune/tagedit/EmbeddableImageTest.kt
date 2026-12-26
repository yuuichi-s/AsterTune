package io.github.yuuichi_s.astertune.tagedit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyant.taglib.Picture
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class EmbeddableImageTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun jpegWithOrientationIsStoredUpright() {
        // Each orientation is described by where the top-left corner of the stored pixels is shown.
        val corners = mapOf(
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL to (true to false),
            ExifInterface.ORIENTATION_ROTATE_180 to (true to true),
            ExifInterface.ORIENTATION_FLIP_VERTICAL to (false to true),
            ExifInterface.ORIENTATION_TRANSPOSE to (false to false),
            ExifInterface.ORIENTATION_ROTATE_90 to (true to false),
            ExifInterface.ORIENTATION_TRANSVERSE to (true to true),
            ExifInterface.ORIENTATION_ROTATE_270 to (false to true),
        )
        for ((orientation, corner) in corners) {
            val image = requireNotNull(EmbeddableImage.from(jpeg(orientation)))
            val shown = BitmapFactory.decodeByteArray(image.data, 0, image.data.size)
            val isTurned = orientation >= ExifInterface.ORIENTATION_TRANSPOSE
            assertEquals("$orientation", if (isTurned) 40 to 80 else 80 to 40, shown.width to shown.height)

            val (right, bottom) = corner
            val pixel = shown.getPixel(if (right) shown.width - 5 else 5, if (bottom) shown.height - 5 else 5)
            assertTrue("$orientation", Color.red(pixel) > 200 && Color.blue(pixel) < 60)
        }
    }

    @Test
    fun uprightJpegIsKeptUnchanged() {
        val data = jpeg(ExifInterface.ORIENTATION_NORMAL)
        assertArrayEquals(data, requireNotNull(EmbeddableImage.from(data)).data)
    }

    @Test
    fun transparentAreasBecomeWhiteInJpeg() {
        val bitmap = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        for (x in 0 until 40) for (y in 0 until 40) bitmap.setPixel(x, y, Color.RED)
        @Suppress("DEPRECATION")
        val webp = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.WEBP, 100, it) }.toByteArray()

        val image = requireNotNull(EmbeddableImage.from(webp))

        assertEquals("image/jpeg", image.mimeType)
        val shown = BitmapFactory.decodeByteArray(image.data, 0, image.data.size)
        assertEquals(Color.WHITE, shown.getPixel(70, 20))
        assertTrue(Color.red(shown.getPixel(10, 20)) > 200 && Color.blue(shown.getPixel(10, 20)) < 60)
    }

    @Test
    fun imageTooLargeForFlacIsReducedOnlyThere() {
        val image = EmbeddableImage(png() + ByteArray(EmbeddableImage.MAX_FLAC_IMAGE_BYTES), "image/png")
        for (format in listOf("flac", "mp3")) {
            val file = File(instrumentation.targetContext.cacheDir, "image-${java.util.UUID.randomUUID()}.$format")
            try {
                instrumentation.context.assets.open("tagedit/a.$format").use { input ->
                    file.outputStream().use { input.copyTo(it) }
                }
                val back = Picture(png(), "", "Back Cover", "image/png")
                write(file, listOf(back))

                write(file, requireNotNull(ArtworkEdit.Replace(image).picturesFor(file)).invoke())

                val pictures = requireNotNull(LocalTagFile.readPictures(file))
                assertEquals(format, 2, pictures.size)
                val cover = pictures.single { it.pictureType == "Front Cover" }
                if (format == "flac") {
                    assertEquals("image/jpeg", cover.mimeType)
                    val shown = BitmapFactory.decodeByteArray(cover.data, 0, cover.data.size)
                    assertEquals(80 to 40, shown.width to shown.height)
                } else {
                    assertArrayEquals(image.data, cover.data)
                }
            } finally {
                file.delete()
            }
        }
    }

    private fun write(file: File, pictures: List<Picture>) {
        val saved = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_WRITE).use {
            LocalTagFile.write(it, requireNotNull(LocalTagFile.readProperties(file)), pictures)
        }
        check(saved)
    }

    /** A blue image with red in the top left quarter. */
    private fun bitmap() = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.BLUE)
        for (x in 0 until 40) for (y in 0 until 20) setPixel(x, y, Color.RED)
    }

    private fun png() = ByteArrayOutputStream().also { bitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    private fun jpeg(orientation: Int): ByteArray {
        val jpeg = ByteArrayOutputStream().also { bitmap().compress(Bitmap.CompressFormat.JPEG, 100, it) }.toByteArray()
        // An APP1 segment whose only EXIF tag is the orientation (0x0112).
        val exif = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, 34) + "Exif\u0000\u0000MM".toByteArray() +
                byteArrayOf(0, 42, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation.toByte(), 0, 0, 0, 0, 0, 0)
        // Android 8 reads EXIF only from data of at least 5000 bytes.
        return jpeg.copyOfRange(0, 2) + exif + jpeg.copyOfRange(2, jpeg.size) + ByteArray(5000)
    }
}
