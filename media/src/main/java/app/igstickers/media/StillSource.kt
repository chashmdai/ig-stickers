package app.igstickers.media

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.sqrt

/** JPG, PNG, HEIC, AVIF, BMP y WebP estático, con la orientación de la cámara ya aplicada. */
class StillSource(file: File) : FrameSource {
    val bitmap: Bitmap = decode(file)
    override val info = SourceInfo(
        SourceKind.STILL, bitmap.width, bitmap.height, 0, 0f, bitmap.hasAlpha() && hasTransparency(bitmap),
    )

    override fun readFrames(timesUs: LongArray, shortSide: Int, sink: (Int, Bitmap) -> Boolean) {
        for (i in timesUs.indices) if (!sink(i, bitmap)) return
    }

    companion object {
        /** Suficiente para ampliar varias veces sobre 512 px sin reservar cientos de MB con fotos de 200 MP. */
        private const val MAX_PIXELS = 10_000_000.0

        fun decode(file: File): Bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                val pixels = info.size.width.toDouble() * info.size.height
                if (pixels > MAX_PIXELS) {
                    val k = sqrt(MAX_PIXELS / pixels)
                    decoder.setTargetSize(
                        max(1, (info.size.width * k).toInt()), max(1, (info.size.height * k).toInt()),
                    )
                }
            }.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
        } catch (e: IOException) {
            throw UnsupportedMediaException(UnsupportedMediaException.Reason.DAMAGED, e)
        }

        /** Muchos PNG declaran canal alfa sin usarlo; se comprueba antes de ofrecer un fondo. */
        fun hasTransparency(bitmap: Bitmap): Boolean {
            val row = IntArray(bitmap.width)
            for (y in 0 until bitmap.height) {
                bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
                for (c in row) if (c ushr 24 < 250) return true
            }
            return false
        }
    }
}
