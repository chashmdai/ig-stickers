package app.igstickers.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.igstickers.R
import app.igstickers.editor.EditorSession

enum class Tab(val label: String) { TIME("Tramo"), LOOP("Bucle"), FRAME("Encuadre"), WAVE("Onda"), FILL("Fondo") }

@Composable
fun EditorScreen(
    session: EditorSession, placeholder: android.graphics.Bitmap?, canvasModifier: Modifier, onClose: () -> Unit, onSave: () -> Unit, onPublish: () -> Unit, onProblem: (Throwable) -> Unit,
) {
    val palette = LocalPalette.current
    val available = buildList {
        if (session.isAnimated) add(Tab.TIME)
        if (session.isAnimated && !session.isAudio) add(Tab.LOOP)
        if (session.pictureSize != null) add(Tab.FRAME)
        if (session.isAudio) add(Tab.WAVE)
        if (session.fillMatters) add(Tab.FILL)
    }
    var wanted by rememberSaveable(session.id) { mutableStateOf(available.first()) }
    val tab = if (wanted in available) wanted else available.first()
    LaunchedEffect(tab) { if (tab != Tab.LOOP) session.comparing = false }

    // El sonido del fragmento se detiene al salir de la pantalla.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(session.listening) {
        if (!session.listening) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    withFrameNanos { }
                    session.syncSound(active = session.scrub == null)
                }
            } finally {
                session.syncSound(active = false)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIconButton(R.drawable.ic_atras, "Volver. El borrador queda guardado", onClick = onClose)
            Spacer(Modifier.weight(1f))
            if (session.isAudio) Text("Sticker silencioso", style = Type.label, color = palette.muted, modifier = Modifier.padding(end = 16.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            if (session.broken) {
                Text(
                    "Este archivo ya no se puede leer. Vuelve atrás e impórtalo de nuevo.", textAlign = TextAlign.Center, color = palette.muted,
                    modifier = Modifier.padding(24.dp),
                )
            } else {
                CompareAwareCanvas(session, placeholder, canvasModifier.aspectRatio(1f))
            }
        }
        // El panel cambia dentro de un alto común: el lienzo y los botones no se mueven al pasar de uno a otro.
        AnimatedContent(
            tab, Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = if (session.isAnimated) 138.dp else 84.dp),
            transitionSpec = { fadeIn(tween(160, 60)) togetherWith fadeOut(tween(90)) }, contentAlignment = Alignment.Center, label = "panel",
        ) { current ->
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (current) {
                    Tab.TIME -> TimePanel(session)
                    Tab.LOOP -> LoopPanel(session)
                    Tab.FRAME -> FramePanel(session)
                    Tab.WAVE -> WavePanel(session, onProblem)
                    Tab.FILL -> FillPanel(session)
                }
            }
        }
        // «Fondo» aparece y desaparece durante el propio gesto: su sitio está reservado para que el lienzo no salte.
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            androidx.compose.animation.AnimatedVisibility(available.size > 1, enter = fadeIn(), exit = fadeOut()) {
                Tabs(available, tab) { wanted = it }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp), Arrangement.spacedBy(10.dp),
            Alignment.CenterVertically,
        ) {
            RoundIconButton(R.drawable.ic_guardar, "Guardar el archivo en el teléfono", size = 56.dp, fill = palette.surface, enabled = !session.broken, onClick = onSave)
            PrimaryButton(
                if (session.project.isPublished) "Ya está en Instagram" else "Añadir a Instagram", Modifier.weight(1f), enabled = !session.broken,
                onClick = onPublish,
            )
        }
    }
}

/** Durante la comparación el lienzo muestra el último fotograma sobre el primero, quieto. */
@Composable
private fun CompareAwareCanvas(session: EditorSession, placeholder: android.graphics.Bitmap?, modifier: Modifier) {
    if (session.comparing) LoopOverlay(session, modifier) else StickerCanvas(session, placeholder, modifier)
}

@Composable
private fun Tabs(tabs: List<Tab>, selected: Tab, onSelect: (Tab) -> Unit) {
    val palette = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp).selectableGroup(),
        Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
    ) {
        for (tab in tabs) {
            val active = tab == selected
            val ink by animateColorAsState(if (active) palette.ink else palette.muted, label = "texto")
            val fill by animateColorAsState(if (active) palette.surface else palette.surface.copy(alpha = 0f), label = "fondo")
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(fill)
                    .selectable(active, role = Role.Tab) { onSelect(tab) }.padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) { Text(tab.label, style = Type.label, color = ink) }
        }
    }
}
