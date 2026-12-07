package dev.cardsigner.card

import java.security.cert.X509Certificate

/** Reading the card stopped before the PIN (as in Pluma). */
sealed class CardReadError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class CardMoved(cause: Throwable? = null) : CardReadError("Card moved away", cause)
    class WrongCan(cause: Throwable? = null) : CardReadError("Card number (CAN) not accepted", cause)
    class NotSupported(detail: String) : CardReadError(detail)
}

/** The card's answer to the signature PIN. */
sealed class PinError(message: String) : Exception(message) {
    /** Wrong; [triesLeft] tries left before the card locks it. */
    class Wrong(val triesLeft: Int) : PinError("Wrong PIN, $triesLeft tries left")
    /** Locked: the card's PUK unlocks it (at the issuer). */
    class Locked(val certificate: X509Certificate? = null) : PinError("PIN locked")
    /** The PIN was sent but no clear answer came back (the card moved): don't send it again blindly. */
    class Unsure : PinError("PIN sent, no clear answer")
}

/** The card has no signing key we can use (or a PIN in an encoding we don't send). */
class NoSigningKey(cause: Throwable? = null) : Exception("No signing key on this card", cause)

/** A retry of a request found a different card than its first signatures (nothing was sent). */
class OtherCard : Exception("Not the card of the first signatures")

/** A card's PINs the person can change: the one for signing, and the one for proving who they are. */
enum class CardPin { SIGNATURE, AUTHENTICATION }

/** Replace [which] PIN: [old] is its current PIN (a new card's from the letter), [new] the person's own. Both are wiped after use. */
class PinChange(val which: CardPin, val old: CharArray, val new: CharArray)

/** Changing [which] PIN stopped: [reason] is a [PinError] (wrong current PIN, locked, unsure), [NewPinRefused] or an IOException with the card's answer. */
class PinChangeFailed(val which: CardPin, val reason: Exception) : Exception("PIN change stopped: ${reason.message}", reason)

/** The card won't take the new PIN; [range] when it is the length (checked before anything is sent). */
class NewPinRefused(val range: IntRange? = null) : Exception("New PIN refused")
