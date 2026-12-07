package dev.cardsigner.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.cardsigner.R

/** Palette from mocks/phase1.html. Pen-ink navy, cool paper, one action blue. */
object Pc {
    val Ink = Color(0xFF16243F)
    val Ink2 = Color(0xFF4A5872)
    val Ink3 = Color(0xFF7C879B)
    val Paper = Color(0xFFEEF1F4)
    val Surface = Color.White
    val Line = Color(0xFFDCE1E8)
    val Action = Color(0xFF2A57C0)
    val ActionSoft = Color(0xFFE6ECF8)
    val Ok = Color(0xFF1D7A57)
    val OkSoft = Color(0xFFE2F2EA)
    val OkInk = Color(0xFF145A40)
    val Warn = Color(0xFFA8650A)
    val WarnSoft = Color(0xFFFBEFD9)
    val WarnInk = Color(0xFF6E4206)
    val Bad = Color(0xFFB23A32)
    val BadSoft = Color(0xFFF8E3E1)
    val BadInk = Color(0xFF7E2620)
    val Ghost = Color(0xFFC9D2DE)
}

@OptIn(ExperimentalTextApi::class)
private fun atkinson(weight: Int) = Font(
    R.font.atkinson_next,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Atkinson = FontFamily(atkinson(400), atkinson(500), atkinson(600), atkinson(700))

/** Four sizes: title 21, body 15, small 13, tiny 11. Nav title 17, buttons 15 semibold. */
object Type {
    val Title = TextStyle(fontFamily = Atkinson, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 26.sp, color = Pc.Ink, letterSpacing = (-0.1).sp)
    val NavTitle = TextStyle(fontFamily = Atkinson, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp, color = Pc.Ink)
    val Body = TextStyle(fontFamily = Atkinson, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp, color = Pc.Ink2)
    val BodyStrong = Body.copy(fontWeight = FontWeight.SemiBold, color = Pc.Ink)
    val Small = TextStyle(fontFamily = Atkinson, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp, color = Pc.Ink2)
    val Tiny = TextStyle(fontFamily = Atkinson, fontWeight = FontWeight.Normal, fontSize = 11.sp, lineHeight = 14.sp, color = Pc.Ink3)
    val Button = TextStyle(fontFamily = Atkinson, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 18.sp)
    val Key = TextStyle(fontFamily = Atkinson, fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 26.sp, color = Pc.Ink)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Pc.Action, onPrimary = Color.White, background = Pc.Surface, surface = Pc.Surface,
            onSurface = Pc.Ink, onBackground = Pc.Ink, error = Pc.Bad, surfaceContainer = Pc.Surface,
        ),
        content = content,
    )
}
