package app.igstickers.ui

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.widget.ImageView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * La seña de identidad: una esquina levantada significa «todavía sin pegar» y, al terminar, se aplana.
 * [lift] es la parte del lado que está doblada.
 */
fun Modifier.peel(lift: () -> Float, back: Color): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        val d = size.minDimension * lift().coerceIn(0f, 0.6f)
        if (d < 1f) {
            drawContent()
            return@drawWithContent
        }
        val w = size.width
        val h = size.height
        val body = Path().apply {
            moveTo(0f, 0f); lineTo(w, 0f); lineTo(w, h - d); lineTo(w - d, h); lineTo(0f, h); close()
        }
        clipPath(body) { this@drawWithContent.drawContent() }
        // La hoja doblada tapa un triángulo de la imagen y proyecta una sombra corta sobre ella.
        val r = d * 0.22f
        val shadow = Path().apply { moveTo(w, h - d); lineTo(w - d * 1.12f, h - d * 1.12f); lineTo(w - d, h); close() }
        clipPath(body) {
            drawPath(shadow, Brush.linearGradient(listOf(Color.Black.copy(alpha = 0.28f), Color.Transparent), Offset(w - d * 0.5f, h - d * 0.5f), Offset(w - d * 1.1f, h - d * 1.1f)))
        }
        val fold = Path().apply {
            moveTo(w, h - d)
            lineTo(w - d + r, h - d)
            quadraticTo(w - d, h - d, w - d, h - d + r)
            lineTo(w - d, h)
            close()
        }
        drawPath(fold, Brush.linearGradient(listOf(back, androidx.compose.ui.graphics.lerp(back, Color.Black, 0.2f)), Offset(w - d, h - d), Offset(w - d * 0.4f, h - d * 0.4f)))
    }

/** Reproduce el archivo exportado, no la vista previa: es exactamente lo que se va a subir. */
@Composable
fun ExportedSticker(file: File, version: String, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    var drawable by remember { mutableStateOf<Drawable?>(null) }
    LaunchedEffect(version) {
        drawable = withContext(Dispatchers.IO) { runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) }.getOrNull() }
    }
    Box(modifier.drawBehind { checkerboard(palette.checkerA, palette.checkerB, 9.dp.toPx()) }) {
        AndroidView({ ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } }, Modifier.fillMaxSize()) { view ->
            if (view.drawable !== drawable) {
                view.setImageDrawable(drawable)
                (drawable as? AnimatedImageDrawable)?.apply {
                    repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    start()
                }
            }
        }
    }
}
