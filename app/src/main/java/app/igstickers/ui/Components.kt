package app.igstickers.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Cede un poco bajo el dedo. Con muelle, para que soltar a mitad no dé un salto. */
@Composable
fun Modifier.pressable(source: MutableInteractionSource, amount: Float = 0.97f): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) amount else 1f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium), label = "pulsación",
    )
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val palette = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (enabled) palette.ink else palette.raised, label = "fondo")
    val content by animateColorAsState(if (enabled) palette.background else palette.muted, label = "texto")
    Box(
        modifier.pressable(source).heightIn(min = 56.dp).clip(RoundedCornerShape(18.dp)).background(fill)
            .clickable(source, ripple(color = content), enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Type.button, color = content, textAlign = TextAlign.Center)
    }
}

@Composable
fun QuietButton(
    text: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.ink,
    fill: Color = Color.Transparent, enabled: Boolean = true, onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.pressable(source).heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(fill)
            .clickable(source, ripple(color = color), enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Type.button, color = if (enabled) color else LocalPalette.current.muted, textAlign = TextAlign.Center)
    }
}

@Composable
fun RoundIconButton(
    @DrawableRes icon: Int, description: String, modifier: Modifier = Modifier, size: Dp = 48.dp,
    fill: Color = Color.Transparent, tint: Color = LocalPalette.current.ink, enabled: Boolean = true, onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val alpha by animateFloatAsState(if (enabled) 1f else 0.32f, label = "disponible")
    Box(
        modifier.pressable(source, 0.92f).defaultMinSize(size, size).clip(CircleShape).background(fill)
            .clickable(source, ripple(color = tint), enabled = enabled, onClickLabel = description, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), description, Modifier.size(24.dp).graphicsLayer { this.alpha = alpha }, tint = tint)
    }
}

/** Selector de una opción entre pocas. El color propio marca siempre lo elegido. */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    val palette = LocalPalette.current
    Row(
        modifier.selectableGroup().clip(RoundedCornerShape(14.dp)).background(palette.surface).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for ((value, label) in options) Segment(label, value == selected) { onSelect(value) }
    }
}

@Composable
private fun RowScope.Segment(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalPalette.current
    val fill by animateColorAsState(if (selected) palette.raised else palette.raised.copy(alpha = 0f), label = "fondo")
    val ink by animateColorAsState(if (selected) palette.ink else palette.muted, label = "texto")
    Box(
        Modifier.weight(1f).heightIn(min = 42.dp).clip(RoundedCornerShape(11.dp)).background(fill)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Type.label, color = ink, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
