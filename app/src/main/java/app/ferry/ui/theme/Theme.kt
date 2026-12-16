package app.ferry.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.ferry.R

/** "Harbour at dusk". Each colour has a fixed "on" colour that passes 4.5:1. */
object Ferry {
    val Ink = Color(0xFF04101A)
    val GlassFill = Color(0x800A222C)
    val GlassSolid = Color(0xFF0F2731)
    val GlassStroke = Color(0x1FFFFFFF)
    val GlassHighlight = Color(0x24FFFFFF)
    val Hairline = Color(0x14FFFFFF)

    val Text = Color(0xFFFFFFFF)
    val TextSoft = Color(0xFFCFE0E5)
    val TextMuted = Color(0xFFA9C1C9)

    val Sunset = Color(0xFFFF8A4C)
    val OnSunset = Color(0xFF2A0E00)
    val Peach = Color(0xFFFFC59A)
    val SeaGreen = Color(0xFF3DDC97)
    val OnSeaGreen = Color(0xFF04241F)
    val HarbourBlue = Color(0xFF1F7FA8)
    val Sky = Color(0xFF2E9CCA)
    val Blue = Color(0xFF3B82F6)
    val Sand = Color(0xFFF2C94C)
    val OnSand = Color(0xFF2A1700)
    val Foam = Color(0xFF7EF0DC)
}

private fun bricolage(weight: Int) = Font(
    R.font.bricolage,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Bricolage = FontFamily(bricolage(400), bricolage(500), bricolage(600), bricolage(700), bricolage(800))

object Type {
    private val base = TextStyle(fontFamily = Bricolage, color = Ferry.Text, fontFeatureSettings = "tnum")
    val Hero = base.copy(fontSize = 46.sp, lineHeight = 48.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em)
    val HeroXL = base.copy(fontSize = 64.sp, lineHeight = 64.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em)
    val Giant = base.copy(fontSize = 92.sp, lineHeight = 92.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.04).em)
    val Title = base.copy(fontSize = 30.sp, lineHeight = 33.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em)
    val Row = base.copy(fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold)
    val Body = base.copy(fontSize = 17.sp, lineHeight = 25.sp, color = Ferry.TextSoft)
    val BodyMuted = base.copy(fontSize = 16.sp, lineHeight = 23.sp, color = Ferry.TextMuted)
    val Caption = base.copy(fontSize = 14.sp, lineHeight = 19.sp, color = Ferry.TextMuted)
    val Section = base.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ferry.TextMuted)
    val Button = base.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    val Words = base.copy(fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.ExtraBold)
}

@Composable
fun FerryTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Ferry.Sunset,
            onPrimary = Ferry.OnSunset,
            background = Ferry.Ink,
            surface = Ferry.GlassSolid,
            onSurface = Ferry.Text,
        ),
        content = content,
    )
}
