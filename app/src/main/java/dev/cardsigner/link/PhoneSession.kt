package dev.cardsigner.link

import org.json.JSONObject
import java.util.Base64

/** What the computer said, after decrypting and checking it. */
sealed interface FromComputer {
    data class Hello(val name: String) : FromComputer
    /** Screen S4: the person decides. */
    data class Request(val title: String, val pages: Int, val origin: String, val signatures: Int, val expectIssuer: String?) : FromComputer
    class Sign(val index: Int, val sha256: ByteArray) : FromComputer
    /** The computer stopped, with one of [Protocol.ERRORS]. */
    data class Stopped(val code: String) : FromComputer
}

/**
 * The phone's side of one session, with the phone's rules: one request; the certificate only
 * after the person said yes; then exactly as many signatures as the request showed, each for
 * the next index, each over a 32-byte hash. Anything else ends the session.
 */
class PhoneSession(val handshake: PhoneHandshake) {
    private enum class State { HELLO, REQUEST, DECIDING, SIGNING, FINISHED, ENDED }

    private var state = State.HELLO
    private val channel get() = handshake.channel
    var request: FromComputer.Request? = null
        private set
    /** Signatures sent so far. */
    var signed = 0
        private set

    val finished get() = state == State.FINISHED || state == State.ENDED

    /** The first message, in plain. */
    fun phoneKey(): ByteArray = handshake.publicKey

    fun receive(data: ByteArray): FromComputer {
        if (finished) throw LinkError("bad_message", "session over")
        val m = try {
            channel.open(data)
        } catch (e: LinkError) {
            state = State.ENDED; throw e
        }
        if (m.getString("op") == "error") {
            state = State.ENDED
            return FromComputer.Stopped(m.optString("error").takeIf { it in Protocol.ERRORS } ?: "bad_message")
        }
        return try { check(m) } catch (e: LinkError) { state = State.ENDED; throw e }
    }

    private fun check(m: JSONObject): FromComputer = when (state) {
        State.HELLO -> {
            expect(m, "hello")
            if (m.optInt("v") != Protocol.VERSION) throw LinkError("bad_message", "version ${m.opt("v")}")
            state = State.REQUEST
            FromComputer.Hello(handshake.qr.name)
        }
        State.REQUEST -> {
            expect(m, "request")
            val n = m.optInt("signatures", 0)
            val title = m.optString("title")
            if (n !in 1..Protocol.MAX_SIGNATURES || title.isBlank() || title.length > 200) throw LinkError("bad_message", "bad request")
            state = State.DECIDING
            FromComputer.Request(title, m.optInt("pages", 0).coerceAtLeast(0), m.optString("from").take(40), n,
                m.optString("expect_issuer").takeIf { it.isNotEmpty() })
                .also { request = it }
        }
        State.SIGNING -> {
            expect(m, "sign")
            val index = m.optInt("index", -1)
            val digest = try { Base64.getDecoder().decode(m.optString("sha256")) } catch (e: IllegalArgumentException) { ByteArray(0) }
            if (index != signed || index >= (request?.signatures ?: 0) || digest.size != 32) throw LinkError("bad_message", "refused a sign message")
            FromComputer.Sign(index, digest)
        }
        else -> throw LinkError("bad_message", "unexpected ${m.optString("op")}")
    }

    private fun expect(m: JSONObject, op: String) {
        if (m.getString("op") != op) throw LinkError("bad_message", "expected $op, got ${m.getString("op")}")
    }

    // ── What the phone sends ──

    fun hello(appName: String): ByteArray = channel.seal(JSONObject().put("op", "hello").put("v", Protocol.VERSION).put("app", appName))

    fun declined(): ByteArray {
        check(state == State.DECIDING)
        state = State.ENDED
        return channel.seal(JSONObject().put("op", "declined"))
    }

    /** After the person said yes and the card was read. */
    fun certificate(der: ByteArray): ByteArray {
        check(state == State.DECIDING)
        state = State.SIGNING
        return channel.seal(JSONObject().put("op", "certificate").put("cert", Base64.getEncoder().encodeToString(der)))
    }

    fun signature(index: Int, signature: ByteArray): ByteArray {
        check(state == State.SIGNING && index == signed)
        signed++
        return channel.seal(JSONObject().put("op", "signature").put("index", index)
            .put("signature", Base64.getEncoder().encodeToString(signature)).put("algorithm", "rsassa-pss-sha256"))
    }

    /** After the last signature. */
    fun done(): ByteArray {
        check(state == State.SIGNING && signed == request?.signatures)
        state = State.FINISHED
        return channel.seal(JSONObject().put("op", "done"))
    }

    fun error(code: String, triesLeft: Int? = null): ByteArray {
        state = State.ENDED
        return channel.seal(JSONObject().put("op", "error").put("error", code.takeIf { it in Protocol.ERRORS } ?: "bad_message")
            .apply { if (triesLeft != null) put("tries_left", triesLeft) })
    }
}
