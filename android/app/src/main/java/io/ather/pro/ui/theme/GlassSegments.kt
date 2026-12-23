package io.ather.pro.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.ather.pro.ui.motion.Motion
import io.ather.pro.ui.motion.rememberPressScale

/** Mutually exclusive choices. A custom slider value can leave all presets unselected. */
@Composable
internal fun <T> GlassSegments(
    options: List<T>,
    value: T,
    label: (T) -> String,
    onSelect: (T) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val selected = options.indexOf(value)
    val position by animateFloatAsState(selected.coerceAtLeast(0).toFloat(), Motion.standard(), label = "Selection")
    BoxWithConstraints(Modifier.fillMaxWidth().clip(CircleShape)
        .background(colors.onSurface.copy(alpha = .075f)).padding(3.dp)) {
        val density = LocalDensity.current
        val labelStyle = MaterialTheme.typography.bodySmall
        val measurer = rememberTextMeasurer()
        val textWidth = options.maxOf { measurer.measure(label(it), labelStyle.copy(fontWeight = FontWeight.Bold)).size.width }
        val minWidth = with(density) { textWidth.toDp() + 12.dp }
        val width = maxOf(maxWidth / options.size, minWidth, 44.dp)
        val height = maxOf(48.dp, (24 * density.fontScale + 12).dp)
        val scroll = rememberScrollState()
        val viewport = maxWidth
        LaunchedEffect(selected, width, viewport) {
            if (selected >= 0 && width * options.size > viewport) {
                val target = with(density) { (width * (selected + .5f) - viewport / 2).roundToPx() }
                scroll.scrollTo(target.coerceAtLeast(0))
            }
        }
        Box(Modifier.horizontalScroll(scroll)) {
            if (selected >= 0) {
                Box(Modifier.offset(x = width * position).width(width).height(height)
                    .shadow(3.dp, CircleShape)
                    .background(colors.primary)
                    .glassRim(CircleShape))
            }
            Row(Modifier.selectableGroup()) {
                options.forEach { choice ->
                    val active = value == choice
                    val (press, scale) = rememberPressScale()
                    Box(Modifier.width(width).height(height).then(scale)
                        .selectable(active, interactionSource = press, indication = null,
                            role = Role.RadioButton, onClick = { onSelect(choice) }),
                        contentAlignment = Alignment.Center) {
                        Text(label(choice), style = labelStyle,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) colors.onPrimary else colors.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }
    }
}
