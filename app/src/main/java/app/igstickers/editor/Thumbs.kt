package app.igstickers.editor

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.igstickers.data.Importer
import app.igstickers.media.FrameSource
import app.igstickers.media.SourceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Miniaturas de la línea de tiempo, leídas a medida que hacen falta. */
class Thumbs(private val scope: CoroutineScope, private val file: File, private val kind: SourceKind, private val durationUs: Long) {
    private val stored = ConcurrentHashMap<Long, Bitmap>()
    private var job: Job? = null
    private var wanted: List<Long> = emptyList()
    var arrivals by mutableIntStateOf(0)
        private set

    fun get(timeUs: Long): Bitmap? = stored[timeUs]

    /** La más próxima mientras llega la exacta: la tira nunca parpadea al ampliar. */
    fun nearest(timeUs: Long): Bitmap? = stored.keys.minByOrNull { kotlin.math.abs(it - timeUs) }?.let(stored::get)

    fun request(times: List<Long>, stepUs: Long) {
        if (times == wanted) return
        wanted = times
        val previous = job
        job = scope.launch(Dispatchers.IO) {
            previous?.cancelAndJoin()
            val missing = times.filterNot(stored::containsKey)
            if (missing.isEmpty()) return@launch
            if (stored.size > LIMIT) stored.keys.filterNot(times::contains).forEach(stored::remove)
            try {
                // Con pasos largos sale más barato saltar entre fotogramas clave que decodificar todo lo intermedio.
                if (kind == SourceKind.VIDEO && stepUs > SPARSE_US) sparse(missing) else dense(missing)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Sin miniaturas la línea de tiempo sigue siendo utilizable.
            }
        }
    }

    private fun CoroutineScope.dense(times: List<Long>) {
        val source: FrameSource = Importer.open(file, kind)
        source.use {
            it.readFrames(times.toLongArray(), SIDE) { i, frame ->
                put(times[i], frame.copy(Bitmap.Config.ARGB_8888, false))
                isActive
            }
        }
    }

    private fun CoroutineScope.sparse(times: List<Long>) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.path)
            for (time in times) {
                if (!isActive) return
                val at = time.coerceAtMost((durationUs - 1).coerceAtLeast(0))
                retriever.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, SIDE * 2, SIDE * 2)?.let { put(time, it) }
            }
        } finally {
            retriever.release()
        }
    }

    private fun put(time: Long, bitmap: Bitmap) {
        stored[time] = bitmap
        scope.launch { arrivals++ }
    }

    private companion object {
        const val SIDE = 128
        const val LIMIT = 240
        const val SPARSE_US = 1_500_000L
    }
}
