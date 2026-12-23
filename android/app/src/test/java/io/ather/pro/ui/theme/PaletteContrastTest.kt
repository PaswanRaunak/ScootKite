package io.ather.pro.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteContrastTest {
    private fun checkText(role: String, text: Color, background: Color) {
        val a = text.luminance()
        val b = background.luminance()
        val ratio = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
        assertTrue("$role contrast was $ratio", ratio >= 4.5f)
    }

    @Test fun lightMode() = checkPalette(false)
    @Test fun darkMode() = checkPalette(true)

    private fun checkPalette(dark: Boolean) {
        with(materialColorScheme(dark)) {
            checkText("Page", onBackground, background)
            checkText("Card", onSurface, surface)
            checkText("Caption", onSurfaceVariant, surfaceVariant)
            checkText("Selected tab and action", onPrimary, primary)
            checkText("Bluetooth", onPrimaryContainer, primaryContainer)
            checkText("Secondary", onSecondary, secondary)
            checkText("Locate", onSecondaryContainer, secondaryContainer)
            checkText("Warning", onTertiaryContainer, tertiaryContainer)
            checkText("Error", onErrorContainer, errorContainer)
            for (base in listOf(background, surface, surfaceContainer)) {
                checkText("Action link", primary, base)
                checkText("Supporting text", onSurfaceVariant, base)
                checkText("Status", secondary, base)
                checkText("Field error", error, base)
            }
        }
    }
}
