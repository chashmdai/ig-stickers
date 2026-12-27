package app.igstickers.editor

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import app.igstickers.media.FramePlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Fotograma en pantalla, con su mezcla si está dentro del empalme. */
class Shown(val plan: FramePlan, val index: Int, val a: Bitmap?, val b: Bitmap?, val mix: Float, val timeUs: Long, val blendUs: Long)

/**
 * Recorre el plan en bucle con sus duraciones exactas. Si un fotograma aún no ha llegado, espera en él:
 * es preferible a mostrar otro que no estará en el sticker.
 */
class Playback(private val frames: ClipFrames?) {
    var plan by mutableStateOf(FramePlan(longArrayOf(0), emptyList()))
        private set
    var playing by mutableStateOf(true)
    var shown by mutableStateOf<Shown?>(null)
        private set
    /** Milisegundos dentro del sticker. */
    var positionMs by mutableIntStateOf(0)
        private set
    private val recent = ArrayDeque<Bitmap>()

    fun load(next: FramePlan, keepTime: Boolean) {
        val at = if (keepTime && plan.frames.isNotEmpty()) plan.sourceTimeUs(plan.indexAt(positionMs)) else null
        plan = next
        positionMs = at?.let { time ->
            val i = next.frames.indices.minByOrNull { kotlin.math.abs(next.sourceTimeUs(it) - time) } ?: 0
            next.startsMs.getOrElse(i) { 0 }
        } ?: 0
    }

    fun seek(ms: Int) {
        positionMs = ms.coerceIn(0, (plan.durationMs - 1).coerceAtLeast(0))
    }

    suspend fun run() = coroutineScope {
        val ahead = HashMap<Int, Deferred<Shown?>>()
        var current: FramePlan? = null
        var clock = withFrameNanos { it }
        var carried = 0.0
        while (true) {
            val now = withFrameNanos { it }
            val elapsed = ((now - clock) / 1e6).coerceAtMost(100.0)
            clock = now
            val plan = plan
            if (plan.frames.isEmpty()) continue
            if (current !== plan) {
                ahead.values.forEach { it.cancel() }
                ahead.clear()
                current = plan
                carried = 0.0
            }
            var target = positionMs
            if (playing) {
                val whole = elapsed + carried
                carried = whole - whole.toInt()
                target = (positionMs + whole.toInt()) % plan.durationMs.coerceAtLeast(1)
            }
            val index = plan.indexAt(target)
            // Tres fotogramas por delante bastan para absorber un tropiezo del decodificador.
            for (step in 0..3) {
                val i = (index + step) % plan.frames.size
                if (i != shown?.index || shown?.plan !== plan) ahead.getOrPut(i) { decode(plan, i) }
            }
            val ready = ahead[index]
            if (ready == null) {
                positionMs = target
                continue
            }
            if (!ready.isCompleted) continue
            ahead.remove(index)
            val frame = ready.await() ?: continue
            positionMs = target
            shown = frame
            retire(frame)
            ahead.keys.filter { (it - index + plan.frames.size) % plan.frames.size > 3 }.forEach { ahead.remove(it)?.cancel() }
        }
    }

    private fun CoroutineScope.decode(plan: FramePlan, index: Int): Deferred<Shown?> = async(Dispatchers.Default) {
        val frame = plan.frames[index]
        val time = plan.samplesUs[frame.a]
        val blendTime = if (frame.b >= 0) plan.samplesUs[frame.b] else 0
        if (frames == null) return@async Shown(plan, index, null, null, frame.mix, time, blendTime)
        val a = frames.decode(time) ?: return@async null
        val b = if (frame.b >= 0) frames.decode(blendTime) ?: return@async null else null
        Shown(plan, index, a, b, frame.mix, time, blendTime)
    }

    /** Libera los que ya no pueden estar en la cola de dibujo, sin esperar al recolector. */
    private fun retire(frame: Shown) {
        listOfNotNull(frame.a, frame.b).forEach(recent::addLast)
        while (recent.size > 12) recent.removeFirst().recycle()
    }
}
