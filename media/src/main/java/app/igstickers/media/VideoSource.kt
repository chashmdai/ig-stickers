package app.igstickers.media

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** Cualquier video que Android sepa separar y para el que el teléfono tenga códec. */
class VideoSource(private val file: File) : FrameSource {

    private val visibleWidth: Int
    private val visibleHeight: Int
    private val rotation: Int
    override val info: SourceInfo

    init {
        val extractor = openOrThrow()
        try {
            val format = selectVideo(extractor)
            // El tamaño visible puede ser menor que el codificado; la matriz de la textura ya descuenta el recorte.
            val w = cropped(format, "crop-left", "crop-right") ?: format.getInteger(MediaFormat.KEY_WIDTH)
            val h = cropped(format, "crop-top", "crop-bottom") ?: format.getInteger(MediaFormat.KEY_HEIGHT)
            val sarW = format.getInteger(MediaFormat.KEY_PIXEL_ASPECT_RATIO_WIDTH, 1).coerceAtLeast(1)
            val sarH = format.getInteger(MediaFormat.KEY_PIXEL_ASPECT_RATIO_HEIGHT, 1).coerceAtLeast(1)
            visibleWidth = w
            visibleHeight = h
            val shownWidth = (w.toDouble() * sarW / sarH).roundToInt().coerceAtLeast(1)
            rotation = ((format.getInteger(MediaFormat.KEY_ROTATION, 0) % 360) + 360) % 360
            val upright = rotation % 180 == 0
            val scan = scans.getOrPut("${file.path}:${file.length()}") { scan(extractor) }
            info = SourceInfo(
                SourceKind.VIDEO,
                if (upright) shownWidth else h,
                if (upright) h else shownWidth,
                duration(format, extractor),
                scan.frameRate,
                hasAlpha = false,
                videoTimesUs = scan.times,
            )
        } finally {
            extractor.release()
        }
    }

    private fun openOrThrow(): MediaExtractor = try {
        MediaExtractor().apply { file.inputStream().use { setDataSource(it.fd) } }
    } catch (e: IOException) {
        throw UnsupportedMediaException(UnsupportedMediaException.Reason.UNKNOWN_FORMAT, e)
    } catch (e: IllegalArgumentException) {
        throw UnsupportedMediaException(UnsupportedMediaException.Reason.UNKNOWN_FORMAT, e)
    }

    private fun selectVideo(extractor: MediaExtractor): MediaFormat {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            if (format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                extractor.selectTrack(i)
                return format
            }
        }
        throw UnsupportedMediaException(UnsupportedMediaException.Reason.UNKNOWN_FORMAT)
    }

    private fun cropped(format: MediaFormat, from: String, to: String): Int? =
        if (format.containsKey(from) && format.containsKey(to)) format.getInteger(to) - format.getInteger(from) + 1 else null

    private fun duration(format: MediaFormat, extractor: MediaExtractor): Long {
        val declared = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0
        if (declared > 0) return declared
        var last = 0L
        extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        while (extractor.sampleTime >= 0) {
            last = maxOf(last, extractor.sampleTime)
            if (!extractor.advance()) break
        }
        return last
    }

    private class Scan(val frameRate: Float, val times: LongArray?)

    /** Lee los instantes de los fotogramas. En archivos enormes se queda con el ritmo medio de lo que dé tiempo a ver. */
    private fun scan(extractor: MediaExtractor): Scan {
        extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val started = System.nanoTime()
        val times = ArrayList<Long>()
        var complete = true
        while (extractor.sampleTime >= 0) {
            times += extractor.sampleTime
            if (!extractor.advance()) break
            if (times.size % 32 == 0 && System.nanoTime() - started > SCAN_NS) {
                complete = false
                break
            }
        }
        if (times.size < 2) return Scan(30f, null)
        times.sort()
        val span = times.last() - times.first()
        val rate = if (span <= 0) 30f else ((times.size - 1) * 1_000_000f / span).coerceIn(1f, 240f)
        return Scan(rate, if (complete) times.toLongArray() else null)
    }

    override fun readFrames(timesUs: LongArray, shortSide: Int, sink: (Int, Bitmap) -> Boolean) {
        if (timesUs.isEmpty()) return
        val k = shortSide.toDouble() / minOf(info.width, info.height)
        val w = (info.width * k).roundToInt().coerceAtLeast(1)
        val h = (info.height * k).roundToInt().coerceAtLeast(1)
        val extractor = openOrThrow()
        try {
            val format = selectVideo(extractor)
            GlFrames(visibleWidth, visibleHeight, w, h, rotation).use { gl ->
                val codec = startCodec(format, gl)
                try {
                    decode(extractor, codec, gl, timesUs, sink)
                } catch (e: IllegalStateException) {
                    throw UnsupportedMediaException(UnsupportedMediaException.Reason.NO_CODEC, e)
                } finally {
                    codec.release()
                }
            }
        } finally {
            extractor.release()
        }
    }

    private fun startCodec(format: MediaFormat, gl: GlFrames): MediaCodec {
        val mime = checkNotNull(format.getString(MediaFormat.KEY_MIME))
        // El giro lo aplica el sombreador; si también lo hiciera el códec se aplicaría dos veces.
        format.setInteger(MediaFormat.KEY_ROTATION, 0)
        format.setInteger(MediaFormat.KEY_ALLOW_FRAME_DROP, 0)
        // No se pide al códec que convierta HDR a SDR: el del S24 oscurece la imagen. Lo hace el sombreador.
        var codec: MediaCodec? = null
        try {
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, gl.surface, null, 0)
            codec.start()
            return codec
        } catch (e: Exception) {
            codec?.release()
            if (e is IOException || e is IllegalArgumentException || e is IllegalStateException) {
                throw UnsupportedMediaException(UnsupportedMediaException.Reason.NO_CODEC, e)
            }
            throw e
        }
    }

    private fun transferOf(format: MediaFormat) = when (format.getInteger(MediaFormat.KEY_COLOR_TRANSFER, 0)) {
        MediaFormat.COLOR_TRANSFER_HLG -> GlFrames.Transfer.HLG
        MediaFormat.COLOR_TRANSFER_ST2084 -> GlFrames.Transfer.PQ
        else -> GlFrames.Transfer.SDR
    }

    private fun decode(
        extractor: MediaExtractor, codec: MediaCodec, gl: GlFrames, times: LongArray, sink: (Int, Bitmap) -> Boolean,
    ) {
        extractor.seekTo(times[0], MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val buffer = MediaCodec.BufferInfo()
        var transfer = GlFrames.Transfer.SDR
        var inputDone = false
        var held = -1
        var next = 0
        var idle = 0

        // El fotograma retenido se ve hasta que empieza el siguiente; solo se dibuja si alguna muestra cae ahí.
        fun flushHeld(until: Long): Boolean {
            if (held < 0) return true
            val visible = next < times.size && times[next] + TOLERANCE_US < until
            codec.releaseOutputBuffer(held, visible)
            held = -1
            if (!visible) return true
            val bitmap = gl.awaitFrame(transfer)
            while (next < times.size && times[next] + TOLERANCE_US < until) if (!sink(next++, bitmap)) return false
            return true
        }

        while (next < times.size) {
            if (Thread.interrupted()) throw InterruptedException()
            if (!inputDone) {
                val slot = codec.dequeueInputBuffer(0)
                if (slot >= 0) {
                    val size = extractor.readSampleData(checkNotNull(codec.getInputBuffer(slot)), 0)
                    if (size < 0) {
                        codec.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            when (val index = codec.dequeueOutputBuffer(buffer, 4_000)) {
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> transfer = transferOf(codec.outputFormat)
                MediaCodec.INFO_TRY_AGAIN_LATER ->
                    if (inputDone && ++idle > 750) throw IllegalStateException("El decodificador dejó de responder")
                else -> if (index >= 0) {
                    idle = 0
                    val ended = buffer.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (buffer.size > 0) {
                        if (!flushHeld(buffer.presentationTimeUs)) return
                        held = index
                    } else {
                        codec.releaseOutputBuffer(index, false)
                    }
                    if (ended) {
                        if (held < 0 && next == 0) throw UnsupportedMediaException(UnsupportedMediaException.Reason.DAMAGED)
                        flushHeld(Long.MAX_VALUE)
                        // Si el video termina antes de lo declarado, se mantiene su último fotograma.
                        return
                    }
                }
            }
        }
    }

    internal companion object {
        const val TOLERANCE_US = 500L
        private const val SCAN_NS = 350_000_000L
        private val scans = java.util.concurrent.ConcurrentHashMap<String, Scan>()
    }
}
