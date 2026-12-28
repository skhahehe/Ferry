package app.ferry.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.ferry.R
import app.ferry.settings.Prefs
import app.ferry.settings.ThemeChoice

/**
 * "Harbour at dusk" (dark) and "harbour at dawn" (light). Every colour is read through
 * these getters, so switching theme redraws everything. Each fill colour has a fixed
 * "on" colour that passes 4.5:1 in both themes.
 */
object Ferry {
    /** Set by [FerryTheme]. */
    var dark by mutableStateOf(true)
        internal set

    private fun pick(dark: Long, light: Long) = Color(if (this.dark) dark else light)

    val Ink get() = pick(0xFF04101A, 0xFFEEF5F6)

    /** Glass tint: stronger glass means a more opaque, frostier panel. */
    val GlassFill: Color
        get() {
            val a = 0.25f + 0.6f * Prefs.glassStrength
            return if (dark) Color(0xFF0A222C).copy(alpha = a) else Color.White.copy(alpha = 0.35f + 0.55f * Prefs.glassStrength)
        }
    val GlassSolid get() = pick(0xFF0F2731, 0xFFFFFFFF)
    val GlassStroke get() = pick(0x1FFFFFFF, 0x1A062530)
    val GlassHighlight get() = pick(0x24FFFFFF, 0xCCFFFFFF)
    val Hairline get() = pick(0x14FFFFFF, 0x14062530)
    /** Faint fill for tracks and secondary buttons. */
    val Veil get() = pick(0x1AFFFFFF, 0x10062530)
    val Scrim get() = Color(0x99000000)

    val Text get() = pick(0xFFFFFFFF, 0xFF062530)
    val TextSoft get() = pick(0xFFCFE0E5, 0xFF24434D)
    val TextMuted get() = pick(0xFFA9C1C9, 0xFF4E6A73)

    /** The selected chip in a segmented control, and the text on it. */
    val Chip get() = pick(0xFFFFFFFF, 0xFF062530)
    val OnChip get() = pick(0xFF14121F, 0xFFFFFFFF)

    /** Accent words: peach on dark, burnt orange on light (both pass 4.5:1). */
    val Peach get() = pick(0xFFFFC59A, 0xFFB4441A)
    val Foam get() = pick(0xFF7EF0DC, 0xFF0E8C77)
    val SandText get() = pick(0xFFFFE2B0, 0xFF7A5300)

    // Fills with their own "on" colours: the same in both themes.
    val Sunset = Color(0xFFFF8A4C)
    val OnSunset = Color(0xFF2A0E00)
    val SeaGreen = Color(0xFF3DDC97)
    val OnSeaGreen = Color(0xFF04241F)
    val HarbourBlue = Color(0xFF1F7FA8)
    val Sky = Color(0xFF2E9CCA)
    val Blue = Color(0xFF3B82F6)
    val Sand = Color(0xFFF2C94C)
    val OnSand = Color(0xFF2A1700)

    fun mix(a: Color, b: Color, t: Float) = lerp(a, b, t)
}

private fun bricolage(weight: Int) = Font(
    R.font.bricolage,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Bricolage = FontFamily(bricolage(400), bricolage(500), bricolage(600), bricolage(700), bricolage(800))

/** Text styles. Getters, so their colour follows the theme. */
object Type {
    private val base get() = TextStyle(fontFamily = Bricolage, color = Ferry.Text, fontFeatureSettings = "tnum")
    val Hero get() = base.copy(fontSize = 46.sp, lineHeight = 48.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em)
    val HeroXL get() = base.copy(fontSize = 64.sp, lineHeight = 64.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em)
    val Giant get() = base.copy(fontSize = 92.sp, lineHeight = 92.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.04).em)
    val Title get() = base.copy(fontSize = 30.sp, lineHeight = 33.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em)
    val Row get() = base.copy(fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold)
    val Body get() = base.copy(fontSize = 17.sp, lineHeight = 25.sp, color = Ferry.TextSoft)
    val BodyMuted get() = base.copy(fontSize = 16.sp, lineHeight = 23.sp, color = Ferry.TextMuted)
    val Caption get() = base.copy(fontSize = 14.sp, lineHeight = 19.sp, color = Ferry.TextMuted)
    val Section get() = base.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ferry.TextMuted)
    val Button get() = base.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    val Words get() = base.copy(fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.ExtraBold)
}

@Composable
fun isFerryDark(): Boolean = when (Prefs.theme) {
    ThemeChoice.AUTO -> isSystemInDarkTheme()
    ThemeChoice.DARK -> true
    ThemeChoice.LIGHT -> false
}

@Composable
fun FerryTheme(content: @Composable () -> Unit) {
    val dark = isFerryDark()
    SideEffect { Ferry.dark = dark }
    Ferry.dark = dark
    MaterialTheme(
        colorScheme = if (dark) {
            darkColorScheme(primary = Ferry.Sunset, onPrimary = Ferry.OnSunset, background = Ferry.Ink, surface = Ferry.GlassSolid, onSurface = Ferry.Text)
        } else {
            lightColorScheme(primary = Ferry.Sunset, onPrimary = Ferry.OnSunset, background = Ferry.Ink, surface = Ferry.GlassSolid, onSurface = Ferry.Text)
        },
        content = content,
    )
}
