package dev.cardsigner

/** Checks on a new PIN before anything goes to the card (as in Pluma). */
object PinRules {
    /** Lengths for a new PIN until the card says otherwise. */
    val DEFAULT_RANGE = 6..8
    /** A current PIN: a new card's from the letter has 4 digits. */
    val CURRENT_RANGE = 4..8

    /** All one digit, or a run up or down (123456, 987654). */
    fun tooEasy(pin: CharArray): Boolean {
        if (pin.size < 2) return false
        val steps = (1 until pin.size).map { pin[it] - pin[it - 1] }.toSet()
        return steps == setOf(0) || steps == setOf(1) || steps == setOf(-1)
    }
}
