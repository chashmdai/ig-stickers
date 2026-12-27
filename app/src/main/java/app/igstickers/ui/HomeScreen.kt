package app.igstickers.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.igstickers.R
import app.igstickers.data.Project
import app.igstickers.media.SourceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val thumbs = LruCache<String, Bitmap>(80)

/** La miniatura que ya está en pantalla, para que el editor empiece mostrando lo mismo. */
fun cachedThumb(file: File, version: Long): Bitmap? = thumbs["${file.path}@$version"]

@Composable
fun StickerThumb(file: File, version: Long, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val key = "${file.path}@$version"
    var bitmap by remember(file.path) { mutableStateOf(thumbs[key]) }
    LaunchedEffect(key) {
        if (thumbs[key] == null) withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path) }?.let { thumbs.put(key, it) }
        thumbs[key]?.let { bitmap = it }
    }
    Box(modifier.drawBehind { checkerboard(palette.checkerA, palette.checkerB, 9.dp.toPx()) }) {
        bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

private fun describe(project: Project) = when (project.source.kind) {
    SourceKind.STILL -> "Imagen fija"
    SourceKind.AUDIO -> "Onda de audio"
    else -> "Animado"
}

@Composable
fun HomeScreen(
    projects: List<Project>, thumbFile: (Project) -> File, sharedModifier: @Composable (String) -> Modifier, connected: Boolean,
    onOpen: (Project) -> Unit, onDuplicate: (Project) -> Unit, onDelete: (Project) -> Unit, onPickMedia: () -> Unit, onPickFile: () -> Unit, onAccount: () -> Unit,
) {
    val palette = LocalPalette.current
    var menu by remember { mutableStateOf<Project?>(null) }
    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("IG Stickers", style = Type.title, modifier = Modifier.weight(1f))
            RoundIconButton(R.drawable.ic_cuenta, if (connected) "Cuenta de Instagram conectada" else "Cuenta de Instagram sin conectar", onClick = onAccount)
        }
        if (projects.isEmpty()) {
            Empty(Modifier.weight(1f))
        } else {
            val resume = projects.first().takeIf { !it.isPublished }
            LazyVerticalGrid(
                GridCells.Adaptive(104.dp), Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (resume != null) item(key = resume.id, span = { GridItemSpan(maxLineSpan) }) {
                    Resume(resume, thumbFile(resume), sharedModifier(resume.id), Modifier.animateItem(), { onOpen(resume) }) { menu = resume }
                }
                items(if (resume != null) projects.drop(1) else projects, key = Project::id) { project ->
                    Tile(project, thumbFile(project), sharedModifier(project.id), Modifier.animateItem(), { onOpen(project) }) { menu = project }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            RoundIconButton(R.drawable.ic_audio, "Elegir un audio u otro archivo", size = 56.dp, fill = palette.surface, onClick = onPickFile)
            PrimaryButton("Elegir foto o video", Modifier.weight(1f), onClick = onPickMedia)
        }
    }
    menu?.let { project -> ProjectMenu(project, { menu = null }, onDuplicate, onDelete) }
}

@Composable
private fun Empty(modifier: Modifier) {
    val palette = LocalPalette.current
    Column(modifier.fillMaxWidth().padding(32.dp), Arrangement.spacedBy(28.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Canvas(Modifier.size(148.dp).clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 26.dp)).peel({ 0.42f }, if (palette.isDark) Color(0xFF8FC9C1) else Color(0xFF8FC9C1))) {
            drawRect(if (palette.isDark) Color(0xFFF4F7F6) else Color(0xFF0C5A54))
        }
        Text(
            "Comparte una foto o un video desde tu galería, o elígelo aquí abajo.", Modifier.widthIn(max = 280.dp), color = palette.muted, textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Resume(project: Project, file: File, shared: Modifier, modifier: Modifier, onOpen: () -> Unit, onMenu: () -> Unit) {
    val palette = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().padding(bottom = 8.dp).pressable(source, 0.985f).clip(RoundedCornerShape(20.dp)).background(palette.surface)
            .combinedClickable(source, ripple(), onLongClickLabel = "Más opciones", onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onMenu() }, onClick = onOpen)
            .padding(12.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        StickerThumb(file, project.updatedAt, shared.size(116.dp).clip(RoundedCornerShape(10.dp)))
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Text("Seguir con este", style = Type.heading)
            val ago = DateUtils.getRelativeTimeSpanString(project.updatedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
            Text("${describe(project)}, ${if (System.currentTimeMillis() - project.updatedAt < 60_000) "ahora mismo" else ago.lowercase()}", style = Type.label, color = palette.muted)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(project: Project, file: File, shared: Modifier, modifier: Modifier, onOpen: () -> Unit, onMenu: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    val length = if (project.isAnimated) seconds(project.export?.takeIf { project.exportIsCurrent }?.durationMs ?: ((project.look.endUs - project.look.startUs) / 1000).toInt()) else null
    Box(
        modifier.aspectRatio(1f).pressable(source, 0.96f)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(describe(project), length, if (project.publications.isNotEmpty()) "añadido a Instagram" else null).joinToString(", ")
            }
            .combinedClickable(source, null, onLongClickLabel = "Más opciones", onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onMenu() }, onClick = onOpen),
    ) {
        StickerThumb(file, project.updatedAt, shared.fillMaxSize().clip(RoundedCornerShape(10.dp)))
        if (length != null) Text(
            length, style = Type.small.copy(fontFeatureSettings = "tnum"), color = Color.White,
            modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(7.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
        if (project.publications.isNotEmpty()) Icon(
            painterResource(R.drawable.ic_hecho), null,
            Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(7.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(3.dp).size(14.dp), tint = Color.White,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectMenu(project: Project, onDismiss: () -> Unit, onDuplicate: (Project) -> Unit, onDelete: (Project) -> Unit) {
    val palette = LocalPalette.current
    var confirming by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismiss, containerColor = palette.surface, contentColor = palette.ink) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(), Arrangement.spacedBy(8.dp)) {
            if (confirming) {
                Text("¿Eliminar esta creación?", style = Type.heading)
                Text(
                    if (project.publications.isEmpty()) "Se borrará del teléfono." else "Se borrará del teléfono. El sticker que ya está en Instagram no cambia.",
                    color = palette.muted, modifier = Modifier.padding(bottom = 8.dp),
                )
                QuietButton("Eliminar", Modifier.fillMaxWidth(), color = palette.danger, fill = palette.raised) { onDelete(project); onDismiss() }
                QuietButton("Cancelar", Modifier.fillMaxWidth(), onClick = onDismiss)
            } else {
                QuietButton("Duplicar", Modifier.fillMaxWidth(), fill = palette.raised) { onDuplicate(project); onDismiss() }
                QuietButton("Eliminar", Modifier.fillMaxWidth(), color = palette.danger, fill = palette.raised) { confirming = true }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSheet(username: String?, version: String, signingOut: Boolean, onDismiss: () -> Unit, onLogin: () -> Unit, onSignOut: () -> Unit) {
    val palette = LocalPalette.current
    ModalBottomSheet(onDismiss, containerColor = palette.surface, contentColor = palette.ink) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(), Arrangement.spacedBy(10.dp)) {
            Text(if (username != null) "@$username" else "Sin cuenta conectada", style = Type.title)
            Text(
                if (username != null) "La sesión está cifrada en este teléfono. Los stickers se añaden solo cuando lo confirmas."
                else "Puedes crear y guardar stickers sin cuenta. Solo hace falta para añadirlos a Instagram.",
                color = palette.muted,
            )
            Text(
                "IG Stickers $version es un cliente no oficial, ajeno a Instagram y a Meta.", style = Type.small, color = palette.muted,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            if (username != null) QuietButton(
                if (signingOut) "Cerrando sesión…" else "Cerrar sesión", Modifier.fillMaxWidth(), color = palette.danger, fill = palette.raised, enabled = !signingOut, onClick = onSignOut,
            ) else PrimaryButton("Iniciar sesión en Instagram", Modifier.fillMaxWidth(), onClick = onLogin)
        }
    }
}
