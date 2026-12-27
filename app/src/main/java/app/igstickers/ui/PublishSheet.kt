package app.igstickers.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.igstickers.AppModel
import app.igstickers.data.ExportMeta
import app.igstickers.data.Look
import app.igstickers.data.Project
import app.igstickers.publish.PublishStatus

/** En qué punto está el camino hacia Instagram. */
sealed interface Phase {
    data class Encoding(val progress: Float) : Phase
    data object NeedsAccount : Phase
    data class Confirm(val username: String) : Phase
    data class Working(val status: PublishStatus) : Phase
    data object EncodingFailed : Phase
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PublishSheet(model: AppModel, project: Project, phase: Phase, username: String?, onLogin: () -> Unit, onOpenInstagram: () -> Unit) {
    val palette = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val done = phase is Phase.Working && phase.status is PublishStatus.Done
    val failed = phase is Phase.EncodingFailed || (phase is Phase.Working && phase.status is PublishStatus.Failed)

    val lift = remember { Animatable(if (done) 0f else 0.24f) }
    LaunchedEffect(done) {
        if (done && lift.value > 0f) {
            lift.animateTo(0f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow))
        } else if (!done) lift.snapTo(0.24f)
    }
    LaunchedEffect(done, failed) {
        if (done) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        if (failed) haptics.performHapticFeedback(HapticFeedbackType.Reject)
    }

    ModalBottomSheet(
        onDismissRequest = model::dismissPublish, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.surface, contentColor = palette.ink, scrimColor = Color.Black.copy(alpha = 0.55f),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            val export = project.export.takeIf { project.exportIsCurrent }
            Box(Modifier.size(196.dp).graphicsLayer { val s = 1f + lift.value * 0.05f; scaleX = s; scaleY = s }.peel({ lift.value }, if (palette.isDark) Color(0xFFDCE5E3) else Color(0xFFBFD6D2))) {
                if (export != null) ExportedSticker(model.exportFile(project), export.sha256, Modifier.size(196.dp))
                else StickerThumb(model.thumbFile(project), project.updatedAt, Modifier.size(196.dp))
            }
            AnimatedContent(
                phase, contentKey = { (it as? Phase.Working)?.status?.let { s -> if (s is PublishStatus.Failed) s else if (s.isRunning) "en curso" else s } ?: it::class },
                transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "estado",
            ) { current ->
                Column(
                    Modifier.fillMaxWidth().heightIn(min = 150.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (current) {
                        is Phase.Encoding -> Progress("Preparando el sticker", "Todo ocurre en el teléfono.", current.progress)
                        Phase.EncodingFailed -> Notice("No se pudo crear el sticker", "Prueba con otro tramo o vuelve a importar el archivo.") {
                            PrimaryButton("Volver al editor", Modifier.fillMaxWidth(), onClick = model::dismissPublish)
                        }
                        Phase.NeedsAccount -> Notice(
                            "Conecta tu cuenta",
                            "Inicias sesión en la página de Instagram. IG Stickers es un cliente no oficial, ajeno a Instagram y a Meta, y no guarda tu contraseña.",
                            measures(project, export),
                        ) { PrimaryButton("Iniciar sesión", Modifier.fillMaxWidth(), onClick = onLogin) }
                        is Phase.Confirm -> Notice("Todo listo", "Se guardará en Tus stickers de @${current.username}.", measures(project, export)) {
                            PrimaryButton("Añadir a Instagram", Modifier.fillMaxWidth(), onClick = model::confirmPublish)
                        }
                        is Phase.Working -> Working(model, project, export, current.status, username, onLogin, onOpenInstagram)
                    }
                }
            }
        }
    }
}

@Composable
private fun Working(
    model: AppModel, project: Project, export: ExportMeta?, status: PublishStatus, username: String?, onLogin: () -> Unit, onOpenInstagram: () -> Unit,
) {
    when (status) {
        PublishStatus.Uploading -> Progress("Subiendo", measures(project, export) ?: "", null)
        PublishStatus.Saving -> Progress("Guardando en Tus stickers", "Puedes cambiar de app; terminará igual.", null)
        PublishStatus.Checking -> Progress("Comprobando en Instagram", "Se revisa que esté en tu colección y cómo se ve.", null)
        PublishStatus.Done -> {
            val publication = project.publicationOf(export?.sha256)
            val served = publication?.served
            val name = publication?.account ?: username
            val text = when {
                served == null -> "Está guardado, pero aún no se ha podido comprobar cómo lo sirve Instagram."
                !project.isAnimated && served.matches -> "Instagram sirve la imagen como la dejaste."
                served.matches -> "Instagram lo sirve en movimiento: ${served.distinctFrames} fotogramas, ${seconds(served.durationMs)}."
                project.isAnimated && served.distinctFrames <= 1 -> "Instagram lo guardó, pero lo sirve sin movimiento."
                else -> "Instagram lo guardó, pero lo que sirve no coincide con lo que se subió."
            }
            Notice(if (name != null) "En Tus stickers de @$name" else "En Tus stickers", text) {
                PrimaryButton("Abrir Instagram", Modifier.fillMaxWidth(), onClick = onOpenInstagram)
                if (served == null) QuietButton("Volver a comprobar", Modifier.fillMaxWidth(), onClick = model::confirmPublish)
                else QuietButton("Crear otro", Modifier.fillMaxWidth(), onClick = model::finishAndGoHome)
            }
        }
        is PublishStatus.Failed -> Failure(model, project, export, status, onLogin, onOpenInstagram)
    }
}

@Composable
private fun Failure(
    model: AppModel, project: Project, export: ExportMeta?, failure: PublishStatus.Failed, onLogin: () -> Unit, onOpenInstagram: () -> Unit,
) {
    val retry: @Composable (String) -> Unit = { PrimaryButton(it, Modifier.fillMaxWidth(), onClick = model::confirmPublish) }
    when (failure.reason) {
        PublishStatus.Reason.OFFLINE -> Notice("Sin conexión", "No se ha añadido nada a Instagram. Tu creación queda en el historial para cuando vuelvas a tener red.") { retry("Reintentar") }
        PublishStatus.Reason.UNCERTAIN -> Notice(
            "Se cortó mientras se guardaba", "Puede que ya esté en tu colección. Al continuar se comprueba antes de volver a enviarlo, para no duplicarlo.",
        ) { retry("Comprobar y continuar") }
        PublishStatus.Reason.SESSION -> Notice("La sesión caducó", "Vuelve a entrar y el sticker seguirá aquí.") {
            PrimaryButton("Iniciar sesión", Modifier.fillMaxWidth(), onClick = onLogin)
        }
        PublishStatus.Reason.CHECK_REQUIRED -> Notice(
            "Instagram pide una comprobación", "Abre su app, completa el aviso y vuelve. Aquí no se intentará de nuevo hasta que lo pidas.", failure.detail,
        ) {
            PrimaryButton("Abrir Instagram", Modifier.fillMaxWidth(), onClick = onOpenInstagram)
            QuietButton("Reintentar", Modifier.fillMaxWidth(), onClick = model::confirmPublish)
        }
        PublishStatus.Reason.SLOW_DOWN -> Notice("Instagram pide una pausa", "Espera unos minutos antes de volver a intentarlo.", failure.detail) { retry("Reintentar") }
        PublishStatus.Reason.TOO_LARGE, PublishStatus.Reason.REJECTED -> Notice(
            if (failure.reason == PublishStatus.Reason.TOO_LARGE) "Instagram lo considera demasiado grande" else "Instagram rechazó el archivo",
            if (project.isAnimated) "Elige qué cambiar. Tu tramo se queda como está salvo que lo acortes tú." else "No se ha añadido nada.",
            listOfNotNull(measures(project, export), failure.detail.ifEmpty { null }).joinToString("\n"),
        ) {
            if (project.isAnimated) for ((label, change) in lighter(project.look)) {
                QuietButton(label, Modifier.fillMaxWidth(), fill = LocalPalette.current.raised) { model.adjustAndPrepare(change) }
            }
            QuietButton(if (project.isAnimated) "Acortar el tramo" else "Volver al editor", Modifier.fillMaxWidth(), fill = LocalPalette.current.raised, onClick = model::dismissPublish)
            QuietButton("Reintentar sin cambios", Modifier.fillMaxWidth(), onClick = model::confirmPublish)
        }
        PublishStatus.Reason.MISSING -> Notice(
            "Ya no aparece en Tus stickers", "Se añadió antes, pero no está entre los más recientes de tu colección. Si lo eliminaste en Instagram, puedes volver a añadirlo.",
        ) {
            PrimaryButton("Volver a añadirlo", Modifier.fillMaxWidth(), onClick = model::publishAgain)
            QuietButton("Dejarlo así", Modifier.fillMaxWidth(), onClick = model::dismissPublish)
        }
        PublishStatus.Reason.CHANGED -> Notice(
            "Instagram respondió algo inesperado", "Es probable que haya cambiado y haga falta actualizar IG Stickers. No se ha añadido nada y puedes seguir creando.",
            failure.detail,
        ) { retry("Reintentar") }
        PublishStatus.Reason.LOCAL -> Notice("Algo falló en el teléfono", "El sticker sigue guardado.", failure.detail) { retry("Reintentar") }
    }
}

/** Alternativas concretas, de la que menos se nota a la que más. */
private fun lighter(look: Look): List<Pair<String, (Look) -> Look>> = buildList {
    if (look.quality > 60) add("Comprimir un poco más" to { it.copy(quality = 60) })
    if (look.fps > 15.5f) add("Pasar de ${look.fps.toInt()} a 15 fotogramas por segundo" to { it.copy(fps = 15f) })
    else if (look.fps > 12.5f) add("Pasar de ${look.fps.toInt()} a 12 fotogramas por segundo" to { it.copy(fps = 12f) })
    if (look.quality in 41..60) add("Comprimir bastante más" to { it.copy(quality = 40) })
}

private fun measures(project: Project, export: ExportMeta?): String? = export?.let {
    val size = String.format(java.util.Locale.forLanguageTag("es"), if (it.sizeBytes < 1_000_000) "%.0f KB" else "%.1f MB", if (it.sizeBytes < 1_000_000) it.sizeBytes / 1e3 else it.sizeBytes / 1e6)
    if (project.isAnimated) "${seconds(it.durationMs)}, ${it.frames} fotogramas, $size" else "512 × 512, $size"
}

@Composable
private fun Progress(title: String, detail: String, progress: Float?) {
    val palette = LocalPalette.current
    Text(title, style = Type.heading, textAlign = TextAlign.Center)
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        if (progress != null) {
            val shown by animateFloatAsState(progress, label = "avance")
            LinearProgressIndicator({ shown }, Modifier.fillMaxWidth(0.7f), color = palette.accent, trackColor = palette.raised, drawStopIndicator = {})
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth(0.7f), color = palette.accent, trackColor = palette.raised)
        }
    }
    Text(detail, style = Type.label, color = palette.muted, textAlign = TextAlign.Center)
}

@Composable
private fun Notice(title: String, text: String, detail: String? = null, actions: @Composable () -> Unit) {
    val palette = LocalPalette.current
    Text(title, style = Type.heading, textAlign = TextAlign.Center)
    Text(text, color = palette.muted, textAlign = TextAlign.Center)
    if (!detail.isNullOrBlank()) Text(detail, style = Type.small, color = palette.muted, textAlign = TextAlign.Center)
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
}
