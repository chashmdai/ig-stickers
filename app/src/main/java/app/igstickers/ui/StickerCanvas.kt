package app.igstickers.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.igstickers.data.Fill
import app.igstickers.data.Framing
import app.igstickers.editor.EditorSession
import app.igstickers.render.Geometry
import app.igstickers.render.Layer
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Tablero que representa la transparencia. Discreto: no debe competir con la imagen. */
fun DrawScope.checkerboard(a: Color, b: Color, cell: Float) {
    drawRect(a)
    val columns = (size.width / cell).toInt() + 1
    val rows = (size.height / cell).toInt() + 1
    for (y in 0 until rows) for (x in 0 until columns) {
        if ((x + y) % 2 == 0) continue
        val left = x * cell
        val top = y * cell
        drawRect(b, Offset(left, top), Size(minOf(cell, size.width - left), minOf(cell, size.height - top)))
    }
}

/**
 * El sticker, a tamaño completo, con la imagen bajo los dedos: un dedo desplaza, dos amplían y giran,
 * y dos toques alternan entre llenar y ver completa.
 */
@Composable
fun StickerCanvas(session: EditorSession, placeholder: android.graphics.Bitmap?, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(session)
    val ghost by animateFloatAsState(
        if (session.adjusting) 1f else 0f, tween(if (session.adjusting) 120 else 220), label = "contorno",
    )
    var settling by remember { mutableStateOf<Job?>(null) }
    var lastTap by remember { mutableLongStateOf(0L) }

    // El motor de reproducción vive con el lienzo: al salir de la pantalla se detiene solo.
    LaunchedEffect(session.playback) { session.playback?.run() }

    fun settle(target: Framing) {
        settling?.cancel()
        settling = scope.launch { animateFraming(current, target) }
    }

    Canvas(
        modifier
            .fillMaxSize()
            .semantics { contentDescription = "Vista previa del sticker. Pellizca, desplaza o gira para encuadrar." }
            .pointerInput(session) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val size = current.pictureSize ?: return@awaitEachGesture
                    settling?.cancel()
                    val start = current.look.framing
                    var raw = start
                    var moved = false
                    var travelled = 0f
                    var snaps = emptySet<String>()
                    val side = this.size.width.toFloat()
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.none { it.pressed }) break
                        val pan = event.calculatePan()
                        val zoom = event.calculateZoom()
                        val turn = event.calculateRotation()
                        travelled += hypot(pan.x, pan.y) + abs(zoom - 1f) * side + abs(turn) * 4
                        if (!moved && travelled < viewConfiguration.touchSlop) continue
                        if (!moved) {
                            moved = true
                            current.adjusting = true
                        }
                        raw = transform(raw, event.calculateCentroid(useCurrent = false), pan, zoom, turn, side)
                        val (snapped, now) = snap(raw, size.first, size.second)
                        if ((now - snaps).isNotEmpty()) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        snaps = now
                        current.change { it.copy(framing = snapped) }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                    if (moved) {
                        current.adjusting = false
                        val resting = Geometry.withoutSlivers(
                            Geometry.contained(current.look.framing, size.first, size.second), size.first, size.second,
                        )
                        if (resting != current.look.framing) settle(resting)
                    } else {
                        val time = down.uptimeMillis
                        if (time - lastTap < viewConfiguration.doubleTapTimeoutMillis) {
                            lastTap = 0
                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                            settle(if (isFilled(start)) contain(start, size) else cover(start))
                        } else {
                            lastTap = time
                        }
                    }
                }
            },
    ) {
        val side = size.minDimension
        val shown = session.playback?.shown
        val scrub = session.scrub
        val painter = session.painter
        val still = session.picture
        val image = scrub ?: still ?: shown?.a

        // Lo que quedará fuera se ve atenuado mientras se ajusta, para saber hacia dónde mover.
        if (ghost > 0f && image != null && !image.isRecycled) drawIntoCanvas {
            painter.drawOverflow(it.nativeCanvas, side, image, (ghost * 70).toInt())
        }
        clipRect(0f, 0f, side, side) {
            if (session.look.fill == Fill.NONE) checkerboard(palette.checkerA, palette.checkerB, 12.dp.toPx())
            else drawRect(palette.checkerB)
        }
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            when {
                scrub != null -> painter.draw(native, side, Layer(scrub, 0))
                session.isAudio && session.wave != null -> painter.draw(native, side, Layer(still, shown?.timeUs ?: session.look.startUs))
                still != null -> painter.draw(native, side, Layer(still, 0))
                shown?.a != null && !shown.a.isRecycled -> painter.draw(
                    native, side, Layer(shown.a, shown.timeUs), shown.b?.let { Layer(it, shown.blendUs) }, shown.mix,
                )
                // Mientras llega el primer fotograma se ve la miniatura guardada: abrir una creación no parpadea.
                placeholder != null -> native.drawBitmap(placeholder, null, android.graphics.RectF(0f, 0f, side, side), placeholderPaint)
            }
        }
        if (ghost > 0f) guides(session.look.framing, side, ghost, palette.accent)
    }
}

private val placeholderPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)

private fun DrawScope.guides(framing: Framing, side: Float, alpha: Float, accent: Color) {
    val line = 1.dp.toPx()
    for (i in 1..2) {
        val at = side * i / 3f
        drawLine(Color.White.copy(alpha = 0.34f * alpha), Offset(at, 0f), Offset(at, side), line)
        drawLine(Color.White.copy(alpha = 0.34f * alpha), Offset(0f, at), Offset(side, at), line)
    }
    val middle = side / 2
    if (framing.x == 0f) drawLine(accent.copy(alpha = alpha), Offset(middle, 0f), Offset(middle, side), line * 1.5f)
    if (framing.y == 0f) drawLine(accent.copy(alpha = alpha), Offset(0f, middle), Offset(side, middle), line * 1.5f)
}

/** Escala y gira alrededor de los dedos: el punto que se toca no se mueve de debajo. */
private fun transform(f: Framing, centroid: Offset, pan: Offset, zoom: Float, turn: Float, side: Float): Framing {
    val scale = (f.scale * zoom).coerceIn(Geometry.MIN_SCALE, Geometry.MAX_SCALE)
    val k = scale / f.scale
    if (centroid == Offset.Unspecified) return f
    val cx = centroid.x / side - 0.5f
    val cy = centroid.y / side - 0.5f
    val dx = f.x - cx
    val dy = f.y - cy
    val r = Math.toRadians(turn.toDouble())
    val c = cos(r).toFloat()
    val s = sin(r).toFloat()
    return Framing(
        scale = scale,
        x = cx + (dx * c - dy * s) * k + pan.x / side,
        y = cy + (dx * s + dy * c) * k + pan.y / side,
        rotation = f.rotation + turn,
    )
}

/** Imanes suaves en los puntos que se buscan a menudo. Se calculan sobre el gesto sin ajustar, así nunca atrapan. */
private fun snap(raw: Framing, width: Int, height: Int): Pair<Framing, Set<String>> {
    val hits = HashSet<String>()
    var f = raw
    val quarter = (raw.rotation / 90f).roundToInt() * 90f
    if (abs(raw.rotation - quarter) < 3.5f) {
        f = f.copy(rotation = quarter)
        hits += "giro$quarter"
    }
    for ((name, scale) in listOf("llenar" to Geometry.coverScale(f.rotation), "encajar" to Geometry.containScale(width, height, f.rotation))) {
        if (abs(raw.scale / scale - 1f) < 0.025f) {
            f = f.copy(scale = scale)
            hits += name
        }
    }
    if (abs(raw.x) < 0.012f) {
        f = f.copy(x = 0f)
        hits += "x"
    }
    if (abs(raw.y) < 0.012f) {
        f = f.copy(y = 0f)
        hits += "y"
    }
    return f to hits
}

fun isFilled(f: Framing) = abs(f.x) < 0.001f && abs(f.y) < 0.001f && abs(f.scale / Geometry.coverScale(f.rotation) - 1f) < 0.002f
fun isContained(f: Framing, size: Pair<Int, Int>) = abs(f.x) < 0.001f && abs(f.y) < 0.001f &&
    abs(f.scale / Geometry.containScale(size.first, size.second, f.rotation) - 1f) < 0.002f

fun cover(f: Framing) = Framing(Geometry.coverScale(f.rotation), 0f, 0f, f.rotation)
fun contain(f: Framing, size: Pair<Int, Int>) =
    Framing(Geometry.containScale(size.first, size.second, f.rotation), 0f, 0f, f.rotation)

/** Lleva el encuadre a su destino con un muelle. Otro gesto puede interrumpirlo en cualquier punto. */
suspend fun animateFraming(session: EditorSession, target: Framing) {
    val from = session.look.framing
    Animatable(0f).animateTo(1f, spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.0005f)) {
        val t = value
        fun mix(a: Float, b: Float) = a + (b - a) * t
        session.change {
            it.copy(
                framing = Framing(mix(from.scale, target.scale), mix(from.x, target.x), mix(from.y, target.y), mix(from.rotation, target.rotation)),
            )
        }
    }
    session.change { it.copy(framing = target.copy(rotation = target.rotation.mod(360f))) }
}

/** El último fotograma al 50 % sobre el primero: lo que no coincide es el salto. */
@Composable
fun LoopOverlay(session: EditorSession, modifier: Modifier) {
    val palette = LocalPalette.current
    val plan = session.playback?.plan ?: return
    if (plan.frames.isEmpty()) return
    val first = plan.samplesUs[plan.frames.first().a]
    val last = plan.samplesUs[plan.frames.last().a]
    var pair by remember { mutableStateOf<Pair<android.graphics.Bitmap, android.graphics.Bitmap>?>(null) }
    val ready = session.clip?.let { it.arrivals >= 0 && it.has(first) && it.has(last) } == true
    LaunchedEffect(first, last, ready) {
        val clip = session.clip ?: return@LaunchedEffect
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val a = clip.decode(first)
            val b = clip.decode(last)
            if (a != null && b != null) a to b else null
        }?.let { pair = it }
    }
    val painter = session.painter
    Canvas(modifier.fillMaxSize().semantics { contentDescription = "Primer y último fotograma superpuestos" }) {
        if (session.look.fill == Fill.NONE) checkerboard(palette.checkerA, palette.checkerB, 12.dp.toPx())
        pair?.let { (a, b) -> drawIntoCanvas { painter.draw(it.nativeCanvas, size.minDimension, Layer(a, 0), Layer(b, 0), 0.5f) } }
    }
}
