package dev.cardsigner.link

import android.content.Context
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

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

/**
 * One session with a computer: the Bluetooth peripheral, the protocol (PhoneSession) and what
 * the screens and the card need. Screens get [Events]; the card's thread calls [sendCertificate],
 * [nextHash], [sendSignature] and [finish] from inside the card session.
 */
class Conversation(context: Context, qrText: String, private val appName: String, private val events: Events) {

    interface Events {
        fun onConnected(computer: String)
        /** Screen S4. */
        fun onRequest(request: FromComputer.Request)
        fun onEnded(how: Ended)
    }

    private val session = PhoneSession(PhoneHandshake(qrText))
    val computerName: String get() = session.handshake.qr.name
    private val hashes = LinkedBlockingQueue<Any>()
    @Volatile private var ended = false
    private val ble = BlePeripheral(context, session.handshake.serviceUuid, object : BlePeripheral.Listener {
        override fun onReady() = send { session.phoneKey() }

        override fun onMessage(data: ByteArray) {
            val m = try {
                synchronized(session) { session.receive(data) }
            } catch (e: LinkError) {
                return fail(e.code)
            }
            when (m) {
                is FromComputer.Hello -> { send { session.hello(appName) }; events.onConnected(m.name) }
                is FromComputer.Request -> events.onRequest(m)
                is FromComputer.Sign -> hashes.put(m)
                is FromComputer.Stopped -> { hashes.put(STOP); end(Ended.Stopped(m.code)) }
            }
        }

        override fun onClosed(reason: String) {
            hashes.put(STOP)
            end(Ended.Lost(reason, session.signed))
        }
    })

    fun start() = ble.start()

    /** "Decline" on S4. */
    fun decline() {
        send { session.declined() }
        ble.whenSent { end(Ended.Declined) }
    }

    fun sendCertificate(der: ByteArray) = send { session.certificate(der) }

    /** The hash for signature [index], waiting up to [timeoutMs] (the computer timestamps the one before); LinkError if it doesn't come. */
    fun nextHash(index: Int, timeoutMs: Long = 60_000): ByteArray {
        val m = hashes.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: throw LinkError("timeout", "no hash $index")
        if (m !is FromComputer.Sign || m.index != index) throw LinkError("bad_message", "no hash $index")
        return m.sha256
    }

    fun sendSignature(index: Int, signature: ByteArray) = send { session.signature(index, signature) }

    /** After the last signature. */
    fun finish() {
        val signed = session.signed
        send { session.done() }
        ble.whenSent { end(Ended.Done(signed)) }
    }

    /** This phone stops (a card problem): tells the computer, then ends. */
    fun fail(code: String, triesLeft: Int? = null) {
        if (ended) return
        send { session.error(code, triesLeft) }
        ble.whenSent { end(Ended.Failed(code)) }
    }

    /** The person closed the screen. */
    fun cancel() = fail("declined")

    /** Ends without a word: no computer connected yet (S9), so there is no one to tell. */
    fun stop() {
        if (ended) return
        ended = true
        ble.stop()
    }

    private fun send(message: () -> ByteArray) {
        val bytes = synchronized(session) { message() }
        ble.send(bytes)
    }

    private fun end(how: Ended) {
        if (ended) return
        ended = true
        ble.stop()
        events.onEnded(how)
    }

    private companion object {
        val STOP = Any()
    }
}
