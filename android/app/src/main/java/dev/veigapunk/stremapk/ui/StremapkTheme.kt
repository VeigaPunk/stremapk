package dev.veigapunk.stremapk.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.veigapunk.stremapk.R

/** Native surfaces share the web theme: OLED black, cold white, Stremio purple, JetBrains Mono NL. */
object Stremapk {
    val Black = Color(0xFF000000)
    val ColdWhite = Color(0xFFE7EFF9)
    val Dim = Color(0xFF9AA7B8)
    val Accent = Color(0xFF7B5BF5)

    val Mono = FontFamily(
        Font(R.font.jetbrains_mono_nl_regular, FontWeight.Normal),
        Font(R.font.jetbrains_mono_nl_bold, FontWeight.Bold),
    )

    /** Small uppercase label used for headings in native screens. */
    val Caps = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        letterSpacing = 0.12.em,
    )
}

private val colors = darkColorScheme(
    primary = Stremapk.Accent,
    onPrimary = Stremapk.ColdWhite,
    background = Stremapk.Black,
    onBackground = Stremapk.ColdWhite,
    surface = Stremapk.Black,
    onSurface = Stremapk.ColdWhite,
)

private val typography = TextStyle(fontFamily = Stremapk.Mono, color = Stremapk.ColdWhite).let { base ->
    Typography(
        bodyLarge = base.copy(fontSize = 14.sp),
        bodyMedium = base.copy(fontSize = 13.sp),
        bodySmall = base.copy(fontSize = 11.sp),
        labelLarge = base.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
        titleMedium = base.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
    )
}

@Composable
fun StremapkTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = colors, typography = typography, content = content)

/** Pill-shaped text button; [primary] fills the outline with the accent. */
@Composable
fun PillButton(text: String, primary: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .border(
                BorderStroke(1.dp, if (primary) Stremapk.Accent else Stremapk.Dim.copy(alpha = 0.5f)),
                shape,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp),
    ) {
        Text(text = text, style = Stremapk.Caps, color = Stremapk.ColdWhite)
    }
}
