package io.github.mobilutils.ntp_dig_ping_more.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class SemanticColorsContrastTest {

    private fun contrastRatio(foreground: Color, background: Color): Float {
        val l1 = foreground.luminance()
        val l2 = background.luminance()
        return (max(l1, l2) + 0.05f) / (min(l1, l2) + 0.05f)
    }

    @Test
    fun lightSemanticColorsMeetWcagAa() {
        val scheme = lightColorScheme(
            primary = Purple40,
            secondary = PurpleGrey40,
            tertiary = Pink40,
        )
        val backgrounds = listOf(
            "surface" to scheme.surface,
            "secondaryContainer" to scheme.secondaryContainer,
            "surfaceVariant" to scheme.surfaceVariant,
            "white" to Color.White,
        )
        val foregrounds = listOf(
            "success" to LightSemanticColors.success,
            "warning" to LightSemanticColors.warning,
            "info" to LightSemanticColors.info,
            "error" to scheme.error,
        )
        for ((fgName, fg) in foregrounds) {
            for ((bgName, bg) in backgrounds) {
                val ratio = contrastRatio(fg, bg)
                assertTrue("Light $fgName on $bgName contrast $ratio < 4.5", ratio >= 4.5f)
            }
        }
        val containerPairs = listOf(
            "onSuccessContainer on successContainer" to (LightSemanticColors.onSuccessContainer to LightSemanticColors.successContainer),
            "success on successContainer" to (LightSemanticColors.success to LightSemanticColors.successContainer),
            "onWarningContainer on warningContainer" to (LightSemanticColors.onWarningContainer to LightSemanticColors.warningContainer),
            "warning on warningContainer" to (LightSemanticColors.warning to LightSemanticColors.warningContainer),
        )
        for ((label, pair) in containerPairs) {
            val ratio = contrastRatio(pair.first, pair.second)
            assertTrue("Light $label contrast $ratio < 4.5", ratio >= 4.5f)
        }
    }

    @Test
    fun darkSemanticColorsMeetWcagAa() {
        val scheme = darkColorScheme(
            primary = Purple80,
            secondary = PurpleGrey80,
            tertiary = Pink80,
        )
        val backgrounds = listOf(
            "surface" to scheme.surface,
            "secondaryContainer" to scheme.secondaryContainer,
            "surfaceVariant" to scheme.surfaceVariant,
            "black" to Color.Black,
        )
        val foregrounds = listOf(
            "success" to DarkSemanticColors.success,
            "warning" to DarkSemanticColors.warning,
            "info" to DarkSemanticColors.info,
            "error" to scheme.error,
        )
        for ((fgName, fg) in foregrounds) {
            for ((bgName, bg) in backgrounds) {
                val ratio = contrastRatio(fg, bg)
                assertTrue("Dark $fgName on $bgName contrast $ratio < 4.5", ratio >= 4.5f)
            }
        }
        val containerPairs = listOf(
            "onSuccessContainer on successContainer" to (DarkSemanticColors.onSuccessContainer to DarkSemanticColors.successContainer),
            "success on successContainer" to (DarkSemanticColors.success to DarkSemanticColors.successContainer),
            "onWarningContainer on warningContainer" to (DarkSemanticColors.onWarningContainer to DarkSemanticColors.warningContainer),
            "warning on warningContainer" to (DarkSemanticColors.warning to DarkSemanticColors.warningContainer),
        )
        for ((label, pair) in containerPairs) {
            val ratio = contrastRatio(pair.first, pair.second)
            assertTrue("Dark $label contrast $ratio < 4.5", ratio >= 4.5f)
        }
    }
}
