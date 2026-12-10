package dev.cardsigner.card

import android.nfc.TagLostException
import android.nfc.tech.IsoDep
import java.io.IOException
import net.sf.scuba.smartcards.CardService
import net.sf.scuba.smartcards.CardServiceException
import net.sf.scuba.smartcards.CommandAPDU
import net.sf.scuba.smartcards.ResponseAPDU

/**
 * JMRTD's card connection over Android's NFC: each command APDU goes to the card with
 * [IsoDep.transceive], and its answer comes back as a [ResponseAPDU]. Card Signer's own, in place
 * of scuba-sc-android (one class, published without its source).
 */
class NfcCardService(private val isoDep: IsoDep) : CardService() {

    override fun open() {
        if (isoDep.isConnected) return
        try {
            isoDep.connect()
        } catch (e: IOException) {
            throw CardServiceException("Could not connect to the card", e)
        }
    }

    override fun isOpen(): Boolean = isoDep.isConnected

    override fun transmit(command: CommandAPDU): ResponseAPDU {
        val answer = try {
            isoDep.transceive(command.bytes)
        } catch (e: IOException) {
            throw CardServiceException("Transceive failed", e)
        }
        // Every answer ends in a two-byte status word.
        if (answer == null || answer.size < 2) throw CardServiceException("No status word from the card")
        return ResponseAPDU(answer)
    }

    override fun getATR(): ByteArray? = isoDep.historicalBytes ?: isoDep.hiLayerResponse

    override fun isExtendedAPDULengthSupported(): Boolean = isoDep.isExtendedLengthApduSupported

    override fun close() {
        runCatching { isoDep.close() }
    }

    /** The card left the field: Android says so, or the link is down after a failed exchange. */
    override fun isConnectionLost(e: Exception): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is TagLostException) return true
            if (t.message?.contains("Tag was lost", ignoreCase = true) == true) return true
            t = t.cause
        }
        return (e is IOException || e is CardServiceException) && !isoDep.isConnected
    }
}
