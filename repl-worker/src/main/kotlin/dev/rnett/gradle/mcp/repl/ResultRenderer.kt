package dev.rnett.gradle.mcp.repl

import java.awt.Point
import java.awt.image.BufferedImage
import java.awt.image.ColorModel
import java.awt.image.DataBuffer
import java.awt.image.DataBufferInt
import java.awt.image.Raster
import java.awt.image.SinglePixelPackedSampleModel
import java.lang.reflect.InvocationTargetException
import java.util.*

class ResultRenderer(val classLoader: ClassLoader) {

    private fun info(message: String) {
        Logger.info(ResultRenderer::class, message)
    }

    private fun debug(message: String, e: Throwable) {
        Logger.debug(ResultRenderer::class, message, e)
    }

    /**
     * [value] as the agent sees it. A value recognised as an image comes back as a PNG or throws, never as its text;
     * a [mime] type of `image/` takes only a `ByteArray`.
     */
    fun renderResult(value: Any?, mime: String? = null): ReplResponse.Data {
        info("Rendering result with ${value?.javaClass?.name} type with mime $mime")
        if (mime != null) {
            info("Mime set to $mime")
            if (mime.startsWith("image/")) {
                check(value is ByteArray) {
                    "An image type takes the image's bytes, not ${value?.javaClass?.name ?: "null"}; call render(value) with no type to have an image value converted"
                }
                return ReplResponse.Data(Base64.getEncoder().encodeToString(value), mime)
            }
            val stringValue = when {
                value == null -> "null"
                value.isUnit() -> "Unit"
                value is ByteArray -> Base64.getEncoder().encodeToString(value)
                else -> value.toString()
            }
            return ReplResponse.Data(stringValue, mime)
        }

        if (value == null) return ReplResponse.Data("null", "text/plain")
        if (value.isUnit()) return ReplResponse.Data("Unit", "text/plain")

        if (value is ReplResponse.Data) return value

        val klass = value.javaClass

        // AWT BufferedImage
        if (klass.isOrHasSupertypeNamed("java.awt.image.BufferedImage")) {
            info("Responding with BufferedImage")
            try {
                return renderBufferedImage(value as BufferedImage)
            } catch (e: Exception) {
                throw imageFailure("BufferedImage", e)
            }
        }

        // Compose ImageBitmap
        if (klass.isOrHasSupertypeNamed("androidx.compose.ui.graphics.ImageBitmap")) {
            val viaToAwtImage = try {
                val bitmapClass = classLoader.loadClass("androidx.compose.ui.graphics.ImageBitmap")
                val convertersClass = classLoader.loadClass("androidx.compose.ui.graphics.DesktopConvertersKt")
                val toAwtImageMethod = convertersClass.getMethod("toAwtImage", bitmapClass)
                toAwtImageMethod.isAccessible = true
                val bufferedImage = toAwtImageMethod.invoke(null, value) as BufferedImage
                info("Responding with ImageBitmap converted to BufferedImage using toAwtImage")
                return renderBufferedImage(bufferedImage)
            } catch (e: Exception) {
                debug("Failed to convert ImageBitmap to BufferedImage, trying to use readPixels", e)
                e.unwrapped()
            }
            try {
                info("Responding with ImageBitmap converted to BufferedImage using readPixels")
                val getWidthMethod = klass.getMethod("getWidth")
                getWidthMethod.isAccessible = true
                val getHeightMethod = klass.getMethod("getHeight")
                getHeightMethod.isAccessible = true
                val width = getWidthMethod.invoke(value) as Int
                val height = getHeightMethod.invoke(value) as Int

                info("Methods: ${klass.methods.toList()}")

                val readPixelsMethod = klass.methods.single { it.name == "readPixels" }
                readPixelsMethod.isAccessible = true
                val buffer = IntArray(width * height)
                readPixelsMethod.invoke(value, buffer, 0, 0, width, height, 0, width)
                val bufferedImage = toAwtImage(buffer, width, height)
                return renderBufferedImage(bufferedImage)
            } catch (e: Exception) {
                val viaReadPixels = e.unwrapped()
                throw IllegalStateException(
                    "Couldn't turn the ImageBitmap into a PNG: toAwtImage failed with $viaToAwtImage, and readPixels with $viaReadPixels",
                    viaReadPixels
                ).apply { addSuppressed(viaToAwtImage) }
            }
        }

        // Android Bitmap
        if (klass.isOrHasSupertypeNamed("android.graphics.Bitmap")) {
            try {
                val compressFormatClass = classLoader.loadClass("android.graphics.Bitmap\$CompressFormat")
                val pngFormat = compressFormatClass.getField("PNG").get(null)
                val baos = java.io.ByteArrayOutputStream()
                val compressMethod = klass.getMethod("compress", compressFormatClass, Int::class.java, java.io.OutputStream::class.java)
                compressMethod.isAccessible = true
                check(compressMethod.invoke(value, pngFormat, 100, baos) == true) { "Bitmap.compress returned false" }
                val base64 = Base64.getEncoder().encodeToString(baos.toByteArray())
                info("Responding with Bitmap converted to base64")
                return ReplResponse.Data(base64, "image/png")
            } catch (e: Exception) {
                throw imageFailure("Bitmap", e)
            }
        }

        if (value is ByteArray) {
            // Check if it's a common image header
            val mime = when {
                value.size > 4 && value[0] == 0x89.toByte() && value[1] == 'P'.code.toByte() && value[2] == 'N'.code.toByte() && value[3] == 'G'.code.toByte() -> "image/png"
                value.size > 3 && value[0] == 0xFF.toByte() && value[1] == 0xD8.toByte() && value[2] == 0xFF.toByte() -> "image/jpeg"
                value.size > 3 && value[0] == 'G'.code.toByte() && value[1] == 'I'.code.toByte() && value[2] == 'F'.code.toByte() -> "image/gif"
                else -> null
            }
            if (mime != null) {
                info("Byte array looks like image with mime type $mime")
                return ReplResponse.Data(Base64.getEncoder().encodeToString(value), mime)
            }
            info("Byte array does not look like an image, responding with text/plain")
            return ReplResponse.Data(value.contentToString(), "text/plain")
        }

        if (value is String) {
            return ReplResponse.Data(value, "text/plain")
        }

        return ReplResponse.Data(value.toString(), "text/plain")
    }

    // A snippet's Unit is the project's stdlib's, not the worker's.
    private fun Any.isUnit() = javaClass.name == "kotlin.Unit"

    fun renderBufferedImage(value: BufferedImage): ReplResponse.Data {
        val baos = java.io.ByteArrayOutputStream()
        check(javax.imageio.ImageIO.write(value, "png", baos)) { "ImageIO has no PNG writer for this image's type" }
        val base64 = Base64.getEncoder().encodeToString(baos.toByteArray())
        return ReplResponse.Data(base64, "image/png")
    }

    private fun imageFailure(kind: String, e: Exception): IllegalStateException {
        val cause = e.unwrapped()
        return IllegalStateException("Couldn't turn the $kind into a PNG: $cause", cause)
    }

    // A reflective call's own exception is the one that says what failed.
    private fun Exception.unwrapped(): Throwable = (this as? InvocationTargetException)?.targetException ?: this

    // By name and through Java's class hierarchy: kotlin-reflect fails on classes a snippet declares, such as an anonymous object.
    private fun Class<*>.isOrHasSupertypeNamed(name: String): Boolean =
        this.name == name || superclass?.isOrHasSupertypeNamed(name) == true || interfaces.any { it.isOrHasSupertypeNamed(name) }

    /**
     * Used with pixels arrays from ImageBitmap.readPixels
     */
    fun toAwtImage(pixels: IntArray, width: Int, height: Int): BufferedImage {

        val a = 0xff shl 24
        val r = 0xff shl 16
        val g = 0xff shl 8
        val b = 0xff shl 0
        val bitMasks = intArrayOf(r, g, b, a)
        val sm = SinglePixelPackedSampleModel(DataBuffer.TYPE_INT, width, height, bitMasks)
        val db = DataBufferInt(pixels, pixels.size)
        val wr = Raster.createWritableRaster(sm, db, Point())
        return BufferedImage(ColorModel.getRGBdefault(), wr, false, null)
    }
}
