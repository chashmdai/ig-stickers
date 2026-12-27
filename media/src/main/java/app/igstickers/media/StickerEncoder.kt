package app.igstickers.media

import android.graphics.Bitmap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.BlockingQueue
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

data class EncodeSettings(
    val side: Int = 512,
    val quality: Int = 78,
    /** Dibujos planos: prueba también compresión sin pérdida en cada fotograma. */
    val flatArt: Boolean = false,
)

/**
 * Codifica un sticker animado con bucle infinito, conservando tiempos y transparencia.
 *
 * Los fotogramas se añaden en orden. Si la imagen es opaca, se reparten en tramos que se comprimen en
 * paralelo; con transparencia cada fotograma depende del anterior y se comprimen en un solo hilo.
 */
class StickerEncoder(
    private val settings: EncodeSettings,
    private val opaque: Boolean,
    private val durationsMs: IntArray,
    private val cancelled: () -> Boolean = { false },
    private val progress: (Float) -> Unit = {},
) : AutoCloseable {
    private val threads = if (opaque) min(6, Runtime.getRuntime().availableProcessors()) else 1
    private val chunkFrames = if (opaque) CHUNK_FRAMES else durationsMs.size
    private val pool: BlockingQueue<Bitmap>
    private val executor = Executors.newFixedThreadPool(threads)
    private val stop = AtomicBoolean()
    private val done = AtomicInteger()
    private val chunks = ArrayList<Future<ByteArray>>()
    private val lengths = ArrayList<Int>()
    private var queue: BlockingQueue<Bitmap>? = null
    private var added = 0

    init {
        require(durationsMs.size >= FramePlan.MIN_FRAMES)
        val size = if (opaque) min(durationsMs.size, threads * CHUNK_FRAMES / 2 + threads) else min(durationsMs.size, 4)
        pool = ArrayBlockingQueue(size)
        repeat(size) { pool += Bitmap.createBitmap(settings.side, settings.side, Bitmap.Config.ARGB_8888) }
    }

    /** [render] dibuja el siguiente fotograma sobre un bitmap transparente. */
    fun add(render: (Bitmap) -> Unit) {
        check(added < durationsMs.size)
        if (added % chunkFrames == 0) startChunk()
        val target = waitFor { pool.poll(100, TimeUnit.MILLISECONDS) }
        target.eraseColor(0)
        render(target)
        checkNotNull(queue).put(target)
        added++
    }

    fun finish(): ByteArray {
        check(added == durationsMs.size) { "faltan fotogramas: $added de ${durationsMs.size}" }
        val parts = chunks.map { chunk ->
            waitFor {
                try {
                    chunk.get(100, TimeUnit.MILLISECONDS)
                } catch (_: TimeoutException) {
                    null
                }
            }
        }
        return if (parts.size == 1) parts[0]
        else WebpNative.joinChunks(parts.toTypedArray(), lengths.toIntArray(), settings.side, settings.side)
    }

    override fun close() {
        stop.set(true)
        executor.shutdown()
        executor.awaitTermination(5, TimeUnit.SECONDS)
    }

    private fun <T : Any> waitFor(attempt: () -> T?): T {
        while (true) {
            if (cancelled()) throw CancellationException()
            // Un tramo fallido se descubre aquí en vez de esperar para siempre un bitmap que no volverá.
            if (stop.get()) for (chunk in chunks) if (chunk.isDone) try {
                chunk.get()
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            }
            attempt()?.let { return it }
        }
    }

    private fun startChunk() {
        val durations = durationsMs.copyOfRange(added, min(added + chunkFrames, durationsMs.size))
        val frames = ArrayBlockingQueue<Bitmap>(durations.size)
        queue = frames
        lengths += durations.sum()
        chunks += executor.submit(Callable {
            try {
                encode(durations, frames)
            } catch (e: Throwable) {
                stop.set(true)
                throw e
            }
        })
    }

    private fun encode(durations: IntArray, frames: BlockingQueue<Bitmap>): ByteArray {
        val encoder = WebpNative.encoderNew(
            settings.side, settings.side, settings.quality.toFloat(), METHOD, false, settings.flatArt, opaque,
        )
        try {
            var time = 0
            for (duration in durations) {
                var frame: Bitmap? = null
                while (frame == null) {
                    if (stop.get()) throw CancellationException()
                    frame = frames.poll(100, TimeUnit.MILLISECONDS)
                }
                WebpNative.encoderAdd(encoder, frame, time)
                time += duration
                pool.put(frame)
                progress(done.incrementAndGet() / durationsMs.size.toFloat())
            }
            return WebpNative.encoderFinish(encoder, time)
        } finally {
            WebpNative.encoderFree(encoder)
        }
    }

    companion object {
        private const val CHUNK_FRAMES = 16
        private const val METHOD = 4

        fun encodeStill(bitmap: Bitmap, quality: Int, opaque: Boolean): ByteArray =
            WebpNative.encodeStill(bitmap, quality.toFloat(), false, opaque)
    }
}
