package io.ather.pro.ui.visuals

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import io.ather.pro.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ScooterStudio(
    modifier: Modifier,
    drawing: Int = R.drawable.scooter_450x_still_white,
    description: String? = null,
    welcome: Boolean = false,
    useScene: Boolean = true
) {
    val resources = LocalContext.current.resources
    val surface = MaterialTheme.colorScheme.surface
    val resource = if (surface.luminance() < .5f) R.drawable.scootkite_moon else R.drawable.scootkite_coast
    Box(modifier.clipToBounds().background(surface), contentAlignment = Alignment.Center) {
        if (useScene) key(resource) {
            val art by produceState<ImageBitmap?>(null, resource) {
                value = withContext(Dispatchers.IO) {
                    BitmapFactory.decodeResource(resources, resource)?.asImageBitmap()
                }
            }
            art?.let {
                Image(it, "Illustration of an electric scooter by the sea", Modifier.matchParentSize(),
                    contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
            }
        } else {
            CatalogueDrawing(drawing, description)
        }
        if (welcome) {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                0f to surface.copy(alpha = .8f), .24f to Color.Transparent, .9f to Color.Transparent, 1f to surface
            )))
        }
    }
}

@Composable
private fun CatalogueDrawing(drawing: Int, description: String?) {
    val paint = paint450X(drawing)
    val painter = if (paint == null) painterResource(drawing)
        else rememberVectorPainter(remember(paint) { scooter450X(paint) })
    Image(painter, description, Modifier.fillMaxWidth(.82f).fillMaxHeight(.74f))
}
