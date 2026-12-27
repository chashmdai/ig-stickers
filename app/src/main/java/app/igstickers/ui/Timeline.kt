package app.igstickers.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.igstickers.editor.EditorSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

enum class Grip { START, END, BODY }

/**
 * Elige el tramo. Los tiradores cambian cada extremo y el cuerpo lo desplaza entero. Con videos cortos se ve
 * todo; con los largos la tira se acerca al tramo para que un milímetro siga siendo una fracción de segundo.
 */
@Composable
fun Timeline(session: EditorSession, grip: Grip?, onGrip: (Grip?) -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val total = session.project.source.durationUs.toFloat().coerceAtLeast(1f)
    var width by remember { mutableIntStateOf(0) }
    val handle = with(density) { 18.dp.toPx() }

    // Ventana visible, en microsegundos.
    val from = remember(session) { Animatable(0f, 1f) }
    val span = remember(session) { Animatable(total, 1f) }
    var fitting by remember { mutableStateOf<Job?>(null) }

    fun fit(animate: Boolean) {
        val look = session.look
        val length = (look.endUs - look.startUs).toFloat()
        val whole = total <= SHOW_ALL_US || length >= total * 0.35f
        val nextSpan = when {
            whole -> total
            length / span.value in 0.28f..0.72f && span.value < total -> span.value
            else -> min(total, length * 2f)
        }
        val center = (look.startUs + look.endUs) / 2f
        val nextFrom = if (whole) 0f else (center - nextSpan / 2).coerceIn(0f, total - nextSpan)
        fitting?.cancel()
        fitting = scope.launch {
            if (animate) {
                launch { span.animateTo(nextSpan, spring(dampingRatio = 1f, stiffness = 320f)) }
                from.animateTo(nextFrom, spring(dampingRatio = 1f, stiffness = 320f))
            } else {
                span.snapTo(nextSpan)
                from.snapTo(nextFrom)
            }
        }
    }
    LaunchedEffect(session) { fit(animate = false) }
    val zoomed = total > SHOW_ALL_US

    // Los tiradores llegan casi al borde: ahí el gesto de volver no debe quitarle el arrastre a la línea de tiempo.
    Column(modifier.systemGestureExclusion()) {
        Canvas(
            Modifier.fillMaxWidth().height(60.dp).onSizeChanged { width = it.width }
                .semantics {
                    contentDescription = "Tramo del sticker. Los botones de la pestaña Bucle permiten ajustarlo fotograma a fotograma."
                    stateDescription = "Desde ${clock(session.look.startUs)} hasta ${clock(session.look.endUs)}"
                }
                .pointerInput(session) {
                    awaitEachGesture {
                        val inner = size.width - 2 * handle
                        fun x(time: Float) = handle + (time - from.value) / span.value * inner
                        val down = awaitFirstDown()
                        val look = session.look
                        val left = x(look.startUs.toFloat())
                        val right = x(look.endUs.toFloat())
                        val reach = 26.dp.toPx()
                        // Con el tramo muy estrecho manda el tirador más cercano al dedo.
                        val toStart = abs(down.position.x - (left - handle / 2))
                        val toEnd = abs(down.position.x - (right + handle / 2))
                        val chosen = when {
                            min(toStart, toEnd) <= reach -> if (toStart <= toEnd) Grip.START else Grip.END
                            down.position.x in left..right -> Grip.BODY
                            else -> null
                        }
                        down.consume()
                        fitting?.cancel()
                        val startUs = look.startUs.toFloat()
                        val endUs = look.endUs.toFloat()
                        val minimum = session.minLengthUs.toFloat()
                        val originFrom = from.value
                        var pointer = down.position.x
                        var blocked = false
                        var active = false

                        fun apply() {
                            // El desplazamiento se mide en el tiempo, de modo que la ventana puede moverse por debajo.
                            val delta = (pointer - down.position.x) / inner * span.value + (from.value - originFrom)
                            val hit: Boolean
                            when (chosen) {
                                Grip.START -> {
                                    val wanted = startUs + delta
                                    val value = wanted.coerceIn(0f, endUs - minimum)
                                    hit = value != wanted
                                    session.setTrim(value.toLong(), look.endUs)
                                    session.scrubTo(value.toLong())
                                }
                                Grip.END -> {
                                    val wanted = endUs + delta
                                    val value = wanted.coerceIn(startUs + minimum, total)
                                    hit = value != wanted
                                    session.setTrim(look.startUs, if (value >= total) session.project.source.durationUs else value.toLong())
                                    session.scrubTo(max(value.toLong() - session.stepUs, look.startUs))
                                }
                                else -> {
                                    val wanted = startUs + delta
                                    val value = wanted.coerceIn(0f, total - (endUs - startUs))
                                    hit = value != wanted
                                    val length = look.endUs - look.startUs
                                    val at = value.toLong().coerceAtMost(session.project.source.durationUs - length)
                                    session.setTrim(at, at + length)
                                    session.scrubTo(at)
                                }
                            }
                            if (hit && !blocked) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            blocked = hit
                        }

                        var pan: Job? = null
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            pointer = change.position.x
                            change.consume()
                            if (chosen == null) continue
                            if (!active) {
                                if (abs(pointer - down.position.x) < viewConfiguration.touchSlop / 2) continue
                                active = true
                                onGrip(chosen)
                                haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                // Junto al borde la tira avanza sola mientras el dedo espera.
                                pan = scope.launch {
                                    val edge = 34.dp.toPx()
                                    while (isActive) {
                                        withFrameNanos { }
                                        val push = when {
                                            pointer < edge -> -(edge - pointer) / edge
                                            pointer > size.width - edge -> (pointer - size.width + edge) / edge
                                            else -> 0f
                                        }
                                        if (push == 0f || span.value >= total) continue
                                        val next = (from.value + push.coerceIn(-1.4f, 1.4f) * span.value * 0.011f).coerceIn(0f, total - span.value)
                                        if (next != from.value) {
                                            from.snapTo(next)
                                            apply()
                                        }
                                    }
                                }
                            }
                            apply()
                        }
                        pan?.cancel()
                        if (active) {
                            session.scrubTo(null)
                            onGrip(null)
                            fit(animate = true)
                        } else {
                            // Un toque: dentro del tramo mueve la reproducción; fuera, trae el tramo a ese punto.
                            val time = from.value + (down.position.x - handle) / inner * span.value
                            if (chosen == Grip.BODY || chosen != null) {
                                session.playback?.let { playback ->
                                    val frames = playback.plan
                                    val i = frames.frames.indices.minByOrNull { abs(frames.sourceTimeUs(it) - time) } ?: 0
                                    playback.seek(frames.startsMs.getOrElse(i) { 0 })
                                }
                            } else {
                                val length = look.endUs - look.startUs
                                val at = (time - length / 2f).coerceIn(0f, total - length).toLong()
                                session.setTrim(at, at + length)
                                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                fit(animate = true)
                            }
                        }
                    }
                },
        ) {
            val inner = size.width - 2 * handle
            fun x(time: Float) = handle + (time - from.value) / span.value * inner
            val strip = Path().apply {
                addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        max(0f, x(0f) - handle), 0f, min(size.width, x(total) + handle), size.height, CornerRadius(12.dp.toPx()),
                    ),
                )
            }
            clipPath(strip) {
                drawRect(palette.surface)
                if (session.isAudio) waveform(session, from.value, span.value, handle, inner, palette.muted) else {
                    tiles(session, from.value, span.value, total, handle, inner)
                }
                val left = x(session.look.startUs.toFloat())
                val right = x(session.look.endUs.toFloat())
                val shade = palette.background.copy(alpha = 0.66f)
                drawRect(shade, Offset.Zero, Size(max(0f, left), size.height))
                drawRect(shade, Offset(right, 0f), Size(max(0f, size.width - right), size.height))
            }
            selection(
                x(session.look.startUs.toFloat()), x(session.look.endUs.toFloat()), handle, palette.accent, palette.onAccent, grip,
            )
            val shown = session.playback?.shown
            if (grip == null && shown != null) {
                val at = x(shown.timeUs.toFloat()).coerceIn(x(session.look.startUs.toFloat()), x(session.look.endUs.toFloat()))
                drawRoundRect(Color.Black.copy(alpha = 0.35f), Offset(at - 2.dp.toPx(), 0f), Size(4.dp.toPx(), size.height), CornerRadius(2.dp.toPx()))
                drawRoundRect(Color.White, Offset(at - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height), CornerRadius(1.dp.toPx()))
            }
        }
        if (zoomed && span.value < total) Overview(session, total, from.value, span.value) { fit(animate = true) }
    }
}

private const val SHOW_ALL_US = 15_000_000f

private fun DrawScope.selection(left: Float, right: Float, handle: Float, accent: Color, grain: Color, grip: Grip?) {
    val edge = 2.5.dp.toPx()
    val radius = 12.dp.toPx()
    drawRect(accent, Offset(left - 1, 0f), Size(right - left + 2, edge))
    drawRect(accent, Offset(left - 1, size.height - edge), Size(right - left + 2, edge))
    for ((isStart, x) in listOf(true to left - handle, false to right)) {
        val r = CornerRadius(radius)
        val shape = Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    x, 0f, x + handle, size.height,
                    topLeftCornerRadius = if (isStart) r else CornerRadius.Zero, bottomLeftCornerRadius = if (isStart) r else CornerRadius.Zero,
                    topRightCornerRadius = if (isStart) CornerRadius.Zero else r, bottomRightCornerRadius = if (isStart) CornerRadius.Zero else r,
                ),
            )
        }
        drawPath(shape, accent)
        val held = grip == (if (isStart) Grip.START else Grip.END)
        val tall = if (held) 26.dp.toPx() else 18.dp.toPx()
        drawRoundRect(
            grain, Offset(x + handle / 2 - 1.dp.toPx(), (size.height - tall) / 2), Size(2.dp.toPx(), tall), CornerRadius(1.dp.toPx()),
        )
    }
}

private val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG)

private fun DrawScope.tiles(session: EditorSession, from: Float, span: Float, total: Float, pad: Float, inner: Float) {
    val thumbs = session.thumbs ?: return
    thumbs.arrivals // Se vuelve a dibujar cuando llega una miniatura.
    val ideal = size.height * 0.8f
    val fit = ceil(inner / ideal).toInt().coerceAtLeast(1)
    // Pasos en potencias de dos: al acercar se conservan la mitad de las miniaturas ya leídas.
    var step = total / fit
    while (step / span * inner > ideal * 1.6f) step /= 2
    val tile = step / span * inner
    val first = ((from - pad / inner * span) / step).toInt().coerceAtLeast(0)
    val last = min(ceil((from + span * (1 + pad / inner)) / step).toInt(), ceil(total / step - 0.01f).toInt() - 1)
    thumbs.request((first..last).map { (it * step).toLong() }, step.toLong())
    drawIntoCanvas { canvas ->
        for (i in first..last) {
            val time = (i * step).toLong()
            val bitmap = thumbs.get(time) ?: thumbs.nearest(time) ?: continue
            val x = pad + (i * step - from) / span * inner
            canvas.nativeCanvas.drawBitmap(bitmap, centered(bitmap, tile, size.height), RectF(x, 0f, x + tile + 1, size.height), tilePaint)
        }
    }
}

private fun centered(bitmap: Bitmap, w: Float, h: Float): Rect {
    val k = min(bitmap.width / w, bitmap.height / h)
    val cw = w * k
    val ch = h * k
    val l = (bitmap.width - cw) / 2
    val t = (bitmap.height - ch) / 2
    return Rect(l.toInt(), t.toInt(), (l + cw).toInt(), (t + ch).toInt())
}

private fun DrawScope.waveform(session: EditorSession, from: Float, span: Float, pad: Float, inner: Float, color: Color) {
    val wave = session.wave ?: return
    val slot = 4.dp.toPx()
    val bar = 2.5.dp.toPx()
    var x = 0f
    while (x < size.width) {
        val a = from + (x - pad) / inner * span
        val b = a + slot / inner * span
        if (a >= 0 && a < wave.durationUs) {
            val h = max(bar, wave.peak(a.toLong(), b.toLong()) * size.height * 0.74f)
            drawRoundRect(color, Offset(x, (size.height - h) / 2), Size(bar, h), CornerRadius(bar / 2))
        }
        x += slot
    }
}

/** Mapa del archivo entero, solo cuando la tira no lo muestra completo. */
@Composable
private fun Overview(session: EditorSession, total: Float, from: Float, span: Float, onDone: () -> Unit) {
    val palette = LocalPalette.current
    fun jump(fraction: Float) {
        val length = session.look.endUs - session.look.startUs
        val at = (fraction.coerceIn(0f, 1f) * total - length / 2f).coerceIn(0f, total - length).toLong()
        session.setTrim(at, at + length)
        session.scrubTo(at)
    }
    Canvas(
        Modifier.fillMaxWidth().height(32.dp)
            .semantics { contentDescription = "Posición del tramo en el archivo completo" }
            .pointerInput(session) {
                detectTapGestures { jump(it.x / size.width); session.scrubTo(null); onDone() }
            }
            .pointerInput(session) {
                detectHorizontalDragGestures(
                    onDragEnd = { session.scrubTo(null); onDone() }, onDragCancel = { session.scrubTo(null); onDone() },
                ) { change, _ -> change.consume(); jump(change.position.x / size.width) }
            },
    ) {
        val thick = 4.dp.toPx()
        val y = size.height / 2 - thick / 2
        drawRoundRect(palette.raised, Offset(0f, y), Size(size.width, thick), CornerRadius(thick / 2))
        drawRoundRect(
            palette.muted.copy(alpha = 0.5f), Offset(from / total * size.width, y), Size(span / total * size.width, thick), CornerRadius(thick / 2),
        )
        val w = max(14.dp.toPx(), (session.look.endUs - session.look.startUs) / total * size.width)
        val center = (session.look.startUs + session.look.endUs) / 2f / total * size.width
        drawRoundRect(
            palette.accent, Offset((center - w / 2).coerceIn(0f, size.width - w), size.height / 2 - thick), Size(w, thick * 2), CornerRadius(thick),
        )
        drawRoundRect(
            palette.background, Offset((center - w / 2).coerceIn(0f, size.width - w), size.height / 2 - thick), Size(w, thick * 2),
            CornerRadius(thick), style = Stroke(1.5.dp.toPx()),
        )
    }
}

/** «2,4 s» para duraciones. */
fun seconds(ms: Int): String = String.format(java.util.Locale.forLanguageTag("es"), if (ms < 9_950) "%.1f s" else "%.0f s", ms / 1000f)

/** «1:07,4» para posiciones. */
fun clock(us: Long): String {
    val tenths = (us + 50_000) / 100_000
    val seconds = tenths / 10
    val hours = seconds / 3600
    val head = if (hours > 0) "$hours:%02d".format(seconds / 60 % 60) else "${seconds / 60}"
    return "$head:%02d,%d".format(seconds % 60, tenths % 10)
}
