package app.igstickers.media

import android.graphics.Bitmap
import java.io.File
import java.security.MessageDigest

/** Lector secuencial de WebP animado sobre libwebp. */
class WebpReader(bytes: ByteArray) : AutoCloseable {
    private var handle = WebpNative.decoderNew(bytes)
    val width: Int
    val height: Int
    val frameCount: Int
    val loopCount: Int
    val hasAlpha: Boolean
    val durationsMs: IntArray

    init {
        if (handle == 0L) throw UnsupportedMediaException(UnsupportedMediaException.Reason.DAMAGED)
        val raw = WebpNative.decoderInfo(handle)
        width = raw[0]
        height = raw[1]
        frameCount = raw[2]
        loopCount = raw[3]
        hasAlpha = raw[4] != 0
        durationsMs = raw.copyOfRange(5, raw.size)
    }

    fun next(target: Bitmap?): Boolean = WebpNative.decoderNext(handle, target)
    fun rewind() = WebpNative.decoderReset(handle)

    override fun close() {
        WebpNative.decoderFree(handle)
        handle = 0
    }
}

data class WebpInspection(
    val width: Int,
    val height: Int,
    val frameCount: Int,
    val distinctFrames: Int,
    val durationMs: Int,
    val loopsForever: Boolean,
    val hasTransparency: Boolean,
    val sizeBytes: Int,
) {
    val isAnimated get() = distinctFrames > 1

    companion object {
        /** Decodifica todos los fotogramas y los compara por sus píxeles, no por lo que declara el archivo. */
        fun of(bytes: ByteArray): WebpInspection = WebpReader(bytes).use { reader ->
            val bitmap = Bitmap.createBitmap(reader.width, reader.height, Bitmap.Config.ARGB_8888)
            val pixels = java.nio.ByteBuffer.allocate(bitmap.byteCount)
            val seen = HashSet<String>()
            var transparent = false
            var decoded = 0
            while (reader.next(bitmap)) {
                pixels.clear()
                bitmap.copyPixelsToBuffer(pixels)
                val raw = pixels.array()
                if (!transparent && reader.hasAlpha) transparent = (3 until raw.size step 4).any { raw[it] != (-1).toByte() }
                seen += MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
                decoded++
            }
            bitmap.recycle()
            if (decoded != reader.frameCount) throw UnsupportedMediaException(UnsupportedMediaException.Reason.DAMAGED)
            WebpInspection(
                reader.width, reader.height, decoded, seen.size, reader.durationsMs.sum(),
                reader.loopCount == 0, transparent, bytes.size,
            )
        }
    }
}

/** Recorre en orden una animación que solo se puede decodificar hacia delante. */
abstract class SequentialSource(private val width: Int, private val height: Int) : FrameSource {
    private val canvas = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private var position = -1

    protected abstract fun decodeNext(target: Bitmap): Boolean
    protected abstract fun restart()

    override fun readFrames(timesUs: LongArray, shortSide: Int, sink: (Int, Bitmap) -> Boolean) {
        val starts = checkNotNull(info.frameTimesUs)
        val (w, h) = scaledSize(width, height, shortSide)
        for (i in timesUs.indices) {
            val found = starts.binarySearch(timesUs[i])
            val wanted = if (found >= 0) found else (-found - 2).coerceIn(0, starts.lastIndex)
            if (wanted < position) {
                restart()
                position = -1
            }
            while (position < wanted) {
                if (!decodeNext(canvas)) throw UnsupportedMediaException(UnsupportedMediaException.Reason.DAMAGED)
                position++
            }
            if (w == width && h == height) {
                if (!sink(i, canvas)) return
            } else {
                val small = Bitmap.createScaledBitmap(canvas, w, h, true)
                val more = sink(i, small)
                small.recycle()
                if (!more) return
            }
        }
    }
}

class AnimatedWebpSource private constructor(private val reader: WebpReader) :
    SequentialSource(reader.width, reader.height) {

    constructor(file: File) : this(WebpReader(file.readBytes()))

    override val info: SourceInfo = animatedInfo(
        reader.width, reader.height, IntArray(reader.frameCount) { normalizedDelay(reader.durationsMs[it]) }, reader.hasAlpha,
    )

    override fun decodeNext(target: Bitmap) = reader.next(target)
    override fun restart() = reader.rewind()
    override fun close() = reader.close()
}

/** Los navegadores e Instagram tratan los retardos de 0 o 10 ms como 100 ms. */
internal fun normalizedDelay(ms: Int) = if (ms <= 10) 100 else ms

internal fun animatedInfo(width: Int, height: Int, delaysMs: IntArray, alpha: Boolean): SourceInfo {
    val starts = LongArray(delaysMs.size)
    var t = 0L
    for (i in delaysMs.indices) {
        starts[i] = t
        t += delaysMs[i] * 1000L
    }
    return SourceInfo(SourceKind.ANIMATED_IMAGE, width, height, t, delaysMs.size * 1_000_000f / t, alpha, starts)
}
