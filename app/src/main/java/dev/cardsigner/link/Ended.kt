package dev.cardsigner.link

/** How a session ended, for the screens (S7–S11). */
sealed interface Ended {
    data class Done(val signed: Int) : Ended
    data object Declined : Ended
    /** The computer stopped, with one of [Protocol.ERRORS]. */
    data class Stopped(val code: String) : Ended
    /** This phone stopped: a card problem or a refused message ([code] as sent to the computer). */
    data class Failed(val code: String) : Ended
    /** The Bluetooth link went before the end; [signed] signatures had been sent. */
    data class Lost(val reason: String, val signed: Int) : Ended
}
