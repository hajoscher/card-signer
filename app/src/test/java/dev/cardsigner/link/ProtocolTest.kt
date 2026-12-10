package dev.cardsigner.link

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPrivateKeySpec
import java.util.Base64

/**
 * The phone's side against the computer's: the protocol's fixed values
 * (src/test/resources/phone_link_vectors.json, also used by dev/web/tests), and the phone's rules.
 */
class ProtocolTest {
    private val v = JSONObject(javaClass.getResource("/phone_link_vectors.json")!!.readText())
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun privateKey(hexScalar: String) = KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(hexScalar, 16), P256.params))

    // ── The same values as the Python side ──

    @Test
    fun qrCodeAndAdvertisedUuid() {
        val qr = QrCode.parse(v.getString("qr_text"))
        assertEquals(v.getString("computer_name"), qr.name)
        assertEquals(v.getString("secret"), qr.secret.hex())
        assertEquals(v.getString("service_uuid"), advertUuid(qr.secret).toString())
    }

    @Test
    fun ecdhAndSessionKeys() {
        val qr = QrCode.parse(v.getString("qr_text"))
        val shared = P256.ecdh(privateKey(v.getString("phone_private")), P256.publicKey(qr.computerKey))
        assertEquals(v.getString("ecdh_shared"), shared.hex())
        val (toPhone, toComputer) = sessionKeys(shared, qr.secret, qr.computerKey, hex(v.getString("phone_public")))
        assertEquals(v.getString("key_to_phone"), toPhone.hex())
        assertEquals(v.getString("key_to_computer"), toComputer.hex())
    }

    @Test
    fun theComputersHelloOpensAndOursMatches() {
        val phone = PhoneHandshake(v.getString("qr_text"), privateKey(v.getString("phone_private")), hex(v.getString("phone_public")))
        val hello = phone.channel.open(hex(v.getString("hello_to_phone_sealed")))
        val expected = JSONObject(v.getString("hello_to_phone_plain"))
        assertEquals(expected.length(), hello.length())
        for (k in expected.keys()) assertEquals(expected.get(k), hello.get(k))
        assertEquals(v.getString("hello_to_computer_sealed"), phone.channel.sealBytes(v.getString("hello_to_computer_plain").toByteArray()).hex())
    }

    @Test
    fun framingMatches() {
        val pieces = frame(hex(v.getString("hello_to_phone_sealed")), 20).map { it.hex() }
        val want = v.getJSONArray("framed_hello_to_phone_pieces_of_20")
        assertEquals(List(want.length()) { want.getString(it) }, pieces)
        val r = Reassembler()
        val out = pieces.flatMap { r.feed(hex(it)) }
        assertEquals(1, out.size)
        assertArrayEquals(hex(v.getString("hello_to_phone_sealed")), out[0])
    }

    // ── A computer in the test, for the phone's rules ──

    private class Computer(name: String = "test-pc") {
        private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        private val secret = ByteArray(16) { it.toByte() }
        private val key = P256.encode(pair.public as ECPublicKey)
        val qrText = Protocol.PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(key + secret) + ":" + name
        lateinit var channel: Channel

        fun accept(phoneKey: ByteArray) {
            val shared = P256.ecdh(pair.private, P256.publicKey(phoneKey))
            val (toPhone, toComputer) = sessionKeys(shared, secret, key, phoneKey)
            channel = Channel(toPhone, toComputer, Protocol.DIR_TO_PHONE, Protocol.DIR_TO_COMPUTER)
        }

        fun send(vararg pairs: Pair<String, Any>): ByteArray = channel.seal(JSONObject().apply { pairs.forEach { (k, x) -> put(k, x) } })
    }

    private fun started(signatures: Int = 2): Pair<Computer, PhoneSession> {
        val c = Computer()
        val phone = PhoneSession(PhoneHandshake(c.qrText))
        c.accept(phone.phoneKey())
        assertTrue(phone.receive(c.send("op" to "hello", "v" to 1)) is FromComputer.Hello)
        assertEquals("hello", c.channel.open(phone.hello("test")).getString("op"))
        val r = phone.receive(c.send("op" to "request", "title" to "Lease agreement.pdf", "pages" to 4, "from" to "example.org", "signatures" to signatures))
        assertEquals(FromComputer.Request("Lease agreement.pdf", 4, "example.org", signatures, null), r)
        return c to phone
    }

    private fun hash(b: Int) = Base64.getEncoder().encodeToString(ByteArray(32) { b.toByte() })

    @Test
    fun twoSignaturesThenDone() {
        val (c, phone) = started(2)
        assertEquals("certificate", c.channel.open(phone.certificate(byteArrayOf(1, 2, 3))).getString("op"))
        for (i in 0..1) {
            val s = phone.receive(c.send("op" to "sign", "index" to i, "sha256" to hash(i))) as FromComputer.Sign
            assertEquals(i, s.index)
            assertEquals(i, c.channel.open(phone.signature(i, ByteArray(256))).getInt("index"))
        }
        assertEquals("done", c.channel.open(phone.done()).getString("op"))
        assertTrue(phone.finished)
    }

    private fun refused(block: () -> Unit) {
        try { block(); fail("not refused") } catch (e: LinkError) { assertEquals("bad_message", e.code) }
    }

    @Test
    fun noMoreSignaturesThanShown() {
        val (c, phone) = started(1)
        phone.certificate(byteArrayOf(1))
        phone.receive(c.send("op" to "sign", "index" to 0, "sha256" to hash(0)))
        phone.signature(0, ByteArray(256))
        refused { phone.receive(c.send("op" to "sign", "index" to 1, "sha256" to hash(1))) }
        assertTrue(phone.finished)
    }

    @Test
    fun theNextIndexOnlyAnd32Bytes() {
        run {
            val (c, phone) = started(2); phone.certificate(byteArrayOf(1))
            refused { phone.receive(c.send("op" to "sign", "index" to 1, "sha256" to hash(1))) }
        }
        run {
            val (c, phone) = started(2); phone.certificate(byteArrayOf(1))
            refused { phone.receive(c.send("op" to "sign", "index" to 0, "sha256" to "AAAA")) }
        }
    }

    @Test
    fun noSignMessageBeforeThePersonSaidYes() {
        val (c, phone) = started(1)
        refused { phone.receive(c.send("op" to "sign", "index" to 0, "sha256" to hash(0))) }
    }

    @Test
    fun aComputerErrorEndsTheSession() {
        val (c, phone) = started(1)
        assertEquals(FromComputer.Stopped("timeout"), phone.receive(c.send("op" to "error", "error" to "timeout")))
        assertTrue(phone.finished)
    }

    @Test
    fun tamperedAndReplayedMessagesAreRefused() {
        val c = Computer()
        val phone = PhoneSession(PhoneHandshake(c.qrText))
        c.accept(phone.phoneKey())
        val hello = c.send("op" to "hello", "v" to 1)
        val bad = hello.copyOf().also { it[3] = (it[3].toInt() xor 1).toByte() }
        refused { phone.receive(bad) }
        assertTrue(phone.finished) // a bad message ends the session

        val phone2 = PhoneSession(PhoneHandshake(c.qrText))
        c.accept(phone2.phoneKey())
        val hello2 = c.send("op" to "hello", "v" to 1)
        phone2.receive(hello2)
        refused { phone2.receive(hello2) } // the same message again
    }

    @Test
    fun someoneWithOnlyTheCodeCantTalkToThePhone() {
        val real = Computer()
        val phone = PhoneSession(PhoneHandshake(real.qrText))
        // Has the code (key and secret) but not the computer's private key: a different key pair.
        val impostor = Computer()
        val shared = P256.ecdh(
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().private,
            P256.publicKey(phone.phoneKey()),
        )
        val qr = QrCode.parse(real.qrText)
        val (toPhone, toComputer) = sessionKeys(shared, qr.secret, qr.computerKey, phone.phoneKey())
        impostor.channel = Channel(toPhone, toComputer, Protocol.DIR_TO_PHONE, Protocol.DIR_TO_COMPUTER)
        refused { phone.receive(impostor.send("op" to "hello", "v" to 1)) }
    }

    @Test
    fun badCodesAreRefused() {
        for (text in listOf("https://example.com/", "CARDSIGN1:abc:pc", "CARDSIGN1:" + "A".repeat(108) + ":pc")) {
            refused { QrCode.parse(text) }
        }
    }
}
