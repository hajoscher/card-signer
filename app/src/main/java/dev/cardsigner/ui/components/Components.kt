package dev.cardsigner.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.cardsigner.R
import dev.cardsigner.i18n.L
import dev.cardsigner.ui.theme.Pc
import dev.cardsigner.ui.theme.Type

/** A full screen: white or paper ground, system bar insets, 16 dp side margins. */
@Composable
fun ScreenColumn(
    background: Color = Pc.Surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(background)
            .systemBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
        content = content,
    )
}

@Composable
fun NavBar(
    title: String? = null,
    onBack: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconBtn(PIcons.Back, L.s(R.string.common_back), onBack)
        leading?.invoke()
        if (title != null) {
            Text(title, style = Type.NavTitle, modifier = Modifier.padding(start = if (onBack != null) 4.dp else 0.dp).weight(1f))
        } else {
            Spacer(Modifier.weight(1f))
        }
        actions()
    }
}

@Composable
fun BrandMark() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(PIcons.Feather, null, tint = Pc.Ink, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(7.dp))
        Text(L.appName, style = Type.NavTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
    }
}

@Composable
fun IconBtn(icon: ImageVector, label: String, onClick: () -> Unit, tint: Color = Pc.Ink) {
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = tint, modifier = Modifier.size(22.dp)) }
}

enum class BtnKind { Primary, Secondary, Text, Danger }

@Composable
fun PBtn(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: BtnKind = BtnKind.Primary,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    /** Less side padding, for three buttons in a row. */
    compact: Boolean = false,
) {
    val (bg, fg) = when (kind) {
        BtnKind.Primary -> Pc.Action to Color.White
        BtnKind.Secondary -> Pc.ActionSoft to Pc.Action
        BtnKind.Text -> Color.Transparent to Pc.Action
        BtnKind.Danger -> Color.Transparent to Pc.Bad
    }
    Row(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (enabled) bg else bg.copy(alpha = if (kind == BtnKind.Primary) 0.4f else bg.alpha))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact || kind == BtnKind.Text || kind == BtnKind.Danger) 8.dp else 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(if (compact) 6.dp else 8.dp))
        }
        Text(text, maxLines = 1, style = Type.Button, color = if (enabled) fg else fg.copy(alpha = 0.6f))
    }
}

@Composable
fun PinDots(filled: Int, error: Boolean, length: Int = 6) {
    Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 8.dp), horizontalArrangement = Arrangement.Center) {
        repeat(length) { i ->
            val on = i < filled
            val color = if (error) Pc.Bad else Pc.Ink
            Box(
                Modifier
                    .padding(horizontal = 7.dp)
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(if (on) color else Color.Transparent)
                    .border(1.5.dp, if (on) color else if (error) Pc.Bad else Pc.Ink3, CircleShape)
            )
        }
    }
}

@Composable
fun Hint(text: String, error: Boolean = false) {
    Text(
        text,
        style = Type.Small.copy(color = if (error) Pc.Bad else Pc.Ink3, textAlign = TextAlign.Center),
        modifier = Modifier.fillMaxWidth().height(36.dp),
    )
}

/** On-screen number pad: keys stay a predictable size (mock screen 2). */
@Composable
fun Keypad(
    onDigit: (Char) -> Unit,
    onDelete: () -> Unit,
    enabled: Boolean = true,
    keyHeight: Dp = 52.dp,
    leftLabel: String? = null,
    onLeft: () -> Unit = {},
    keyColor: Color = Pc.Paper,
) {
    val rows = listOf("123", "456", "789")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { d -> Key(Modifier.weight(1f), keyHeight, enabled, color = keyColor, onClick = { onDigit(d) }) { Text("$d", style = Type.Key) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (leftLabel != null) {
                Key(Modifier.weight(1f), keyHeight, true, flat = true, onClick = onLeft) {
                    Text(leftLabel, style = Type.Button.copy(fontSize = androidx.compose.ui.unit.TextUnit(14f, androidx.compose.ui.unit.TextUnitType.Sp)), color = Pc.Action)
                }
            } else Spacer(Modifier.weight(1f))
            Key(Modifier.weight(1f), keyHeight, enabled, color = keyColor, onClick = { onDigit('0') }) { Text("0", style = Type.Key) }
            Key(Modifier.weight(1f), keyHeight, enabled, flat = true, onClick = onDelete) {
                Icon(PIcons.DeleteKey, L.s(R.string.common_delete), tint = Pc.Action, modifier = Modifier.size(22.dp))
            }
        }
    }
}

@Composable
private fun Key(modifier: Modifier, height: Dp, enabled: Boolean, flat: Boolean = false, color: Color = Pc.Paper, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier
            .height(height)
            .clip(RoundedCornerShape(10.dp))
            .background(if (flat) Color.Transparent else color.copy(alpha = if (enabled) 1f else 0.5f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Six boxes for a code such as the card access number (mock screen 10). */
@Composable
fun CodeBoxes(value: String, length: Int = 6) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center) {
        repeat(length) { i ->
            val current = i == value.length
            Box(
                Modifier
                    .padding(horizontal = 4.dp)
                    .width(40.dp).height(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Pc.Surface)
                    .border(BorderStroke(1.5.dp, if (current) Pc.Action else Pc.Line), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) { Text(value.getOrNull(i)?.toString() ?: "", style = Type.Key) }
        }
    }
}

enum class Tone { Ok, Warn, Bad }

@Composable
fun Banner(tone: Tone, icon: ImageVector, text: AnnotatedString, modifier: Modifier = Modifier) {
    val (bg, fg) = when (tone) {
        Tone.Ok -> Pc.OkSoft to Pc.OkInk
        Tone.Warn -> Pc.WarnSoft to Pc.WarnInk
        Tone.Bad -> Pc.BadSoft to Pc.BadInk
    }
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Icon(icon, null, tint = fg, modifier = Modifier.padding(top = 1.dp).size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = Type.Small.copy(color = fg))
    }
}

@Composable
fun Chip(text: String, tone: Tone, icon: ImageVector? = null) {
    val (bg, fg) = when (tone) {
        Tone.Ok -> Pc.OkSoft to Pc.Ok
        Tone.Warn -> Pc.WarnSoft to Pc.Warn
        Tone.Bad -> Pc.BadSoft to Pc.Bad
    }
    Row(
        Modifier.clip(RoundedCornerShape(99.dp)).background(bg).padding(start = if (icon != null) 6.dp else 8.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = fg, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
        Text(text, style = Type.Small.copy(fontSize = androidx.compose.ui.unit.TextUnit(12f, androidx.compose.ui.unit.TextUnitType.Sp)), color = fg, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    }
}

/** Label / value rows in one bordered block (mock screens 9 and 12). */
@Composable
fun InfoRows(rows: List<Pair<String, @Composable () -> Unit>>) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Pc.Surface).border(1.dp, Pc.Line, RoundedCornerShape(12.dp))
    ) {
        rows.forEachIndexed { i, (label, value) ->
            if (i > 0) HorizontalDivider(color = Pc.Line, thickness = 1.dp)
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp)) {
                // The value takes at most 60% of the row: a long one (e.g. an authority's name) wraps instead of squeezing the label.
                val maxValue = maxWidth * 0.6f
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = Type.Small.copy(fontSize = androidx.compose.ui.unit.TextUnit(14f, androidx.compose.ui.unit.TextUnitType.Sp)), modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.widthIn(max = maxValue), contentAlignment = Alignment.CenterEnd) { value() }
                }
            }
        }
    }
}

@Composable
fun ValueText(text: String) {
    Text(text, style = Type.Body.copy(color = Pc.Ink, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, fontSize = androidx.compose.ui.unit.TextUnit(14f, androidx.compose.ui.unit.TextUnitType.Sp), textAlign = TextAlign.End))
}

@Composable
fun CenteredMessage(icon: ImageVector, iconTint: Color, iconSize: Dp, title: String, body: String, topSpace: Dp = 70.dp) {
    Column(Modifier.fillMaxWidth().padding(top = topSpace), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = iconTint, modifier = Modifier.size(iconSize))
        Spacer(Modifier.height(18.dp))
        Text(title, style = Type.Title.copy(textAlign = TextAlign.Center))
        Spacer(Modifier.height(6.dp))
        Text(body, style = Type.Body.copy(textAlign = TextAlign.Center), modifier = Modifier.widthIn(max = 340.dp))
    }
}
