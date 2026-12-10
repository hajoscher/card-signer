package dev.cardsigner.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cardsigner.BuildConfig
import dev.cardsigner.R
import dev.cardsigner.Recent
import dev.cardsigner.Settings
import dev.cardsigner.Stage
import dev.cardsigner.Stage.Problem.Kind
import dev.cardsigner.card.SignStep
import dev.cardsigner.i18n.L
import dev.cardsigner.ui.components.Banner
import dev.cardsigner.ui.components.BtnKind
import dev.cardsigner.ui.components.CenteredMessage
import dev.cardsigner.ui.components.Chip
import dev.cardsigner.ui.components.CodeBoxes
import dev.cardsigner.ui.components.Hint
import dev.cardsigner.ui.components.IconBtn
import dev.cardsigner.ui.components.InfoRows
import dev.cardsigner.ui.components.Keypad
import dev.cardsigner.ui.components.NavBar
import dev.cardsigner.ui.components.PBtn
import dev.cardsigner.ui.components.PIcons
import dev.cardsigner.ui.components.PinDots
import dev.cardsigner.ui.components.ScreenColumn
import dev.cardsigner.ui.components.Tone
import dev.cardsigner.ui.components.ValueText
import dev.cardsigner.ui.theme.Pc
import dev.cardsigner.ui.theme.Type
import java.text.DateFormat
import java.util.Date

/** What the screens can ask for; the activity and the flow do it. */
class Actions(
    val scan: () -> Unit,
    /** F1: the phone's file picker for a PDF. */
    val pickPdf: () -> Unit,
    val settings: () -> Unit,
    val pinSetting: () -> Unit,
    val licences: () -> Unit,
    val licence: (String) -> Unit,
    val back: () -> Unit,
    val close: () -> Unit,
    val accept: () -> Unit,
    val decline: () -> Unit,
    val can: (String) -> Unit,
    val pin: (CharArray) -> Unit,
    val tapAgain: () -> Unit,
    val retryConnect: () -> Unit,
    val turnOnBluetooth: () -> Unit,
    val appSettings: () -> Unit,
    val setPinOnce: (Boolean) -> Unit,
    val clearRecent: () -> Unit,
    val pinChange: () -> Unit,
    val changeChosen: (dev.cardsigner.card.CardPin, Boolean) -> Unit,
    val changeEntered: (CharArray) -> Unit,
    val changeAgain: () -> Unit,
)

@Composable
internal fun StepOf(n: Int, total: Int = 3) = Text(L.s(R.string.sign_step_of, n, total), style = Type.Small.copy(color = Pc.Ink3), modifier = Modifier.padding(end = 8.dp))

/** In the bar from the PIN to the end of a demo (DM2–DM4), in place of the step. */
@Composable
internal fun DemoChip() = Box(Modifier.padding(end = 8.dp)) { Chip(L.s(R.string.demo), Tone.Warn) }

internal fun bold(head: String, rest: String) = buildAnnotatedString {
    pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold)); append(head); pop()
    if (rest.isNotEmpty()) { append(" "); append(rest) }
}

// ── S1 ──

@Composable
fun HomeScreen(recent: List<Recent>, a: Actions) = ScreenColumn {
    NavBar(L.appName) { IconBtn(PIcons.Settings, L.s(R.string.home_settings), a.settings) }
    // F1. Signing for a computer is in the dev build only: the phone can't show what a computer's hashes are of.
    PdfPhoneCard(Modifier.align(Alignment.CenterHorizontally).padding(top = 18.dp, bottom = 14.dp))
    Text(L.s(R.string.home_title), style = Type.Title.copy(fontSize = 18.sp, textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth())
    Text(L.s(R.string.home_pdf_body), style = Type.Small.copy(textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp))
    Spacer(Modifier.height(12.dp))
    PBtn(L.s(R.string.home_sign_pdf), a.pickPdf, Modifier.fillMaxWidth(), icon = PIcons.Sign)
    if (BuildConfig.COMPUTER_LINK) PBtn(L.s(R.string.home_scan), a.scan, Modifier.fillMaxWidth().padding(top = 8.dp), kind = BtnKind.Secondary, icon = PIcons.Scan)
    if (recent.isNotEmpty()) {
        Section(L.s(R.string.home_recent))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Pc.Surface).border(1.dp, Pc.Line, RoundedCornerShape(12.dp))) {
            recent.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(color = Pc.Line)
                Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(Pc.OkSoft), contentAlignment = Alignment.Center) {
                        Icon(PIcons.Sign, null, tint = Pc.Ok, modifier = Modifier.size(18.dp))
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(r.title, style = Type.BodyStrong.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val line = when {
                            r.onPhone -> L.s(if (r.demo) R.string.home_recent_phone_demo else R.string.home_recent_phone)
                            else -> L.p(if (r.demo) R.plurals.home_recent_line_demo else R.plurals.home_recent_line, r.signatures, r.computer)
                        }
                        Text(line, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(DateFormat.getDateInstance(DateFormat.SHORT).format(Date(r.time)), style = Type.Tiny)
                }
            }
        }
    }
    Spacer(Modifier.weight(1f))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(PIcons.Offline, null, tint = Pc.Ink3, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(L.s(R.string.home_no_internet), style = Type.Tiny)
    }
}

@Composable
internal fun Section(text: String) =
    Text(text, style = Type.Small.copy(color = Pc.Ink, fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(start = 2.dp, top = 16.dp, bottom = 6.dp))

/** F1's picture: a PDF with a stamp, an arrow, the phone with the card. */
@Composable
private fun PdfPhoneCard(modifier: Modifier) = Canvas(modifier.size(190.dp, 100.dp)) {
    val u = size.width / 210f
    fun r(x: Float, y: Float, w: Float, h: Float, c: Color, rad: Float = 0f) = drawRoundRect(c, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(rad * u))
    r(14f, 10f, 68f, 88f, Color.White, 4f)
    drawRoundRect(Pc.Ink, Offset(14 * u, 10 * u), Size(68 * u, 88 * u), CornerRadius(4 * u), style = Stroke(2.5f * u))
    r(24f, 22f, 36f, 5f, Color(0xFFAEB8C6), 2f)
    r(24f, 34f, 48f, 3.5f, Color(0xFFD5DBE4), 1.7f); r(24f, 42f, 48f, 3.5f, Color(0xFFD5DBE4), 1.7f); r(24f, 50f, 40f, 3.5f, Color(0xFFD5DBE4), 1.7f)
    r(40f, 72f, 34f, 14f, Pc.ActionSoft, 2f)
    drawRoundRect(Pc.Action, Offset(40 * u, 72 * u), Size(34 * u, 14 * u), CornerRadius(2 * u), style = Stroke(1.8f * u))
    r(138f, 8f, 52f, 96f, Pc.Ink, 9f)
    rotate(-8f, Offset(163 * u, 74 * u)) {
        r(128f, 52f, 70f, 44f, Pc.Paper, 5f)
        drawRoundRect(Pc.Action, Offset(128 * u, 52 * u), Size(70 * u, 44 * u), CornerRadius(5 * u), style = Stroke(2f * u))
    }
    drawLine(Pc.Action, Offset(96 * u, 52 * u), Offset(118 * u, 52 * u), 2.4f * u, StrokeCap.Round)
    drawLine(Pc.Action, Offset(110 * u, 44 * u), Offset(118 * u, 52 * u), 2.4f * u, StrokeCap.Round)
    drawLine(Pc.Action, Offset(110 * u, 60 * u), Offset(118 * u, 52 * u), 2.4f * u, StrokeCap.Round)
}

/** The mock's laptop with a code, the phone and the card. */
@Suppress("unused") // for "Sign for a computer" (dev build), not shown on Home for now
@Composable
private fun LaptopPhoneCard(modifier: Modifier) = Canvas(modifier.size(210.dp, 110.dp)) {
    val u = size.width / 210f
    fun r(x: Float, y: Float, w: Float, h: Float, c: Color, rad: Float = 0f) = drawRoundRect(c, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(rad * u))
    r(6f, 18f, 104f, 66f, Color(0xFFE4E8EE), 6f)
    drawRoundRect(Pc.Ink, Offset(6 * u, 18 * u), Size(104 * u, 66 * u), CornerRadius(6 * u), style = Stroke(2.5f * u))
    r(0f, 86f, 116f, 8f, Pc.Ink, 3f)
    r(38f, 34f, 40f, 40f, Color.White, 3f)
    r(44f, 40f, 10f, 10f, Pc.Ink); r(62f, 40f, 10f, 10f, Pc.Ink); r(44f, 58f, 10f, 10f, Pc.Ink); r(62f, 60f, 5f, 5f, Pc.Ink)
    r(138f, 8f, 52f, 96f, Pc.Ink, 9f)
    r(128f, 56f, 70f, 44f, Pc.Paper, 5f)
    drawRoundRect(Pc.Action, Offset(128 * u, 56 * u), Size(70 * u, 44 * u), CornerRadius(5 * u), style = Stroke(2f * u))
    // Waves from the phone towards the laptop, between the two.
    drawArc(Pc.Action, 140f, 80f, false, Offset(124 * u, 50 * u), Size(14 * u, 22 * u), style = Stroke(2.2f * u, cap = StrokeCap.Round))
    drawArc(Pc.Action, 140f, 80f, false, Offset(116 * u, 42 * u), Size(24 * u, 38 * u), style = Stroke(2.2f * u, cap = StrokeCap.Round))
}

// ── Connecting and S4 ──

@Composable
private fun Who(computer: String, connected: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Pc.ActionSoft), contentAlignment = Alignment.Center) {
            Icon(PIcons.Laptop, null, tint = Pc.Action, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.padding(start = 12.dp)) {
            Text(computer, style = Type.BodyStrong)
            Text(L.s(if (connected) R.string.sign_connected else R.string.sign_connecting), style = Type.Small.copy(color = if (connected) Pc.Ok else Pc.Ink3))
        }
    }
}

@Composable
fun ConnectingScreen(s: Stage.Connecting, a: Actions) = ScreenColumn {
    NavBar(L.s(R.string.sign_title), onBack = a.close)
    Who(s.computer, connected = false)
}

@Composable
fun RequestScreen(s: Stage.Request, a: Actions) = ScreenColumn {
    NavBar(L.s(R.string.sign_title), leading = { IconBtn(PIcons.Cross, L.s(R.string.sign_decline), a.decline) })
    Who(s.computer, connected = true)
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(Pc.Paper).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PagePicture()
        Column(Modifier.padding(start = 12.dp)) {
            Text(s.r.title, style = Type.BodyStrong)
            Text(
                if (s.r.pages > 0) L.p(R.plurals.sign_pages, s.r.pages, s.r.origin) else L.s(R.string.sign_from, s.r.origin),
                style = Type.Small,
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    InfoRows(listOf(
        L.s(R.string.sign_signatures) to { ValueText("${s.r.signatures}") },
        L.s(R.string.sign_with) to { ValueText(L.s(R.string.sign_with_card)) },
    ))
    Banner(Tone.Warn, PIcons.Info, androidx.compose.ui.text.AnnotatedString(L.s(R.string.sign_check_on_computer)), Modifier.padding(top = 12.dp))
    Spacer(Modifier.weight(1f))
    PBtn(L.s(R.string.sign_with_my_card), a.accept, Modifier.fillMaxWidth())
    PBtn(L.s(R.string.sign_decline), a.decline, Modifier.fillMaxWidth().padding(top = 4.dp), kind = BtnKind.Text)
}

@Composable
private fun PagePicture() = Canvas(Modifier.size(44.dp, 58.dp)) {
    val u = size.width / 44f
    drawRoundRect(Color.White, cornerRadius = CornerRadius(3 * u))
    drawRoundRect(Pc.Line, cornerRadius = CornerRadius(3 * u), style = Stroke(1f * u))
    listOf(8f to 0.6f, 14f to 0.85f, 19f to 0.85f, 24f to 0.6f, 29f to 0.85f).forEach { (y, w) ->
        drawRoundRect(Pc.Ghost, Offset(6 * u, y * u), Size(32 * w * u, 2.5f * u), CornerRadius(1 * u))
    }
    drawRoundRect(Pc.Action, Offset(20 * u, 42 * u), Size(18 * u, 9 * u), CornerRadius(2 * u), style = Stroke(1.2f * u))
}

// ── CAN, PIN (S5, S5b) ──

@Composable
fun CanScreen(s: Stage.Can, a: Actions) = CanEntry(s, s.wrong, L.s(if (s.pdf) R.string.pdf_title else R.string.sign_title), 1, 3, a, hint = L.s(R.string.can_demo))

/** The card number, when signing (S5) and when changing a PIN (P1's step 2). [key]: a new screen clears the boxes. */
@Composable
internal fun CanEntry(key: Any, wrong: Boolean, navTitle: String, step: Int, steps: Int, a: Actions, hint: String = "") = ScreenColumn {
    var can by remember(key) { mutableStateOf("") }
    NavBar(navTitle, onBack = a.back) { StepOf(step, steps) }
    Text(L.s(R.string.can_title), style = Type.Title.copy(fontSize = 18.sp), modifier = Modifier.padding(top = 6.dp))
    Spacer(Modifier.height(4.dp))
    Text(L.s(R.string.can_body), style = Type.Small)
    CodeBoxes(can)
    // Always the same height: an error doesn't move the keypad.
    Hint(if (wrong) L.s(R.string.can_wrong) else hint, error = wrong)
    Spacer(Modifier.weight(1f))
    Keypad(
        keyHeight = 48.dp,
        onDigit = { d ->
            if (can.length < 6) can += d
            if (can.length == 6) { a.can(can); can = "" }
        },
        onDelete = { can = can.dropLast(1) },
    )
}

@Composable
fun PinScreen(s: Stage.Pin, a: Actions) = ScreenColumn {
    var pin by remember(s) { mutableStateOf("") }
    NavBar(L.s(if (s.pdf) R.string.pdf_title else R.string.sign_title), onBack = a.back) { if (s.demo) DemoChip() else StepOf(2) }
    Text(L.s(R.string.pin_title), style = Type.Title.copy(fontSize = 18.sp), modifier = Modifier.padding(top = 6.dp))
    Spacer(Modifier.height(4.dp))
    Text(L.s(R.string.pin_body), style = Type.Small)
    val which = when {
        s.once -> L.s(R.string.pin_once_for_n, s.total - s.alreadySigned)
        s.total > 1 -> L.s(R.string.pin_for_n, s.index + 1, s.total)
        else -> ""
    }
    Text(which, style = Type.Small.copy(color = Pc.Ink, fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(top = 4.dp))
    PinDots(pin.length, error = false, length = maxOf(6, pin.length))
    when {
        s.unsure -> Banner(Tone.Warn, PIcons.Alert, bold(L.s(R.string.pin_unsure_title), L.s(R.string.pin_unsure_body)))
        s.triesLeft != null -> Banner(
            if (s.triesLeft <= 1) Tone.Bad else Tone.Warn, PIcons.Alert,
            bold(L.s(R.string.pin_wrong_title), if (s.triesLeft == 1) L.s(R.string.pin_try_left) else L.s(R.string.pin_tries_left, s.triesLeft)),
        )
        s.alreadySigned > 0 && s.index == s.alreadySigned -> Hint(L.s(R.string.pin_resume, s.alreadySigned))
        else -> Hint(L.s(if (s.demo) R.string.pin_demo else R.string.pin_hint))
    }
    Spacer(Modifier.weight(1f))
    fun done() { if (pin.length >= 6) { a.pin(pin.toCharArray()); pin = "" } }
    Keypad(
        keyHeight = 48.dp,
        onDigit = { d -> if (pin.length < 8) pin += d; if (pin.length == 8) done() },
        onDelete = { pin = pin.dropLast(1) },
        leftLabel = if (pin.length >= 6) L.s(R.string.common_continue) else null,
        onLeft = ::done,
    )
}

// ── S6 ──

@Composable
fun TapScreen(s: Stage.Tap, a: Actions) = ScreenColumn {
    NavBar(L.s(if (s.pdf != null) R.string.pdf_title else R.string.sign_title), onBack = if (s.busy) null else a.back) { if (s.demo) DemoChip() else StepOf(3) }
    if (s.demo) PhoneAndKey(Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp))
    else PhoneAndCard(Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp))
    Text(L.s(if (s.demo) R.string.tap_demo_title else R.string.tap_title), style = Type.Title.copy(fontSize = 18.sp, textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
    Text(L.s(if (s.demo) R.string.tap_demo_body else if (s.total > 1) R.string.tap_body_n else R.string.tap_body_one), style = Type.Body.copy(textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp))
    val found = s.step != null || s.certificateSent
    StepLine(L.s(if (s.demo) R.string.tap_demo_ready else R.string.tap_found), done = found, now = !found)
    if (s.pdf != null) {
        // F5: one signature, made and checked on this phone.
        val pinOk = s.step == SignStep.PIN_OK || s.step == SignStep.SIGNED
        StepLine(L.s(R.string.tap_pin_ok), done = pinOk, now = found && !pinOk)
        StepLine(L.s(R.string.tap_signing, s.pdf), done = s.step == SignStep.SIGNED, now = pinOk && s.step != SignStep.SIGNED)
        Spacer(Modifier.weight(1f))
        return@ScreenColumn
    }
    StepLine(L.s(R.string.tap_certificate), done = s.certificateSent, now = found && !s.certificateSent)
    for (i in 0 until s.total) {
        val done = i < s.current || (i == s.current && s.step == SignStep.SIGNED)
        StepLine(L.s(R.string.tap_signature_n, i + 1, s.total), done = done, now = s.certificateSent && !done && i == s.current)
    }
    Spacer(Modifier.weight(1f))
}

@Composable
internal fun StepLine(text: String, done: Boolean, now: Boolean) {
    Row(Modifier.padding(vertical = 5.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(20.dp).clip(CircleShape)
                .background(if (done) Pc.Ok else Color.Transparent)
                .border(1.5.dp, if (done) Pc.Ok else if (now) Pc.Action else Pc.Line, CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (done) Icon(PIcons.Check, null, tint = Color.White, modifier = Modifier.size(12.dp)) }
        Spacer(Modifier.width(10.dp))
        Text(text, style = if (now) Type.BodyStrong.copy(fontSize = 14.sp) else Type.Body.copy(fontSize = 14.sp, color = if (done) Pc.Ink2 else Pc.Ink3))
    }
}

/** Pluma's picture: the card against the middle of the phone's back. */
@Composable
internal fun PhoneAndCard(modifier: Modifier) = Box(modifier.size(150.dp, 150.dp)) {
    Canvas(Modifier.size(150.dp, 150.dp)) {
        val u = size.width / 220f
        drawRoundRect(Pc.Ink, Offset(55 * u, 0f), Size(110 * u, 210 * u), CornerRadius(16 * u))
        drawRoundRect(Color(0xFF2C3D5E), Offset(70 * u, 14 * u), Size(26 * u, 40 * u), CornerRadius(8 * u))
        drawArc(Pc.Action, -40f, 80f, false, Offset(180 * u, 76 * u), Size(24 * u, 40 * u), style = Stroke(3f * u, cap = StrokeCap.Round))
        drawArc(Pc.Action, -40f, 80f, false, Offset(184 * u, 62 * u), Size(36 * u, 68 * u), style = Stroke(3f * u, cap = StrokeCap.Round))
        drawRoundRect(Pc.Paper, Offset(38 * u, 72 * u), Size(150 * u, 94 * u), CornerRadius(8 * u))
        drawRoundRect(Pc.Action, Offset(38 * u, 72 * u), Size(150 * u, 94 * u), CornerRadius(8 * u), style = Stroke(2.dp.toPx()))
        drawRoundRect(Pc.Ghost, Offset(50 * u, 88 * u), Size(34 * u, 42 * u), CornerRadius(3 * u))
        listOf(90f to 70f, 104f to 80f, 118f to 50f).forEach { (y, w) -> drawRoundRect(Pc.Ghost, Offset(94 * u, y * u), Size(w * u, 6 * u), CornerRadius(3 * u)) }
    }
}

/** DM3: the phone with the demo key where the card would be, in the demo's amber. */
@Composable
private fun PhoneAndKey(modifier: Modifier) = Canvas(modifier.size(150.dp, 150.dp)) {
    val u = size.width / 220f
    val amber = Color(0xFFE0A040)
    val line = Stroke(7f * u, cap = StrokeCap.Round)
    drawRoundRect(Pc.Ink, Offset(55 * u, 0f), Size(110 * u, 210 * u), CornerRadius(16 * u))
    drawCircle(amber, 17 * u, Offset(92 * u, 102 * u), style = line)
    drawLine(amber, Offset(109 * u, 102 * u), Offset(143 * u, 102 * u), 7f * u, StrokeCap.Round)
    drawLine(amber, Offset(131 * u, 102 * u), Offset(131 * u, 115 * u), 7f * u, StrokeCap.Round)
    drawLine(amber, Offset(143 * u, 102 * u), Offset(143 * u, 111 * u), 7f * u, StrokeCap.Round)
}

// ── S7 ──

@Composable
fun DoneScreen(s: Stage.Done, a: Actions) = ScreenColumn {
    NavBar(L.s(R.string.done_title), leading = { IconBtn(PIcons.Cross, L.s(R.string.common_close), a.close) }) { if (s.demo) DemoChip() }
    if (s.demo) Banner(Tone.Warn, PIcons.Info, bold(L.s(R.string.done_demo_title), L.s(R.string.done_demo_body)), Modifier.padding(top = 6.dp, bottom = 10.dp))
    else Banner(Tone.Ok, PIcons.Check, bold(L.s(R.string.common_done) + ".", L.p(R.plurals.done_banner, s.count, s.computer)), Modifier.padding(top = 6.dp, bottom = 10.dp))
    InfoRows(listOf(
        L.s(R.string.done_document) to { ValueText(s.title) },
        L.s(R.string.done_signatures) to { ValueText(L.s(if (s.demo) R.string.done_demo else if (s.qualified) R.string.done_qualified else R.string.done_advanced, s.count)) },
        L.s(R.string.done_issuer) to { ValueText(s.issuer) },
    ))
    Text(L.s(R.string.done_closed), style = Type.Small, modifier = Modifier.padding(start = 2.dp, top = 10.dp))
    Spacer(Modifier.weight(1f))
    PBtn(L.s(R.string.common_done), a.close, Modifier.fillMaxWidth())
}

// ── S8–S11, card problems ──

@Composable
internal fun Message(icon: ImageVector, tint: Color, title: String, body: String, a: Actions, navTitle: String = L.s(R.string.sign_title), buttons: @Composable () -> Unit) = ScreenColumn {
    NavBar(navTitle, onBack = a.back)
    CenteredMessage(icon, tint, 52.dp, title, body)
    Spacer(Modifier.weight(1f))
    buttons()
}

@Composable
fun BluetoothOffScreen(a: Actions) = Message(PIcons.Bluetooth, Pc.Ink3, L.s(R.string.bt_off_title), L.s(R.string.bt_off_body), a) {
    PBtn(L.s(R.string.bt_turn_on), a.turnOnBluetooth, Modifier.fillMaxWidth())
}

@Composable
fun BluetoothDeniedScreen(a: Actions) = Message(PIcons.Bluetooth, Pc.Ink3, L.s(R.string.perm_bt), L.s(R.string.bt_denied_body), a) {
    PBtn(L.s(R.string.scan_phone_settings), a.appSettings, Modifier.fillMaxWidth())
}

@Composable
fun NotFoundScreen(a: Actions) = Message(PIcons.Laptop, Pc.Warn, L.s(R.string.not_found_title), L.s(R.string.not_found_body), a) {
    PBtn(L.s(R.string.common_try_again), a.retryConnect, Modifier.fillMaxWidth())
    PBtn(L.s(R.string.scan_new_code), a.scan, Modifier.fillMaxWidth().padding(top = 4.dp), kind = BtnKind.Text)
}

@Composable
fun ProblemScreen(s: Stage.Problem, a: Actions) {
    val (icon, tint) = when (s.kind) {
        Kind.MOVED, Kind.OTHER_CARD -> PIcons.Nfc to Pc.Bad
        Kind.WRONG_COMPUTER -> PIcons.Shield to Pc.Bad
        Kind.LOCKED -> PIcons.Lock to Pc.Bad
        else -> PIcons.Alert to Pc.Bad
    }
    val (title, body) = when (s.kind) {
        Kind.LOST -> L.s(R.string.lost_title) to if (s.signed == 0) L.s(R.string.lost_body_none) else L.s(R.string.lost_body_some, s.signed, s.total)
        Kind.WRONG_COMPUTER -> L.s(R.string.wrong_computer_title) to L.s(R.string.wrong_computer_body)
        Kind.STOPPED -> L.s(R.string.stopped_title) to L.s(R.string.stopped_body, s.code ?: "?")
        Kind.MOVED -> L.s(R.string.moved_title) to L.s(R.string.moved_body)
        Kind.NO_KEY -> L.s(R.string.no_key_title) to L.s(R.string.no_key_body)
        Kind.OTHER_CARD -> L.s(R.string.other_card_title) to L.s(R.string.other_card_body)
        Kind.LOCKED -> L.s(R.string.locked_title) to L.s(R.string.locked_body)
        Kind.BAD_SIGNATURE -> L.s(R.string.pdf_bad_signature_title) to L.s(R.string.pdf_bad_signature_body)
        Kind.NOT_SAVED -> L.s(R.string.pdf_not_saved_title) to L.s(R.string.pdf_not_saved_body)
        Kind.OTHER -> L.s(R.string.other_title) to L.s(if (s.pdf) R.string.pdf_other_body else R.string.other_body)
    }
    Message(icon, tint, title, body, a, navTitle = L.s(if (s.pdf) R.string.pdf_title else R.string.sign_title)) {
        when (s.kind) {
            Kind.MOVED, Kind.OTHER_CARD -> {
                PBtn(L.s(R.string.common_try_again), a.tapAgain, Modifier.fillMaxWidth())
                PBtn(L.s(R.string.common_close), a.close, Modifier.fillMaxWidth().padding(top = 4.dp), kind = BtnKind.Text)
            }
            Kind.WRONG_COMPUTER -> PBtn(L.s(R.string.scan_new_code), a.scan, Modifier.fillMaxWidth())
            else -> PBtn(L.s(R.string.common_close), a.close, Modifier.fillMaxWidth())
        }
    }
}

// ── S12, S13 ──

@Composable
fun SettingsScreen(settings: Settings, recentCount: Int, a: Actions) = ScreenColumn(background = Pc.Paper) {
    NavBar(L.s(R.string.settings_title), onBack = a.back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Section(L.s(R.string.settings_uses))
        Card {
            Perm(PIcons.Nfc, R.string.perm_nfc, R.string.perm_nfc_body)
            HorizontalDivider(color = Pc.Line)
            if (BuildConfig.COMPUTER_LINK) {
                Perm(PIcons.Bluetooth, R.string.perm_bt, R.string.perm_bt_body)
                HorizontalDivider(color = Pc.Line)
                Perm(PIcons.Scan, R.string.perm_camera, R.string.perm_camera_body)
                HorizontalDivider(color = Pc.Line)
            }
            Perm(PIcons.Offline, R.string.perm_no_internet, R.string.perm_no_internet_body)
        }
        Text(L.s(R.string.settings_pdf_source), style = Type.Small, modifier = Modifier.padding(start = 2.dp, top = 8.dp, end = 2.dp))
        // C2: one PIN for several signatures only matters when a computer asks for several (dev build).
        if (BuildConfig.COMPUTER_LINK) {
            Section(L.s(R.string.settings_signing))
            Card {
                Row1(L.s(R.string.settings_pin), L.s(if (settings.pinOnce) R.string.pin_mode_once else R.string.pin_mode_each) + " ›", onClick = a.pinSetting)
            }
        }
        Section(L.s(R.string.settings_card))
        Card {
            Row1(L.s(R.string.settings_change_pin), "›", onClick = a.pinChange)
        }
        Section(L.s(R.string.settings_phone))
        Card {
            Row1(L.s(R.string.settings_recent), L.s(R.string.settings_clear), action = recentCount > 0, onClick = if (recentCount > 0) a.clearRecent else null)
            HorizontalDivider(color = Pc.Line)
            Row1(L.s(R.string.settings_licence), "EUPL-1.2 ›", onClick = a.licences)
        }
    }
}

@Composable
internal fun Card(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Pc.Surface).border(1.dp, Pc.Line, RoundedCornerShape(12.dp))) { content() }

@Composable
private fun Perm(icon: ImageVector, title: Int, body: Int) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
        Icon(icon, null, tint = Pc.Ink, modifier = Modifier.padding(top = 2.dp).size(18.dp))
        Column(Modifier.padding(start = 12.dp)) {
            Text(L.s(title), style = Type.BodyStrong.copy(fontSize = 14.sp))
            Text(L.s(body), style = Type.Small)
        }
    }
}

@Composable
internal fun Row1(label: String, value: String, action: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Type.Small.copy(fontSize = 14.sp), modifier = Modifier.weight(1f))
        Text(value, style = Type.BodyStrong.copy(fontSize = 14.sp, color = if (action) Pc.Action else if (onClick == null) Pc.Ink3 else Pc.Ink))
    }
}

@Composable
fun PinSettingScreen(once: Boolean, a: Actions) = ScreenColumn(background = Pc.Paper) {
    NavBar(L.s(R.string.settings_pin), onBack = a.back)
    Text(L.s(R.string.pin_mode_intro), style = Type.Small, modifier = Modifier.padding(start = 2.dp, top = 4.dp, bottom = 10.dp))
    Card {
        Choice(L.s(R.string.pin_mode_each), L.s(R.string.pin_mode_each_body), selected = !once) { a.setPinOnce(false) }
        HorizontalDivider(color = Pc.Line, modifier = Modifier.padding(horizontal = 12.dp))
        Choice(L.s(R.string.pin_mode_once), L.s(R.string.pin_mode_once_body), selected = once) { a.setPinOnce(true) }
    }
    Text(L.s(R.string.pin_mode_footer), style = Type.Small, modifier = Modifier.padding(start = 2.dp, top = 12.dp))
}

@Composable
internal fun Choice(title: String, body: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.RadioButton, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Box(
            Modifier.padding(top = 1.dp).size(20.dp).clip(CircleShape)
                .border(2.dp, if (selected) Pc.Action else Pc.Ink3, CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(Pc.Action)) }
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = Type.BodyStrong)
            Text(body, style = Type.Small, modifier = Modifier.padding(top = 2.dp))
        }
    }
}
