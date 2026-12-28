package app.ferry.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Same "harbour at dusk" palette as the Android app. */
object Ferry {
    val Ink = Color(0xFF04101A)
    val GlassFill = Color(0x990A222C)
    val GlassStroke = Color(0x1FFFFFFF)
    val GlassHighlight = Color(0x24FFFFFF)
    val Hairline = Color(0x14FFFFFF)
    val Text = Color.White
    val TextSoft = Color(0xFFCFE0E5)
    val TextMuted = Color(0xFFA9C1C9)
    val Sunset = Color(0xFFFF8A4C)
    val OnSunset = Color(0xFF2A0E00)
    val Peach = Color(0xFFFFC59A)
    val SeaGreen = Color(0xFF3DDC97)
    val OnSeaGreen = Color(0xFF04241F)
    val HarbourBlue = Color(0xFF1F7FA8)
    val Sky = Color(0xFF2E9CCA)
    val Sand = Color(0xFFF2C94C)
    val OnSand = Color(0xFF2A1700)
    val Foam = Color(0xFF7EF0DC)
}

private val fontBytes: ByteArray? by lazy {
    Ferry::class.java.getResourceAsStream("/font/bricolage.ttf")?.use { it.readBytes() }
}

private fun bricolage(weight: Int) = Font(
    identity = "Bricolage-$weight",
    getData = { fontBytes ?: ByteArray(0) },
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Bricolage: FontFamily by lazy {
    if (fontBytes == null) FontFamily.Default else FontFamily(bricolage(400), bricolage(500), bricolage(600), bricolage(700), bricolage(800))
}

object Type {
    private val base get() = TextStyle(fontFamily = Bricolage, color = Ferry.Text, fontFeatureSettings = "tnum")
    val Hero get() = base.copy(fontSize = 44.sp, lineHeight = 46.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em)
    val Title get() = base.copy(fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em)
    val Row get() = base.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val Body get() = base.copy(fontSize = 16.sp, lineHeight = 24.sp, color = Ferry.TextSoft)
    val Muted get() = base.copy(fontSize = 15.sp, lineHeight = 22.sp, color = Ferry.TextMuted)
    val Caption get() = base.copy(fontSize = 13.sp, lineHeight = 18.sp, color = Ferry.TextMuted)
    val Section get() = base.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ferry.TextMuted)
    val Button get() = base.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    val Big get() = base.copy(fontSize = 64.sp, lineHeight = 64.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.04).em)
}

@Composable
fun FerryTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(primary = Ferry.Sunset, onPrimary = Ferry.OnSunset, background = Ferry.Ink, surface = Color(0xFF0F2731)),
        content = content,
    )
}
