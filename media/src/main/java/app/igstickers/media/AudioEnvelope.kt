package app.igstickers.media

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/** Volumen del audio a lo largo del tiempo, normalizado entre 0 y 1. Es todo lo que necesita la onda. */
class AudioEnvelope(val levels: FloatArray, val durationUs: Long) {
    fun level(timeUs: Long): Float {
        val position = timeUs / STEP_US.toFloat()
        val i = position.toInt()
        if (i < 0 || i >= levels.size) return 0f
        val after = levels[minOf(i + 1, levels.lastIndex)]
        return levels[i] + (after - levels[i]) * (position - i)
    }

    /** Nivel representativo de un intervalo, para dibujar barras. */
    fun peak(fromUs: Long, toUs: Long): Float {
        val from = (fromUs / STEP_US).toInt().coerceIn(0, max(0, levels.lastIndex))
        val to = (toUs / STEP_US).toInt().coerceIn(from, max(0, levels.lastIndex))
        var sum = 0f
        var top = 0f
        for (i in from..to) if (i < levels.size) {
            sum += levels[i]
            top = max(top, levels[i])
        }
        return 0.5f * top + 0.5f * sum / (to - from + 1)
    }

    companion object {
        const val STEP_US = 10_000L

        fun read(file: File, cancelled: () -> Boolean = { false }): AudioEnvelope =
            open(file).let { extractor ->
                try {
                    val track = (0 until extractor.trackCount).firstOrNull {
                        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                    } ?: throw UnsupportedMediaException(UnsupportedMediaException.Reason.UNKNOWN_FORMAT)
                    extractor.selectTrack(track)
                    decode(extractor, extractor.getTrackFormat(track), cancelled)
                } finally {
                    extractor.release()
                }
            }

        private fun open(file: File): MediaExtractor = try {
            MediaExtractor().apply { file.inputStream().use { setDataSource(it.fd) } }
        } catch (e: IOException) {
            throw UnsupportedMediaException(UnsupportedMediaException.Reason.UNKNOWN_FORMAT, e)
        }

        private fun decode(extractor: MediaExtractor, format: MediaFormat, cancelled: () -> Boolean): AudioEnvelope {
            val codec = try {
                MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
            } catch (e: IOException) {
                throw UnsupportedMediaException(UnsupportedMediaException.Reason.NO_CODEC, e)
            }
            val squares = GrowingFloats()
            val counts = GrowingFloats()
            var lastUs = 0L
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var output = format
                var inputDone = false
                var idle = 0
                while (true) {
                    if (cancelled()) throw InterruptedException()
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
                    val index = codec.dequeueOutputBuffer(info, 4_000)
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        output = codec.outputFormat
                    } else if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (inputDone && ++idle > 500) throw IllegalStateException("El decodificador dejó de responder")
                    } else if (index >= 0) {
                        idle = 0
                        if (info.size > 0) {
                            val buffer = checkNotNull(codec.getOutputBuffer(index))
                            buffer.position(info.offset).limit(info.offset + info.size)
                            lastUs = max(lastUs, accumulate(buffer, output, info.presentationTimeUs, squares, counts))
                        }
                        codec.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            } catch (e: IllegalStateException) {
                throw UnsupportedMediaException(UnsupportedMediaException.Reason.NO_CODEC, e)
            } catch (e: IllegalArgumentException) {
                throw UnsupportedMediaException(UnsupportedMediaException.Reason.NO_CODEC, e)
            } finally {
                codec.release()
            }
            if (lastUs <= 0) throw UnsupportedMediaException(UnsupportedMediaException.Reason.DAMAGED)
            return AudioEnvelope(normalize(squares, counts), lastUs)
        }

        private fun accumulate(
            buffer: ByteBuffer, format: MediaFormat, startUs: Long, squares: GrowingFloats, counts: GrowingFloats,
        ): Long {
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            buffer.order(ByteOrder.nativeOrder())
            val floats = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) ==
                AudioFormat.ENCODING_PCM_FLOAT
            val size = if (floats) 4 else 2
            val frames = buffer.remaining() / (size * channels)
            val base = buffer.position()
            for (i in 0 until frames) {
                var v = 0f
                for (c in 0 until channels) {
                    val at = base + (i * channels + c) * size
                    v = max(v, abs(if (floats) buffer.getFloat(at) else buffer.getShort(at) / 32768f))
                }
                val slot = ((max(0, startUs) + i * 1_000_000L / rate) / STEP_US).toInt()
                squares.add(slot, v * v)
                counts.add(slot, 1f)
            }
            return startUs + frames * 1_000_000L / rate
        }

        private fun normalize(squares: GrowingFloats, counts: GrowingFloats): FloatArray {
            val raw = FloatArray(squares.size) { if (counts[it] > 0) sqrt(squares[it] / counts[it]) else 0f }
            // Un chasquido aislado no debe aplastar el resto: se normaliza con el percentil 98.
            val reference = raw.copyOf().apply { sort() }.let { if (it.isEmpty()) 0f else it[(it.size * 98 / 100).coerceAtMost(it.lastIndex)] }
            if (reference < 1e-4f) return FloatArray(raw.size)
            return FloatArray(raw.size) { (raw[it] / reference).coerceIn(0f, 1f).pow(0.7f) }
        }
    }

    private class GrowingFloats {
        private var values = FloatArray(4096)
        var size = 0
            private set

        operator fun get(i: Int) = values[i]
        fun add(i: Int, v: Float) {
            if (i >= values.size) values = values.copyOf(max(values.size * 2, i + 1))
            values[i] += v
            size = max(size, i + 1)
        }
    }
}
