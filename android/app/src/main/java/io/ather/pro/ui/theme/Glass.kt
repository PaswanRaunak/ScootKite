package io.ather.pro.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp

internal val darkGlass: Boolean
    @Composable get() = MaterialTheme.colorScheme.background.luminance() < .5f

/** A stationary light field. Only the controls and content move over it. */
@Composable
fun Modifier.glassBackdrop(): Modifier {
    val dark = darkGlass
    return background(MaterialTheme.colorScheme.background).drawWithCache {
        val radius = size.width.coerceAtMost(size.height)
        fun pool(light: Long, night: Long, x: Float, y: Float, scale: Float) =
            Brush.radialGradient(
                listOf(Color(if (dark) night else light), Color.Transparent),
                Offset(size.width * x, size.height * y), radius * scale
            )
        val light = pool(0xFFCEE9DC, 0xFF153C32, .96f, -.08f, 1.02f)
        val reflection = pool(0xFFE1E9DE, 0xFF202927, .04f, .57f, .64f)
        onDrawBehind {
            drawRect(light)
            drawRect(reflection)
        }
    }
}

@Composable
internal fun Modifier.glassRim(shape: Shape): Modifier {
    val white = Color.White
    val edge = if (darkGlass) .27f else .94f
    return border(1.dp, Brush.linearGradient(
        0f to white.copy(alpha = edge),
        .30f to white.copy(alpha = edge * .32f),
        .67f to white.copy(alpha = edge * .12f),
        1f to white.copy(alpha = edge * .84f)
    ), shape)
}

@Composable
fun Modifier.themeGlassSurface(shape: Shape): Modifier {
    val glass = if (darkGlass) listOf(Color(0xED2C3532), Color(0xE81E2422), Color(0xF0191E1D))
        else listOf(Color(0xEFFFFFFF), Color(0xC9FFFFFF), Color(0xEAF9FCFA))
    return clip(shape).background(Brush.linearGradient(glass)).glassRim(shape)
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    content: @Composable BoxScope.() -> Unit
) {
    val shade = Color(0xFF162B23).copy(alpha = if (darkGlass) .54f else .14f)
    Box(modifier.shadow(7.dp, shape, clip = false, ambientColor = shade, spotColor = shade)
        .themeGlassSurface(shape), content = content)
}
