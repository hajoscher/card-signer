package dev.cardsigner.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cardsigner.PinRules
import dev.cardsigner.R
import dev.cardsigner.Stage
import dev.cardsigner.Stage.ChangeEntry.Kind as Entry
import dev.cardsigner.Stage.ChangeProblem.Kind
import dev.cardsigner.card.CardPin
import dev.cardsigner.i18n.L
import dev.cardsigner.ui.components.BtnKind
import dev.cardsigner.ui.components.Hint
import dev.cardsigner.ui.components.Keypad
import dev.cardsigner.ui.components.NavBar
import dev.cardsigner.ui.components.PBtn
import dev.cardsigner.ui.components.PIcons
import dev.cardsigner.ui.components.PinDots
import dev.cardsigner.ui.components.ScreenColumn
import dev.cardsigner.ui.theme.Pc
import dev.cardsigner.ui.theme.Type

// Changing a PIN, mocks P1–P7: five steps (which PIN, card number, the PIN now, the new PIN twice, the card).

private const val STEPS = 5
private val title @Composable get() = L.s(R.string.change_title)

/** P1. */
@Composable
fun ChangeChooseScreen(s: Stage.ChangeChoose, a: Actions) = ScreenColumn(background = Pc.Paper) {
    var which by remember(s) { mutableStateOf(s.which) }
    var letter by remember(s) { mutableStateOf(s.fromLetter) }
    NavBar(title, onBack = a.back) { StepOf(1, STEPS) }
    Section(L.s(R.string.change_which))
    Card {
        Choice(L.s(R.string.change_sig), L.s(R.string.change_sig_body), selected = which == CardPin.SIGNATURE) { which = CardPin.SIGNATURE }
        HorizontalDivider(color = Pc.Line, modifier = Modifier.padding(horizontal = 12.dp))
        Choice(L.s(R.string.change_login), L.s(R.string.change_login_body), selected = which == CardPin.AUTHENTICATION) { which = CardPin.AUTHENTICATION }
    }
    Section(L.s(R.string.change_now))
    Card {
        Choice(L.s(R.string.change_letter), L.s(R.string.change_letter_body), selected = letter) { letter = true }
        HorizontalDivider(color = Pc.Line, modifier = Modifier.padding(horizontal = 12.dp))
        Choice(L.s(R.string.change_own), L.s(R.string.change_own_body), selected = !letter) { letter = false }
    }
    Spacer(Modifier.weight(1f))
    PBtn(L.s(R.string.common_continue), { a.changeChosen(which, letter) }, Modifier.fillMaxWidth())
}

/** Step 2. */
@Composable
fun ChangeCanScreen(s: Stage.ChangeCan, a: Actions) = CanEntry(s, s.wrong, title, 2, STEPS, a)

/** P2–P4. */
@Composable
fun ChangeEntryScreen(s: Stage.ChangeEntry, a: Actions) = ScreenColumn {
    var pin by remember(s) { mutableStateOf("") }
    val sig = s.which == CardPin.SIGNATURE
    val range = if (s.kind == Entry.OLD) PinRules.CURRENT_RANGE else s.range
    NavBar(title, onBack = a.back) { StepOf(if (s.kind == Entry.OLD) 3 else 4, STEPS) }
    val (head, body) = when (s.kind) {
        Entry.OLD -> if (s.fromLetter) L.s(R.string.change_old_letter_title) to L.s(if (sig) R.string.change_old_letter_sig else R.string.change_old_letter_login)
            else L.s(if (sig) R.string.change_old_own_sig else R.string.change_old_own_login) to L.s(R.string.change_old_own_body)
        Entry.NEW -> L.s(if (sig) R.string.change_new_sig else R.string.change_new_login) to L.s(R.string.change_new_body, s.range.first, s.range.last)
        Entry.AGAIN -> L.s(R.string.change_again_title) to L.s(R.string.change_again_body)
    }
    Text(head, style = Type.Title.copy(fontSize = 18.sp), modifier = Modifier.padding(top = 6.dp))
    Spacer(Modifier.height(4.dp))
    Text(body, style = Type.Small)
    PinDots(pin.length, error = false, length = maxOf(range.first, pin.length))
    // One line, always there: a message doesn't move the keypad.
    when {
        s.mismatch -> Hint(L.s(R.string.change_mismatch), error = true)
        s.tooEasy -> Hint(L.s(R.string.change_too_easy), error = true)
        s.outOfRange -> Hint(L.s(R.string.change_out_of_range, s.range.first, s.range.last), error = true)
        s.refused -> Hint(L.s(R.string.change_refused), error = true)
        s.kind == Entry.AGAIN -> Hint("")
        else -> Hint(L.s(R.string.pin_hint))
    }
    Spacer(Modifier.weight(1f))
    fun done() { if (pin.length >= range.first) { a.changeEntered(pin.toCharArray()); pin = "" } }
    Keypad(
        keyHeight = 48.dp,
        onDigit = { d -> if (pin.length < range.last) pin += d; if (pin.length == range.last) done() },
        onDelete = { pin = pin.dropLast(1) },
        leftLabel = if (pin.length >= range.first) L.s(R.string.common_continue) else null,
        onLeft = ::done,
    )
}

/** Step 5, as S6. */
@Composable
fun ChangeTapScreen(s: Stage.ChangeTap, a: Actions) = ScreenColumn {
    NavBar(title, onBack = if (s.busy) null else a.back) { StepOf(5, STEPS) }
    PhoneAndCard(Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp))
    Text(L.s(R.string.tap_title), style = Type.Title.copy(fontSize = 18.sp, textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
    Text(L.s(R.string.change_tap_body), style = Type.Body.copy(textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp))
    StepLine(L.s(R.string.tap_found), done = s.found, now = !s.found)
    StepLine(L.s(R.string.change_tap_changed), done = false, now = s.found)
    Spacer(Modifier.weight(1f))
}

/** P5. */
@Composable
fun ChangeDoneScreen(s: Stage.ChangeDone, a: Actions) = Message(
    PIcons.Check, Pc.Ok, L.s(R.string.change_done_title),
    L.s(if (s.which == CardPin.SIGNATURE) R.string.change_done_sig else R.string.change_done_login) + "\n" + L.s(R.string.change_done_body),
    a, navTitle = title,
) { PBtn(L.s(R.string.common_done), a.back, Modifier.fillMaxWidth()) }

/** P6, P7 and the card's other answers. */
@Composable
fun ChangeProblemScreen(s: Stage.ChangeProblem, a: Actions) {
    val sig = s.which == CardPin.SIGNATURE
    val (icon, tint) = when (s.kind) {
        Kind.LOCKED -> PIcons.Lock to Pc.Bad
        Kind.MOVED -> PIcons.Nfc to Pc.Bad
        Kind.UNSURE -> PIcons.Alert to Pc.Warn
        else -> PIcons.Alert to Pc.Bad
    }
    val (head, body) = when (s.kind) {
        Kind.WRONG -> L.s(R.string.change_wrong_title) to
            L.s(if (s.fromLetter) R.string.change_wrong_letter else R.string.change_wrong_own) + "\n" +
            L.p(R.plurals.change_tries_left, s.triesLeft, s.triesLeft) + "\n\n" +
            L.s(if (s.fromLetter) R.string.change_check_letter else R.string.change_check_own)
        Kind.LOCKED -> L.s(if (sig) R.string.change_locked_sig else R.string.change_locked_login) to L.s(R.string.change_locked_body)
        Kind.UNSURE -> L.s(R.string.change_unsure_title) to L.s(R.string.change_unsure_body)
        Kind.MOVED -> L.s(R.string.moved_title) to L.s(R.string.change_moved_body)
        Kind.NO_KEY -> L.s(R.string.change_no_key_title) to L.s(R.string.change_no_key_body)
        Kind.OTHER -> L.s(R.string.change_wrong_title) to L.s(R.string.change_other_body, s.sw?.let { " ($it)" } ?: "")
    }
    Message(icon, tint, head, body, a, navTitle = title) {
        when (s.kind) {
            Kind.WRONG, Kind.MOVED -> {
                PBtn(L.s(R.string.common_try_again), a.changeAgain, Modifier.fillMaxWidth())
                PBtn(L.s(R.string.common_close), a.back, Modifier.fillMaxWidth().padding(top = 4.dp), kind = BtnKind.Text)
            }
            Kind.UNSURE -> PBtn(L.s(R.string.common_done), a.back, Modifier.fillMaxWidth())
            else -> PBtn(L.s(R.string.common_close), a.back, Modifier.fillMaxWidth())
        }
    }
}
