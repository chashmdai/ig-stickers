package app.igstickers.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.igstickers.R
import app.igstickers.data.Fill
import app.igstickers.data.Framing
import app.igstickers.data.Look
import app.igstickers.data.WaveStyle
import app.igstickers.editor.EditorSession
import app.igstickers.editor.ImageColors
import app.igstickers.media.LoopMode
import app.igstickers.render.Layer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Acción con icono y nombre. Los nombres no se sustituyen por iconos sueltos: se entienden a la primera. */
@Composable
private fun RowScope.Tool(@DrawableRes icon: Int, label: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val palette = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val tint = if (selected) palette.accent else palette.ink
    Column(
        Modifier.weight(1f).pressable(source, 0.95f).clip(RoundedCornerShape(14.dp))
            .selectable(selected, source, androidx.compose.material3.ripple(), enabled, Role.Button, onClick)
            .graphicsLayer { alpha = if (enabled) 1f else 0.32f }.padding(vertical = 12.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(26.dp), tint = tint)
        Text(label, style = Type.small, color = tint, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
fun FramePanel(session: EditorSession) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val size = session.pictureSize ?: return
    val framing = session.look.framing
    fun go(target: Framing) {
        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
        scope.launch { animateFraming(session, target) }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Tool(R.drawable.ic_rellenar, "Rellenar", selected = isFilled(framing)) { go(cover(framing)) }
        Tool(R.drawable.ic_encajar, "Encajar", selected = isContained(framing, size) && !isFilled(framing)) { go(contain(framing, size)) }
        Tool(R.drawable.ic_girar, "Girar") {
            // Al girar se conserva la intención: lo que llenaba sigue llenando y lo que encajaba sigue encajado.
            val quarter = (Math.round(framing.rotation / 90f) + 1) * 90f
            val turned = framing.copy(rotation = quarter)
            go(
                when {
                    isFilled(framing) -> cover(turned)
                    isContained(framing, size) -> contain(turned, size)
                    else -> Framing(framing.scale, -framing.y, framing.x, framing.rotation + 90f)
                },
            )
        }
        Tool(R.drawable.ic_restablecer, "Restablecer", enabled = framing != Framing()) { go(Framing()) }
    }
}

@Composable
fun TimePanel(session: EditorSession) {
    val palette = LocalPalette.current
    val playback = session.playback
    var grip by remember { mutableStateOf<Grip?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIconButton(
                if (playback?.playing == true) R.drawable.ic_pausa else R.drawable.ic_reproducir,
                if (playback?.playing == true) "Pausar" else "Reproducir en bucle", Modifier.graphicsLayer { translationX = -10.dp.toPx() },
            ) { playback?.let { it.playing = !it.playing } }
            Text(seconds(playback?.plan?.durationMs ?: 0), style = Type.heading.copy(fontFeatureSettings = "tnum"), modifier = Modifier.graphicsLayer { translationX = -6.dp.toPx() })
            Text(
                "${clock(session.look.startUs)} a ${clock(session.look.endUs)}", style = Type.figures, color = palette.muted,
                modifier = Modifier.weight(1f).padding(start = 8.dp), textAlign = TextAlign.End,
            )
            val rates = session.offeredRates
            if (rates.size > 1) {
                val rate = session.look.fps
                QuietButton(
                    "${Math.round(rate)} fps", Modifier.graphicsLayer { translationX = 10.dp.toPx() }
                        .semantics { contentDescription = "${Math.round(rate)} fotogramas por segundo. Toca para cambiar la fluidez." }, color = palette.muted,
                ) { session.change { it.copy(fps = rates[(rates.indexOfFirst { r -> kotlin.math.abs(r - rate) < 0.5f } + 1) % rates.size]) } }
            }
            if (session.isAudio) RoundIconButton(
                if (session.listening) R.drawable.ic_sonido else R.drawable.ic_silencio,
                if (session.listening) "Silenciar" else "Escuchar el fragmento", Modifier.graphicsLayer { translationX = 10.dp.toPx() },
            ) { session.toggleListening() }
        }
        Timeline(session, grip, { grip = it })
    }
}

/** Dibuja un fotograma concreto del sticker, tal como quedará. */
@Composable
private fun PlanFrame(session: EditorSession, index: Int, modifier: Modifier) {
    val palette = LocalPalette.current
    val plan = session.playback?.plan ?: return
    val frame = plan.frames.getOrNull(index) ?: return
    val time = plan.samplesUs[frame.a]
    val arrivals = session.clip?.arrivals ?: 0
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(time, session.clip?.has(time) == true || arrivals == 0) {
        session.clip?.let { clip -> withContext(Dispatchers.Default) { clip.decode(time) }?.let { bitmap = it } }
    }
    val painter = session.painter
    val picture = if (session.isAudio) session.picture else bitmap
    Canvas(modifier) {
        if (session.look.fill == Fill.NONE) checkerboard(palette.checkerA, palette.checkerB, 6.dp.toPx())
        if (picture != null || session.isAudio) drawIntoCanvas { painter.draw(it.nativeCanvas, size.width, Layer(picture, time)) }
    }
}

@Composable
fun LoopPanel(session: EditorSession) {
    val palette = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val plan = session.playback?.plan ?: return
    val look = session.look
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Stepper("Final", "final", Modifier.weight(1f)) { session.nudge(start = false, it) }
            // Los dos fotogramas se tocan: la línea que los une es el salto que se verá en cada vuelta.
            Row(
                Modifier.clip(RoundedCornerShape(10.dp))
                    .toggleable(session.comparing, role = Role.Switch) {
                        haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                        session.comparing = it
                    }
                    .then(if (session.comparing) Modifier.border(2.dp, palette.accent, RoundedCornerShape(10.dp)) else Modifier)
                    .semantics { contentDescription = "Último y primer fotograma. Toca para superponerlos en grande." },
            ) {
                PlanFrame(session, plan.frames.lastIndex, Modifier.size(72.dp))
                PlanFrame(session, 0, Modifier.size(72.dp))
            }
            Stepper("Inicio", "inicio", Modifier.weight(1f)) { session.nudge(start = true, it) }
        }
        Segments(
            listOf(LoopMode.DIRECT to "Corte directo", LoopMode.BLEND to "Fundido", LoopMode.BOOMERANG to "Ida y vuelta"),
            look.loop, Modifier.fillMaxWidth(),
        ) { mode ->
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            session.change { it.copy(loop = mode) }
        }
    }
}

@Composable
private fun Stepper(label: String, name: String, modifier: Modifier, onStep: (Int) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = Type.small, color = LocalPalette.current.muted)
        Row {
            for ((icon, step, words) in listOf(
                Triple(R.drawable.ic_anterior, -1, "Un fotograma antes"), Triple(R.drawable.ic_siguiente, 1, "Un fotograma después"),
            )) RoundIconButton(icon, "$words en el $name", size = 48.dp) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onStep(step)
            }
        }
    }
}

@Composable
fun FillPanel(session: EditorSession) {
    var picking by remember { mutableStateOf(false) }
    val look = session.look
    val chosen = look.fillColor
    val offered = listOf(ImageColors.WHITE, ImageColors.BLACK) + session.colors
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Swatch("Transparente", look.fill == Fill.NONE, { session.change { it.copy(fill = Fill.NONE) } }) {
            val palette = LocalPalette.current
            Canvas(Modifier.size(44.dp)) { checkerboard(palette.checkerA, if (palette.isDark) Color(0xFF4A4A4A) else Color(0xFFC9CFCD), 7.dp.toPx()) }
        }
        if (session.picture != null || !session.isAudio) {
            Swatch("Imagen desenfocada", look.fill == Fill.BLUR, { session.change { it.copy(fill = Fill.BLUR) } }) {
                val tones = session.colors.map { Color(it) }.ifEmpty { listOf(Color.Gray) }
                Canvas(Modifier.size(44.dp)) { drawRect(Brush.linearGradient(tones + tones.first())) }
            }
        }
        for (color in offered) {
            Swatch(nameOf(color), look.fill == Fill.COLOR && chosen == color, { session.change { it.copy(fill = Fill.COLOR, fillColor = color) } }) {
                Box(Modifier.size(44.dp).background(Color(color)))
            }
        }
        val custom = look.fill == Fill.COLOR && chosen !in offered
        Swatch("Otro color", custom, { picking = true }) { ColorWheel(if (custom) Color(chosen) else null) }
    }
    if (picking) ColorSheet(chosen, { picking = false }) { color -> session.change { it.copy(fill = Fill.COLOR, fillColor = color) } }
}

private fun nameOf(color: Int) = when (color) {
    ImageColors.WHITE -> "Blanco"
    ImageColors.BLACK -> "Negro"
    else -> "Color de la imagen"
}

@Composable
private fun ColorWheel(center: Color?) {
    val palette = LocalPalette.current
    Canvas(Modifier.size(44.dp)) {
        drawRect(Brush.sweepGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.55f, 0.92f) }))
        drawCircle(center ?: palette.surface, size.width * 0.27f)
    }
}

@Composable
private fun Swatch(name: String, selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val palette = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.pressable(source, 0.92f).size(54.dp).clip(CircleShape)
            .selectable(selected, source, null, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name }
            .then(if (selected) Modifier.border(2.5.dp, palette.accent, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.clip(CircleShape).border(1.dp, palette.ink.copy(alpha = 0.18f), CircleShape)) { content() }
    }
}

@Composable
fun WavePanel(session: EditorSession, onProblem: (Throwable) -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var picking by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { runCatching { session.setCover(uri) }.onFailure(onProblem) }
    }
    val look = session.look
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Segments(listOf(WaveStyle.PROGRESS to "Avance", WaveStyle.PULSE to "Pulso"), look.waveStyle, Modifier.weight(1f)) { style ->
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                session.change { it.copy(waveStyle = style) }
            }
            Swatch("Color de la onda", false, { picking = true }) { Box(Modifier.size(44.dp).background(Color(look.waveColor))) }
        }
        val palette = LocalPalette.current
        if (session.project.cover == null) {
            QuietButton("Añadir una portada", Modifier.fillMaxWidth(), fill = palette.surface) {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        } else {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                QuietButton("Cambiar portada", Modifier.weight(1f), fill = palette.surface) {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                QuietButton("Quitar", fill = palette.surface) { session.removeCover() }
            }
        }
    }
    if (picking) ColorSheet(look.waveColor, { picking = false }) { color -> session.change { it.copy(waveColor = color) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColorSheet(initial: Int, onDismiss: () -> Unit, onColor: (Int) -> Unit) {
    val palette = LocalPalette.current
    val start = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) } }
    var hue by remember { mutableFloatStateOf(start[0]) }
    var saturation by remember { mutableFloatStateOf(if (start[1] < 0.02f) 0.6f else start[1]) }
    var value by remember { mutableFloatStateOf(if (start[2] < 0.05f) 0.8f else start[2]) }
    fun send() = onColor(Color.hsv(hue, saturation, value).toArgb())
    ModalBottomSheet(
        onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = palette.surface,
        contentColor = palette.ink, scrimColor = Color.Transparent,
    ) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding(), Arrangement.spacedBy(18.dp)) {
            fun shade(at: Offset, size: androidx.compose.ui.unit.IntSize) {
                saturation = (at.x / size.width).coerceIn(0f, 1f)
                value = 1f - (at.y / size.height).coerceIn(0f, 1f)
                send()
            }
            Canvas(
                Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(16.dp))
                    .semantics { contentDescription = "Intensidad y claridad del color" }
                    .pointerInput(Unit) { detectTapGestures { shade(it, size) } }
                    .pointerInput(Unit) { detectDragGestures { change, _ -> change.consume(); shade(change.position, size) } },
            ) {
                drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue, 1f, 1f))))
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                val at = Offset(saturation * size.width, (1 - value) * size.height)
                drawCircle(Color.hsv(hue, saturation, value), 11.dp.toPx(), at)
                drawCircle(Color.Black.copy(alpha = 0.3f), 13.5.dp.toPx(), at, style = Stroke(1.dp.toPx()))
                drawCircle(Color.White, 12.dp.toPx(), at, style = Stroke(2.5.dp.toPx()))
            }
            fun tone(x: Float, width: Int) {
                hue = (x / width).coerceIn(0f, 0.999f) * 360f
                send()
            }
            Canvas(
                Modifier.fillMaxWidth().height(48.dp)
                    .semantics { contentDescription = "Tono" }
                    .pointerInput(Unit) { detectTapGestures { tone(it.x, size.width) } }
                    .pointerInput(Unit) { detectDragGestures { change, _ -> change.consume(); tone(change.position.x, size.width) } },
            ) {
                val thick = 26.dp.toPx()
                val top = (size.height - thick) / 2
                drawRoundRect(
                    Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.85f, 0.95f) }), Offset(0f, top), Size(size.width, thick),
                    CornerRadius(thick / 2),
                )
                val x = (hue / 360f * size.width).coerceIn(thick / 2, size.width - thick / 2)
                drawCircle(Color.hsv(hue, 0.85f, 0.95f), thick * 0.62f, Offset(x, size.height / 2))
                drawCircle(Color.White, thick * 0.62f, Offset(x, size.height / 2), style = Stroke(3.dp.toPx()))
            }
        }
    }
}
