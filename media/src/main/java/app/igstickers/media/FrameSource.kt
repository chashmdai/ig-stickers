package app.igstickers.media

import android.graphics.Bitmap
import java.io.Closeable

enum class SourceKind { STILL, ANIMATED_IMAGE, VIDEO, AUDIO }

/** El archivo no se puede abrir; [reason] permite explicar la causa sin mostrar detalles técnicos. */
class UnsupportedMediaException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason { UNKNOWN_FORMAT, NO_CODEC, DAMAGED, TOO_LARGE }
}

data class SourceInfo(
    val kind: SourceKind,
    val width: Int,
    val height: Int,
    val durationUs: Long,
    /** Fotogramas por segundo medidos en el origen, o 0 si no aplica. */
    val frameRate: Float,
    val hasAlpha: Boolean,
    /** Instantes propios de cada fotograma en GIF y WebP animado; `null` si se muestrea a ritmo fijo. */
    val frameTimesUs: LongArray? = null,
    /** Instantes reales de los fotogramas de un video, si se han podido leer todos. Muchos móviles graban a ritmo variable. */
    val videoTimesUs: LongArray? = null,
) {
    val isAnimated get() = kind != SourceKind.STILL
}

/** Lee fotogramas en orden. Una instancia se usa desde una sola corrutina a la vez. */
interface FrameSource : Closeable {
    val info: SourceInfo

    /**
     * Entrega el fotograma visible en cada instante de [timesUs], que debe estar en orden ascendente.
     * El bitmap se reutiliza entre llamadas: hay que copiarlo o dibujarlo antes de volver.
     * [shortSide] es el lado corto deseado; las animaciones de imagen no se amplían y pueden llegar más pequeñas.
     * [sink] devuelve `false` para terminar antes.
     */
    fun readFrames(timesUs: LongArray, shortSide: Int, sink: (index: Int, frame: Bitmap) -> Boolean)

    override fun close() {}
}

/** Lado corto con el que se lee un origen sin ampliarlo nunca. */
internal fun scaledSize(width: Int, height: Int, shortSide: Int): Pair<Int, Int> {
    val short = minOf(width, height)
    if (short <= shortSide) return width to height
    val k = shortSide.toDouble() / short
    return maxOf(1, Math.round(width * k).toInt()) to maxOf(1, Math.round(height * k).toInt())
}
