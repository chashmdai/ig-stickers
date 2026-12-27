package app.igstickers.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.igstickers.media.FrameSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore

/**
 * Los fotogramas del tramo elegido, comprimidos en memoria. Un minuto de video ocupa unos pocos megabytes
 * y el bucle no tiene pausas porque no hay que volver a buscar en el archivo.
 */
class ClipFrames(private val scope: CoroutineScope, private val source: FrameSource) {
    private val stored = ConcurrentHashMap<Long, ByteArray>()
    private val decoder = Executors.newSingleThreadExecutor { Thread(it, "lector") }.asCoroutineDispatcher()
    private var loading: Job? = null

    /** Cambia cada vez que llega un fotograma: quien pinta puede esperar los que le falten. */
    var arrivals by mutableIntStateOf(0)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var failed by mutableIntStateOf(0)
        private set

    fun has(sampleUs: Long) = stored.containsKey(sampleUs)

    /** Pide los fotogramas de un plan. Los que ya están no se vuelven a leer. */
    fun request(samplesUs: LongArray, settleMs: Long = 0) {
        val previous = loading
        loading = scope.launch(Dispatchers.Default) {
            previous?.cancelAndJoin()
            delay(settleMs)
            val wanted = samplesUs.distinct().sorted()
            evict(wanted)
            val missing = wanted.filterNot(stored::containsKey)
            progress = 1f - missing.size / wanted.size.toFloat().coerceAtLeast(1f)
            if (missing.isEmpty()) return@launch
            try {
                for (run in runs(missing)) read(run, wanted.size)
                progress = 1f
            } catch (e: InterruptedException) {
                ensureActive()
            } catch (e: java.io.IOException) {
                failed++
            } catch (e: app.igstickers.media.UnsupportedMediaException) {
                failed++
            }
        }
    }

    /** Agrupa instantes próximos: saltar a otra parte del video cuesta más que leer unos fotogramas de más. */
    private fun runs(times: List<Long>): List<LongArray> {
        val result = ArrayList<LongArray>()
        var from = 0
        for (i in 1..times.size) {
            if (i == times.size || times[i] - times[i - 1] > 1_500_000) {
                result += times.subList(from, i).toLongArray()
                from = i
            }
        }
        return result
    }

    private suspend fun read(times: LongArray, total: Int) = withContext(decoder) {
        val job = coroutineContext[Job]
        val workers = Semaphore(COMPRESSORS)
        source.readFrames(times, PROXY_SIDE) { i, frame ->
            val copy = frame.copy(Bitmap.Config.ARGB_8888, false)
            workers.acquire()
            compressors.execute {
                try {
                    stored[times[i]] = compress(copy)
                } finally {
                    copy.recycle()
                    workers.release()
                }
                scope.launch {
                    arrivals++
                    progress = (progress + 1f / total).coerceAtMost(1f)
                }
            }
            job?.isActive != false
        }
        workers.acquire(COMPRESSORS)
    }

    private fun compress(frame: Bitmap): ByteArray {
        val out = ByteArrayOutputStream(64 * 1024)
        val format = if (source.info.hasAlpha) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.JPEG
        frame.compress(format, 92, out)
        return out.toByteArray()
    }

    /** Conserva lo leído fuera del tramo mientras quepa: es probable que se vuelva a él. */
    private fun evict(wanted: List<Long>) {
        val needed = wanted.toHashSet()
        var size = stored.values.sumOf { it.size.toLong() }
        if (size <= BUDGET_BYTES || wanted.isEmpty()) return
        val middle = wanted[wanted.size / 2]
        for (key in stored.keys.filterNot(needed::contains).sortedByDescending { kotlin.math.abs(it - middle) }) {
            size -= stored.remove(key)?.size ?: 0
            if (size <= BUDGET_BYTES / 2) return
        }
    }

    /** Lista para pintar con aceleración: la subida a la GPU ocurre aquí y no durante el dibujo. */
    fun decode(sampleUs: Long): Bitmap? = stored[sampleUs]?.let {
        BitmapFactory.decodeByteArray(it, 0, it.size, HARDWARE)
    }

    /** El fotograma guardado más cercano a un instante, para responder al dedo sin esperar al decodificador. */
    fun nearest(timeUs: Long): Long? = stored.keys.minByOrNull { kotlin.math.abs(it - timeUs) }

    fun close() {
        scope.launch(Dispatchers.Default) {
            loading?.cancelAndJoin()
            withContext(decoder) { source.close() }
            decoder.close()
            stored.clear()
        }
    }

    companion object {
        const val PROXY_SIDE = 640
        private const val COMPRESSORS = 3
        private const val BUDGET_BYTES = 96L * 1024 * 1024
        private val compressors = Executors.newFixedThreadPool(COMPRESSORS) { Thread(it, "compresor") }
        private val HARDWARE = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE }
    }
}
