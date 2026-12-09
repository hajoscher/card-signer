package dev.cardsigner.link

import android.content.Context

/**
 * The Play build has no link to a computer: no Bluetooth code and no Bluetooth permission. This
 * stands in for the dev build's Conversation (src/dev) with the same shape, so the shared flow
 * compiles; it is never reached, since the Play build offers no way to scan a code.
 */
class Conversation(context: Context, qrText: String, appName: String, events: Events) {

    interface Events {
        fun onConnected(computer: String)
        fun onRequest(request: FromComputer.Request)
        fun onEnded(how: Ended)
    }

    init {
        throw LinkError("not_supported", "no computer link in this build")
    }

    val computerName: String get() = ""
    fun start() {}
    fun decline() {}
    fun sendCertificate(der: ByteArray) {}
    fun nextHash(index: Int, timeoutMs: Long = 60_000): ByteArray = throw LinkError("not_supported")
    fun sendSignature(index: Int, signature: ByteArray) {}
    fun finish() {}
    fun fail(code: String, triesLeft: Int? = null) {}
    fun cancel() {}
    fun stop() {}
}
