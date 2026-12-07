package dev.cardsigner.card

import org.bouncycastle.asn1.ASN1BitString
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Enumerated
import org.bouncycastle.asn1.ASN1InputStream
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1TaggedObject

/**
 * The card's own description of its PINs and keys (PKCS#15, ISO/IEC 7816-15): which PIN protects
 * the signing key, its reference, lengths and padding, and the key's reference. Read from the
 * card each time rather than hard-coded, because card generations differ (tender CN06): on a
 * residence card read on 5 Dec 2026 the signature PIN is 92 and the key 41, not 82 and 81 as in
 * the tender's sample code.
 */
internal object Pkcs15 {

    data class Pin(
        val authId: List<Byte>,
        val reference: Int,
        val minLength: Int,
        val maxLength: Int,
        val storedLength: Int,
        val needsPadding: Boolean,
        val padChar: Byte,
        /** 0 BCD, 1 ASCII numeric, 2 UTF-8, ... */
        val type: Int,
        val path: List<Int>,
        /** PKCS#15 PinFlags bits that are set: 0 case-sensitive, 1 local, 4 initialized, 5 needs-padding, ... */
        val flags: Set<Int> = emptySet(),
    ) {
        /**
         * Digits as ASCII or UTF-8 (the same for digits) are what Pluma can send. Any other type
         * (BCD and its variants) is refused before VERIFY: a PIN sent in the wrong encoding still
         * costs a try.
         */
        val supported: Boolean get() = type == TYPE_ASCII_NUMERIC || type == TYPE_UTF8

        /** The PIN as the card expects it in VERIFY. */
        fun encode(pin: CharArray): ByteArray {
            check(supported) { "PIN type $type" }
            val raw = ByteArray(pin.size) { pin[it].code.toByte() }
            if (!needsPadding || raw.size >= storedLength) return raw
            return raw + ByteArray(storedLength - raw.size) { padChar }
        }
    }

    /** PKCS#15 PinType: bcd(0), ascii-numeric(1), utf8(2), half-nibble-bcd(3), iso9564-1(4). */
    /** The signing application's DF on Maltese ID and residence cards (3F00/5015/1FFF). */
    const val DF_SIG = 0x1FFF

    /** PinFlags bits: change-disabled, unblockingPin, soPin. */
    const val FLAG_CHANGE_DISABLED = 2
    const val FLAG_UNBLOCKING = 6
    const val FLAG_SO_PIN = 7

    const val TYPE_ASCII_NUMERIC = 1
    const val TYPE_UTF8 = 2

    data class Key(val authId: List<Byte>?, val reference: Int, val nonRepudiation: Boolean, val path: List<Int>, val bits: Int?)

    /** The signing key and the PIN that protects it, or null if the directories don't say. */
    data class Signing(val key: Key, val pin: Pin)

    fun signing(prkdfRecords: List<ByteArray>, aodfRecords: List<ByteArray>): Signing? {
        val keys = prkdfRecords.mapNotNull { runCatching { key(asn1(it)) }.getOrNull() }
        val pins = pins(aodfRecords)
        val key = keys.firstOrNull { it.nonRepudiation } ?: keys.firstOrNull { it.path.lastOrNull() == DF_SIG } ?: return null
        val pin = pins.firstOrNull { it.authId == key.authId } ?: return null
        return Signing(key, pin)
    }

    /**
     * The person's other PIN, for proving who they are: the one user PIN besides [signature] that
     * can be changed (not a PUK or SO PIN, not the CAN). Null if there isn't exactly one.
     */
    fun authentication(aodfRecords: List<ByteArray>, signature: Pin): Pin? =
        pins(aodfRecords).filter { p ->
            p.reference != signature.reference && FLAG_CHANGE_DISABLED !in p.flags && FLAG_UNBLOCKING !in p.flags && FLAG_SO_PIN !in p.flags
        }.singleOrNull()

    /** A record holds one object, sometimes after a two-byte record header: start at the first SEQUENCE. */
    /** Every PIN and PUK in the AODF records. */
    fun pins(aodfRecords: List<ByteArray>): List<Pin> = aodfRecords.mapNotNull { runCatching { pin(asn1(it)) }.getOrNull() }

    private fun asn1(record: ByteArray): ASN1Sequence {
        val start = (0..minOf(2, record.size - 1)).first { record[it] == 0x30.toByte() }
        return ASN1InputStream(record.copyOfRange(start, record.size)).use { ASN1Sequence.getInstance(it.readObject()) }
    }

    private fun path(e: ASN1Encodable?): List<Int> {
        val seq = e as? ASN1Sequence ?: return emptyList()
        val bytes = ASN1OctetString.getInstance(seq.getObjectAt(0)).octets
        return bytes.toList().chunked(2).filter { it.size == 2 }.map { ((it[0].toInt() and 0xFF) shl 8) or (it[1].toInt() and 0xFF) }
    }

    private fun bit(bits: ASN1BitString, n: Int): Boolean {
        val bytes = bits.bytes
        val i = n / 8
        return i < bytes.size && (bytes[i].toInt() shr (7 - n % 8)) and 1 == 1
    }

    /** privateRSAKey: CommonObjectAttributes, CommonKeyAttributes, [1] RSA key attributes. */
    private fun key(seq: ASN1Sequence): Key {
        val common = ASN1Sequence.getInstance(seq.getObjectAt(0))
        val authId = common.firstOrNull { it is ASN1OctetString }?.let { (it as ASN1OctetString).octets.toList() }
        val keyAttrs = ASN1Sequence.getInstance(seq.getObjectAt(1))
        val usage = keyAttrs.firstOrNull { it is ASN1BitString } as ASN1BitString
        val reference = keyAttrs.filterIsInstance<ASN1Integer>().first().intValueExact()
        val typeAttrs = seq.firstOrNull { it is ASN1TaggedObject }?.let { ASN1Sequence.getInstance((it as ASN1TaggedObject).baseObject) }
        // [1] holds the RSA attributes (path, modulus length), with or without one more SEQUENCE around them.
        val rsa = typeAttrs?.let { t ->
            val first = t.getObjectAt(0)
            if (first is ASN1Sequence && first.getObjectAt(0) is ASN1Sequence) first else t
        }
        return Key(
            authId = authId,
            reference = reference,
            nonRepudiation = bit(usage, 9),
            path = path(rsa?.getObjectAt(0)),
            bits = rsa?.filterIsInstance<ASN1Integer>()?.firstOrNull()?.intValueExact(),
        )
    }

    /** pin AuthenticationObject: CommonObjectAttributes, CommonAuthenticationObjectAttributes, [1] PinAttributes. */
    private fun pin(seq: ASN1Sequence): Pin {
        val authId = ASN1OctetString.getInstance(ASN1Sequence.getInstance(seq.getObjectAt(1)).getObjectAt(0)).octets.toList()
        val attrs = ASN1Sequence.getInstance((seq.getObjectAt(2) as ASN1TaggedObject).baseObject)
        val flags = attrs.getObjectAt(0) as ASN1BitString
        val type = (attrs.getObjectAt(1) as ASN1Enumerated).intValueExact()
        val ints = attrs.filterIsInstance<ASN1Integer>().map { it.intValueExact() }
        val reference = attrs.filterIsInstance<ASN1TaggedObject>().firstOrNull { it.tagNo == 0 }
            ?.let { ASN1Integer.getInstance(it, false).intValueExact() } ?: error("No PIN reference")
        val padChar = attrs.filterIsInstance<ASN1OctetString>().firstOrNull()?.octets?.firstOrNull() ?: 0xFF.toByte()
        return Pin(
            authId = authId,
            reference = reference,
            minLength = ints.getOrElse(0) { 4 },
            storedLength = ints.getOrElse(1) { 8 },
            maxLength = ints.getOrElse(2) { ints.getOrElse(1) { 8 } },
            needsPadding = bit(flags, 5),
            padChar = padChar,
            type = type,
            path = path(attrs.lastOrNull { it is ASN1Sequence }),
            flags = (0 until flags.bytes.size * 8).filter { bit(flags, it) }.toSet(),
        )
    }
}
