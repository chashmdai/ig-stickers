package app.igstickers.render

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import app.igstickers.data.Fill
import app.igstickers.data.Look
import app.igstickers.data.WaveStyle
import app.igstickers.media.AudioEnvelope
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/** Lo que se ve en un instante: el fotograma del origen y, en los audios, el momento de la onda. */
class Layer(val picture: Bitmap?, val timeUs: Long)

/**
 * Dibuja el sticker. La vista previa y la exportación llaman a este mismo código con distinto tamaño,
 * de modo que lo que se ve es lo que se guarda.
 */
class StickerPainter(private val look: Look, private val wave: AudioEnvelope?, private val backdrop: Bitmap?) {
    private val matrix = Matrix()
    private val picturePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val layerPaint = Paint()
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadePaint = Paint()
    private val bar = RectF()
    private var shadeSide = 0f

    fun draw(canvas: Canvas, side: Float, a: Layer, b: Layer? = null, mix: Float = 0f) {
        canvas.save()
        canvas.clipRect(0f, 0f, side, side)
        drawFill(canvas, side)
        if (b == null || mix <= 0f) {
            drawContent(canvas, side, a)
        } else {
            // Suma ponderada dentro de una capa: correcta también cuando hay transparencia.
            canvas.saveLayer(0f, 0f, side, side, null)
            layerPaint.blendMode = BlendMode.SRC_OVER
            layerPaint.alpha = 255 - (mix * 255).toInt()
            canvas.saveLayer(0f, 0f, side, side, layerPaint)
            drawContent(canvas, side, a)
            canvas.restore()
            layerPaint.blendMode = BlendMode.PLUS
            layerPaint.alpha = (mix * 255).toInt()
            canvas.saveLayer(0f, 0f, side, side, layerPaint)
            drawContent(canvas, side, b)
            canvas.restore()
            canvas.restore()
        }
        canvas.restore()
    }

    /** La imagen sin recortar al cuadrado, para mostrar atenuado lo que queda fuera mientras se ajusta. */
    fun drawOverflow(canvas: Canvas, side: Float, picture: Bitmap, alpha: Int) {
        picturePaint.alpha = alpha
        canvas.drawBitmap(picture, Geometry.matrix(look.framing, picture.width, picture.height, side, matrix), picturePaint)
        picturePaint.alpha = 255
    }

    private fun drawFill(canvas: Canvas, side: Float) {
        when (look.fill) {
            Fill.NONE -> Unit
            Fill.COLOR -> canvas.drawColor(look.fillColor or OPAQUE)
            Fill.BLUR -> if (backdrop != null) canvas.drawBitmap(backdrop, null, RectF(0f, 0f, side, side), picturePaint)
        }
    }

    private fun drawContent(canvas: Canvas, side: Float, layer: Layer) {
        layer.picture?.let {
            canvas.drawBitmap(it, Geometry.matrix(look.framing, it.width, it.height, side, matrix), picturePaint)
        }
        if (wave != null) drawWave(canvas, side, layer.timeUs, wave, overPicture = layer.picture != null)
    }

    private fun drawWave(canvas: Canvas, side: Float, timeUs: Long, wave: AudioEnvelope, overPicture: Boolean) {
        val center = if (overPicture) side * 0.80f else side * 0.5f
        val reach = if (overPicture) side * 0.13f else side * 0.27f
        if (overPicture) {
            if (shadeSide != side) {
                shadePaint.shader = LinearGradient(0f, side * 0.52f, 0f, side, 0, 0xA6000000.toInt(), Shader.TileMode.CLAMP)
                shadeSide = side
            }
            canvas.drawRect(0f, side * 0.52f, side, side, shadePaint)
        }
        val margin = side * 0.09f
        val slot = (side - 2 * margin) / BARS
        val width = slot * 0.56f
        val length = max(1L, look.endUs - look.startUs)
        val head = (timeUs - look.startUs).toFloat() / length * BARS
        val now = wave.level(timeUs)
        barPaint.color = look.waveColor or OPAQUE
        for (i in 0 until BARS) {
            val level: Float
            when (look.waveStyle) {
                WaveStyle.PROGRESS -> {
                    val from = look.startUs + length * i / BARS
                    val distance = i + 0.5f - head
                    val beat = now * exp(-distance * distance / 6f) * 0.35f
                    level = wave.peak(from, from + length / BARS) * 0.9f + beat
                    barPaint.alpha = if (i + 0.5f <= head) 255 else 105
                }
                WaveStyle.PULSE -> {
                    // El sonido nace en el centro y se propaga hacia los lados.
                    val distance = abs(i + 0.5f - BARS / 2f) / (BARS / 2f)
                    level = wave.level(max(look.startUs, timeUs - (distance * 420_000).toLong())) * (1f - distance * distance * 0.72f)
                    barPaint.alpha = 255
                }
            }
            val half = max(width / 2f, reach * level.coerceIn(0f, 1.1f))
            val x = margin + slot * i + slot / 2f
            bar.set(x - width / 2f, center - half, x + width / 2f, center + half)
            canvas.drawRoundRect(bar, width / 2f, width / 2f, barPaint)
        }
    }

    companion object {
        private const val OPAQUE = 0xFF000000.toInt()
        private const val BARS = 32

        /** Fondo desenfocado a partir de un fotograma. Es fijo durante toda la animación para que no distraiga. */
        fun backdrop(picture: Bitmap): Bitmap {
            val size = 48
            val small = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(small)
            canvas.drawColor(OPAQUE)
            val reduced = reduce(picture, size)
            canvas.drawBitmap(
                reduced, Geometry.matrix(app.igstickers.data.Framing(scale = 1.15f), reduced.width, reduced.height, size.toFloat()),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
            val pixels = IntArray(size * size)
            small.getPixels(pixels, 0, size, 0, 0, size, size)
            repeat(3) {
                boxBlur(pixels, size, horizontal = true)
                boxBlur(pixels, size, horizontal = false)
            }
            // Ligeramente más oscuro: separa el fondo de la imagen sin añadir un borde.
            for (i in pixels.indices) {
                val c = pixels[i]
                pixels[i] = OPAQUE or (((c shr 16 and 0xff) * 82 / 100) shl 16) or (((c shr 8 and 0xff) * 82 / 100) shl 8) or
                    ((c and 0xff) * 82 / 100)
            }
            small.setPixels(pixels, 0, size, 0, 0, size, size)
            return Bitmap.createScaledBitmap(small, 256, 256, true)
        }

        private fun boxBlur(pixels: IntArray, size: Int, horizontal: Boolean, radius: Int = 4) {
            val line = IntArray(size)
            for (row in 0 until size) {
                for (i in 0 until size) line[i] = pixels[if (horizontal) row * size + i else i * size + row]
                for (i in 0 until size) {
                    var r = 0
                    var g = 0
                    var b = 0
                    for (d in -radius..radius) {
                        val c = line[(i + d).coerceIn(0, size - 1)]
                        r += c shr 16 and 0xff
                        g += c shr 8 and 0xff
                        b += c and 0xff
                    }
                    val n = 2 * radius + 1
                    pixels[if (horizontal) row * size + i else i * size + row] =
                        OPAQUE or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
                }
            }
        }

        /** Reduce a la mitad tantas veces como haga falta: un solo paso bilineal dejaría dientes de sierra. */
        fun reduce(picture: Bitmap, shortSide: Int): Bitmap {
            var current = picture
            while (minOf(current.width, current.height) >= shortSide * 2) {
                val next = Bitmap.createScaledBitmap(current, max(1, current.width / 2), max(1, current.height / 2), true)
                if (current !== picture) current.recycle()
                current = next
            }
            return current
        }
    }
}
