package app.igstickers.media

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class LoopMode { DIRECT, BLEND, BOOMERANG }

/** Un fotograma del sticker: la muestra [a], mezclada con [b] según [mix] cuando hay fundido. */
data class PlannedFrame(val a: Int, val b: Int, val mix: Float, val durationMs: Int)

/**
 * Lista exacta de lo que se verá y se exportará. La vista previa y el codificador recorren
 * el mismo plan, por eso no pueden discrepar.
 */
class FramePlan(val samplesUs: LongArray, val frames: List<PlannedFrame>) {
    val durationMs: Int = frames.sumOf { it.durationMs }
    val startsMs: IntArray = IntArray(frames.size).also { starts ->
        var t = 0
        frames.forEachIndexed { i, frame -> starts[i] = t; t += frame.durationMs }
    }

    fun indexAt(timeMs: Int): Int {
        if (frames.isEmpty()) return 0
        val found = startsMs.binarySearch(timeMs)
        return if (found >= 0) found else (-found - 2).coerceIn(0, frames.lastIndex)
    }

    /** Instante del origen que se muestra en [frame]. */
    fun sourceTimeUs(frame: Int): Long = if (frames.isEmpty()) 0 else samplesUs[frames[frame].a]

    companion object {
        const val MIN_FRAMES = 2

        fun build(info: SourceInfo, startUs: Long, endUs: Long, fps: Float, loop: LoopMode, blendMs: Int): FramePlan {
            if (!info.isAnimated) return FramePlan(longArrayOf(0), listOf(PlannedFrame(0, -1, 0f, 1000)))
            val start = startUs.coerceIn(0, max(0, info.durationUs))
            val end = endUs.coerceIn(start, max(start, info.durationUs))
            val (samples, durations) = info.frameTimesUs?.let { native(it, info.durationUs, start, end) }
                ?: sampled(start, end, fps, info)
            return FramePlan(samples, arrange(durations, loop, blendMs))
        }

        /** Duración de un fotograma del origen: el paso más fino con el que tiene sentido recortar. */
        fun stepUs(info: SourceInfo): Long = when {
            info.kind == SourceKind.VIDEO && info.frameRate > 0 -> (1_000_000.0 / info.frameRate).roundToLong()
            else -> 10_000L
        }

        private fun sampled(start: Long, end: Long, fps: Float, info: SourceInfo): Pair<LongArray, IntArray> {
            val count = max(MIN_FRAMES, ((end - start) * fps / 1_000_000.0).roundToInt())
            val samples = LongArray(count) { i ->
                val t = start + i * 1_000_000.0 / fps
                // Las muestras se ajustan a la rejilla del origen: al mover el tramo se reaprovechan las ya leídas.
                val times = info.videoTimesUs
                val sourceFps = info.frameRate
                if (times != null && times.isNotEmpty()) {
                    val found = times.binarySearch(t.roundToLong() + VideoSource.TOLERANCE_US)
                    times[if (found >= 0) found else (-found - 2).coerceAtLeast(0)]
                } else if (sourceFps > 0) (floor(t * sourceFps / 1_000_000.0 + 0.01) * 1_000_000.0 / sourceFps).roundToLong()
                else t.roundToLong()
            }
            // Se redondean los instantes, no las duraciones, para conservar la longitud total.
            val marks = IntArray(count + 1) { (it * 1000.0 / fps).roundToInt() }
            return samples to IntArray(count) { marks[it + 1] - marks[it] }
        }

        private fun native(times: LongArray, total: Long, start: Long, end: Long): Pair<LongArray, IntArray> {
            val samples = ArrayList<Long>()
            val marks = ArrayList<Long>()
            for (i in times.indices) {
                val from = times[i]
                val to = if (i + 1 < times.size) times[i + 1] else total
                if (to <= start || from >= end) continue
                samples += from
                marks += max(from, start) - start
            }
            marks += end - start
            val ms = marks.map { (it / 1000.0).roundToInt() }
            return samples.toLongArray() to IntArray(samples.size) { max(1, ms[it + 1] - ms[it]) }
        }

        private fun arrange(durations: IntArray, loop: LoopMode, blendMs: Int): List<PlannedFrame> {
            val n = durations.size
            fun plain(i: Int) = PlannedFrame(i, -1, 0f, durations[i])
            return when (loop) {
                LoopMode.DIRECT -> List(n, ::plain)
                // Los extremos no se repiten: así el rebote no se detiene en ellos.
                LoopMode.BOOMERANG -> List(n, ::plain) + (n - 2 downTo 1).map(::plain)
                LoopMode.BLEND -> {
                    val fade = blendLength(durations, blendMs)
                    List(n - fade) { i ->
                        if (i < fade) {
                            PlannedFrame(i, n - fade + i, 1f - (i + 1f) / (fade + 1f), durations[i])
                        } else {
                            plain(i)
                        }
                    }
                }
            }
        }

        /** Fotogramas que se solapan. Nunca más de la mitad del tramo. */
        private fun blendLength(durations: IntArray, blendMs: Int): Int {
            var ms = 0
            var count = 0
            while (count < durations.size && ms < blendMs) ms += durations[count++]
            return min(count, max(0, min(durations.size / 2, durations.size - MIN_FRAMES)))
        }
    }
}
