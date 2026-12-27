package app.igstickers.render

import android.graphics.Matrix
import app.igstickers.data.Framing
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Única definición de cómo cae la imagen en el cuadrado. La usan el lienzo y el exportador. */
object Geometry {
    fun matrix(framing: Framing, width: Int, height: Int, side: Float, into: Matrix = Matrix()): Matrix = into.apply {
        val k = framing.scale * side / min(width, height)
        reset()
        postTranslate(-width / 2f, -height / 2f)
        postScale(k, k)
        postRotate(framing.rotation)
        postTranslate(side * (0.5f + framing.x), side * (0.5f + framing.y))
    }

    private fun sinCos(rotation: Float): Pair<Float, Float> {
        val r = Math.toRadians(rotation.toDouble())
        return abs(sin(r)).toFloat() to abs(cos(r)).toFloat()
    }

    /** Escala mínima, centrada, que no deja huecos con ese giro. */
    fun coverScale(rotation: Float): Float = sinCos(rotation).let { (s, c) -> s + c }

    /** Escala máxima con la que se ve la imagen completa con ese giro. */
    fun containScale(width: Int, height: Int, rotation: Float): Float {
        val (s, c) = sinCos(rotation)
        return min(width, height) / max(width * c + height * s, width * s + height * c)
    }

    /** `true` si la imagen tapa todo el cuadrado y, por tanto, el fondo no se ve. */
    fun covers(framing: Framing, width: Int, height: Int): Boolean {
        val inverse = Matrix()
        if (!matrix(framing, width, height, 1f).invert(inverse)) return false
        val corners = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
        inverse.mapPoints(corners)
        val slack = min(width, height) * 0.0015f
        return (0 until 4).all {
            corners[it * 2] in -slack..width + slack && corners[it * 2 + 1] in -slack..height + slack
        }
    }

    /** Impide perder la imagen fuera del cuadrado: su centro puede salir, pero siempre queda una parte a la vista. */
    fun contained(framing: Framing, width: Int, height: Int): Framing {
        val (s, c) = sinCos(framing.rotation)
        val k = framing.scale / min(width, height)
        val halfW = (width * c + height * s) * k / 2
        val halfH = (width * s + height * c) * k / 2
        val limitX = halfW + 0.5f - VISIBLE
        val limitY = halfH + 0.5f - VISIBLE
        return framing.copy(x = framing.x.coerceIn(-limitX, limitX), y = framing.y.coerceIn(-limitY, limitY))
    }

    private const val VISIBLE = 0.2f
    const val MIN_SCALE = 0.15f
    const val MAX_SCALE = 8f
}
