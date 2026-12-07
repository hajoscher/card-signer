package dev.cardsigner.link

import org.json.JSONObject
import java.math.BigInteger
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * The Card Signer protocol, the phone's side (docs/PHONE_SIGNER_SPEC.md in the ewallet repo; the
 * computer's side is a separate program). Both are tested against the same fixed
 * values (phone_link_vectors.json).
 *
 * No Bluetooth here: bytes in, bytes out. Nothing secret is logged.
 */

object Protocol {
    const val PREFIX = "CARDSIGN1:"
    const val VERSION = 1
    const val SECRET_BYTES = 16
    const val KEY_BYTES = 65
    const val MAX_NAME = 32
    const val MAX_SIGNATURES = 20

    /**
     * The GATT service, the same in every session, so a computer's cached GATT table of an
     * earlier session still fits (BlueZ and browsers cache it per phone address; a browser can't
     * clear it). The per-session UUID ([advertUuid]) is only advertised, to be found.
     */
    val SERVICE: UUID = UUID.fromString("acfb1872-a94c-42c2-9f76-b3eee2e944ac")

    /** The GATT characteristics, the same in every session. */
    val TO_PHONE: UUID = UUID.fromString("90e1d2f2-7e2b-47e6-96ad-288d317bc360")
    val TO_COMPUTER: UUID = UUID.fromString("07345a7a-6d10-4787-b04a-0edb6f074530")

    /** Direction bytes: the associated data of each message, and which key it uses. */
    internal val DIR_TO_PHONE = byteArrayOf('c'.code.toByte())
    internal val DIR_TO_COMPUTER = byteArrayOf('p'.code.toByte())

    val ERRORS = setOf("declined", "wrong_pin", "pin_locked", "card_moved", "wrong_can", "no_signing_key", "card_error", "timeout", "bad_message")
}

/** The session ended: [code] is one of [Protocol.ERRORS]. */
class LinkError(val code: String, detail: String = "", val triesLeft: Int? = null) : Exception(if (detail.isEmpty()) code else "$code: $detail")

// ── Keys ───────────────────────────────────────────────────────────────────────────────

internal object P256 {
    val params: ECParameterSpec = AlgorithmParameters.getInstance("EC").run {
        init(ECGenParameterSpec("secp256r1"))
        getParameterSpec(ECParameterSpec::class.java)
    }

    /** An uncompressed point, checked to be on the curve (KeyFactory alone doesn't check). */
    fun publicKey(bytes: ByteArray): ECPublicKey {
        if (bytes.size != Protocol.KEY_BYTES || bytes[0] != 4.toByte()) throw LinkError("bad_message", "not an uncompressed P-256 key")
        val x = BigInteger(1, bytes.copyOfRange(1, 33))
        val y = BigInteger(1, bytes.copyOfRange(33, 65))
        val p = (params.curve.field as java.security.spec.ECFieldFp).p
        val a = params.curve.a
        val b = params.curve.b
        if (x >= p || y >= p || y.multiply(y).subtract(x.pow(3).add(a.multiply(x)).add(b)).mod(p).signum() != 0) {
            throw LinkError("bad_message", "not a P-256 key")
        }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), params)) as ECPublicKey
    }

    fun encode(key: ECPublicKey): ByteArray = byteArrayOf(4) + fixed(key.w.affineX) + fixed(key.w.affineY)

    private fun fixed(n: BigInteger): ByteArray {
        val raw = n.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        return ByteArray(32 - raw.size) + raw
    }

    fun ecdh(private: PrivateKey, public: ECPublicKey): ByteArray =
        KeyAgreement.getInstance("ECDH").run { init(private); doPhase(public, true); generateSecret() }
}

/** HKDF-SHA256 (RFC 5869). An empty salt is HashLen zeros, as the RFC says (and as HMAC treats it). */
internal fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(salt.takeIf { it.isNotEmpty() } ?: ByteArray(32), "HmacSHA256"))
    val prk = mac.doFinal(ikm)
    mac.init(SecretKeySpec(prk, "HmacSHA256"))
    val out = java.io.ByteArrayOutputStream()
    var t = ByteArray(0)
    var i = 1
    while (out.size() < length) {
        mac.update(t); mac.update(info); mac.update(i.toByte())
        t = mac.doFinal()
        out.write(t)
        i++
    }
    return out.toByteArray().copyOf(length)
}

/** The service UUID the phone advertises: new each session, known only to who saw the code. */
fun advertUuid(secret: ByteArray): UUID {
    val b = hkdf(secret, ByteArray(0), "cardsign adv".toByteArray(), 16)
    b[6] = ((b[6].toInt() and 0x0F) or 0x40).toByte()
    b[8] = ((b[8].toInt() and 0x3F) or 0x80).toByte()
    val buf = ByteBuffer.wrap(b)
    return UUID(buf.long, buf.long)
}

/** (to the phone, to the computer), 32 bytes each. */
internal fun sessionKeys(shared: ByteArray, secret: ByteArray, computerKey: ByteArray, phoneKey: ByteArray): Pair<ByteArray, ByteArray> {
    val k = hkdf(shared, secret, "cardsign v1".toByteArray() + computerKey + phoneKey, 64)
    return k.copyOfRange(0, 32) to k.copyOfRange(32, 64)
}

// ── The QR code ────────────────────────────────────────────────────────────────────────

class QrCode(val computerKey: ByteArray, val secret: ByteArray, val name: String) {
    companion object {
        fun parse(text: String): QrCode {
            if (!text.startsWith(Protocol.PREFIX)) throw LinkError("bad_message", "not a Card Signer code")
            val rest = text.substring(Protocol.PREFIX.length)
            val colon = rest.indexOf(':')
            if (colon < 0) throw LinkError("bad_message", "unreadable code")
            val raw = try {
                Base64.getUrlDecoder().decode(rest.substring(0, colon))
            } catch (e: IllegalArgumentException) {
                throw LinkError("bad_message", "unreadable code")
            }
            if (raw.size != Protocol.KEY_BYTES + Protocol.SECRET_BYTES) throw LinkError("bad_message", "wrong length")
            val name = try {
                URLDecoder.decode(rest.substring(colon + 1), "UTF-8")
            } catch (e: IllegalArgumentException) {
                throw LinkError("bad_message", "bad computer name")
            }
            if (name.isEmpty() || name.length > Protocol.MAX_NAME || name.any { it.isISOControl() }) throw LinkError("bad_message", "bad computer name")
            val key = raw.copyOfRange(0, Protocol.KEY_BYTES)
            P256.publicKey(key)
            return QrCode(key, raw.copyOfRange(Protocol.KEY_BYTES, raw.size), name)
        }
    }
}

// ── The encrypted channel ──────────────────────────────────────────────────────────────

/** AES-256-GCM, one key and one counter per direction; the counter is the nonce. */
class Channel internal constructor(
    private val sendKey: ByteArray, private val receiveKey: ByteArray,
    private val sendDir: ByteArray, private val receiveDir: ByteArray,
) {
    private var sent = 0L
    private var received = 0L

    fun seal(message: JSONObject): ByteArray = sealBytes(message.toString().toByteArray())

    internal fun sealBytes(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(sendKey, "AES"), GCMParameterSpec(128, nonce(sent++)))
        c.updateAAD(sendDir)
        return c.doFinal(plain)
    }

    fun open(data: ByteArray): JSONObject {
        val plain = try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(receiveKey, "AES"), GCMParameterSpec(128, nonce(received)))
            c.updateAAD(receiveDir)
            c.doFinal(data)
        } catch (e: AEADBadTagException) {
            // Forged, replayed, out of order, or someone without the keys: the session ends.
            throw LinkError("bad_message", "a message that doesn't decrypt")
        } catch (e: java.security.GeneralSecurityException) {
            throw LinkError("bad_message", "a message that doesn't decrypt")
        }
        received++
        val message = try { JSONObject(String(plain)) } catch (e: org.json.JSONException) { throw LinkError("bad_message", "not JSON") }
        if (message.optString("op").isEmpty()) throw LinkError("bad_message", "no op")
        return message
    }

    private fun nonce(n: Long) = ByteArray(4) + ByteBuffer.allocate(8).putLong(n).array()
}

/**
 * The phone's half of the handshake: from the scanned code, a fresh key pair and the channel.
 * Tests pass fixed keys; the app lets it make its own.
 */
class PhoneHandshake(qrText: String, privateKey: PrivateKey? = null, publicKey: ByteArray? = null) {
    val qr = QrCode.parse(qrText)
    /** Sent first, in plain: the only message that is. */
    val publicKey: ByteArray
    val channel: Channel
    val serviceUuid: UUID get() = advertUuid(qr.secret)

    init {
        val private: PrivateKey
        if (privateKey != null && publicKey != null) {
            private = privateKey; this.publicKey = publicKey
        } else {
            val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            private = pair.private; this.publicKey = P256.encode(pair.public as ECPublicKey)
        }
        val shared = P256.ecdh(private, P256.publicKey(qr.computerKey))
        val (toPhone, toComputer) = sessionKeys(shared, qr.secret, qr.computerKey, this.publicKey)
        shared.fill(0)
        channel = Channel(toComputer, toPhone, Protocol.DIR_TO_COMPUTER, Protocol.DIR_TO_PHONE)
    }
}

// ── Framing: messages in pieces that fit the MTU ───────────────────────────────────────

/** A 2-byte length, then the message, cut into pieces of at most [piece] bytes. */
fun frame(message: ByteArray, piece: Int): List<ByteArray> {
    if (message.size > 0xFFFF) throw LinkError("bad_message", "message too long")
    val data = byteArrayOf((message.size shr 8).toByte(), message.size.toByte()) + message
    return (data.indices step piece).map { data.copyOfRange(it, minOf(it + piece, data.size)) }
}

class Reassembler {
    private var buffer = ByteArray(0)

    /** The messages that [piece] completes (none, one, or several). */
    fun feed(piece: ByteArray): List<ByteArray> {
        buffer += piece
        val out = mutableListOf<ByteArray>()
        while (buffer.size >= 2) {
            val n = ((buffer[0].toInt() and 0xFF) shl 8) or (buffer[1].toInt() and 0xFF)
            if (buffer.size < 2 + n) break
            out += buffer.copyOfRange(2, 2 + n)
            buffer = buffer.copyOfRange(2 + n, buffer.size)
        }
        return out
    }
}
