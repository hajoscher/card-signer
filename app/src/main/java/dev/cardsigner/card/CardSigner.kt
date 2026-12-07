package dev.cardsigner.card

import android.nfc.Tag
import android.nfc.tech.IsoDep
import net.sf.scuba.smartcards.CommandAPDU
import net.sf.scuba.smartcards.IsoDepCardService
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.asn1.ASN1InputStream
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1TaggedObject
import org.jmrtd.PassportService
import java.io.IOException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** How far signing with the card has come (mock screen 72). */
enum class SignStep { FOUND, PIN_OK, SIGNED }

/** Several signatures made in one card session, in order. */
class CardSignatures(val certificate: X509Certificate, val signatures: List<ByteArray>)

/**
 * Signs SHA-256 hashes with the signing key of a Maltese eID or residence card (from Pluma,
 * ewallet's card/CardSigner.kt; signing and changing a PIN),
 * as in the tender's "Sample Code APDU Command Set" (CT2274/2026, Appendix II):
 *
 * 1. PACE with the card access number (CAN).
 * 2. Read the PKCS#15 directories, then SELECT the signing DF 1FFF and read its certificate, EF 5401.
 * 3. VERIFY the signature PIN, before every signature. Its reference, lengths and
 *    padding, and the key's reference, come from the card's PKCS#15 directories (Pkcs15): on a
 *    residence card they differ from the sample (PIN 92 and key 41, not 82 and 81).
 * 4. MSE:SET for the signing key with RSASSA-PSS (80 01 EC).
 * 5. PSO:COMPUTE DIGITAL SIGNATURE over the 32-byte hash; the card adds the PSS padding.
 *
 * The PIN goes to the card only inside the PACE channel and is wiped after use. Nothing is logged.
 */
class CardSigner {

    /**
     * Signatures [first], [first]+1, … in one card session, one per entry of [pins]: the card wants
     * the PIN before every signature (a second PSO without VERIFY gets 6982). Each entry is what the
     * person typed for that signature, or the same array several times when they chose "once per
     * request"; all are wiped at the end.
     *
     * [hashFor] gets the signature's number and the certificate and returns its 32-byte hash (it
     * may wait for the computer). [onSignature] gets each signature as soon as the card made it, so
     * none is lost if the card moves before the next. [sameAs]: a certificate from an earlier
     * session of this request; another card stops before any PIN is sent.
     */
    fun signEach(
        tag: Tag, can: String, pins: List<CharArray>,
        onStep: (SignStep, Int) -> Unit,
        hashFor: (Int, X509Certificate) -> ByteArray,
        onSignature: (Int, ByteArray) -> Unit,
        first: Int = 0,
        sameAs: X509Certificate? = null,
    ): CardSignatures {
        require(pins.isNotEmpty() && pins.all { pin -> pin.size in 6..8 && pin.all { it in '0'..'9' } }) { "The signature PIN has 6 to 8 digits" }
        val isoDep = IsoDep.get(tag) ?: throw CardReadError.NotSupported("not ISO 14443-4")
        isoDep.timeout = 15_000
        val cardService = IsoDepCardService(isoDep)
        try {
            cardService.open()
            var service = newService(cardService)
            onStep(SignStep.FOUND, first)
            val paceInfos = readPaceInfos(service)
            doPace(service, can, paceInfos)

            // Which PIN and key: from the card's PKCS#15 directories; if they can't be read, the
            // values seen on Maltese residence cards, in a fresh session.
            val layout = runCatching { readLayout(service) }.getOrNull()
            debug("layout: " + (layout?.let { "PIN %02X (%d–%d, stored %d, padding %s, type %d), key %02X, %s bits".format(it.pin.reference, it.pin.minLength, it.pin.maxLength, it.pin.storedLength, it.pin.needsPadding, it.pin.type, it.key.reference, it.key.bits) } ?: "not read, using defaults"))
            // A PIN the card wants in another encoding: stop before VERIFY, so no try is lost.
            if (layout != null && !layout.pin.supported) throw NoSigningKey(IOException("PIN type ${layout.pin.type}"))
            if (layout == null) service = freshSession(cardService, can, paceInfos)
            val pinRef = layout?.pin?.reference ?: PIN_REF_SIG
            val keyRef = layout?.key?.reference ?: KEY_REF_SIG
            if (layout != null && pins.any { it.size !in layout.pin.minLength..layout.pin.maxLength }) throw IOException("PIN length outside the card's range")

            val certificate = try {
                selectSigningDf(service)
                selectWrapped(service, 0x02, FID_SIG_CERT)
                CertificateFactory.getInstance("X.509", BouncyCastleProvider.PROVIDER_NAME)
                    .generateCertificate(readBinaryWrapped(service).inputStream()) as X509Certificate
            } catch (e: IOException) {
                if (isConnectionLost(e, cardService)) throw e
                throw NoSigningKey(e)
            }
            // Without the card's own directories, the defaults (PIN 92 as ASCII, key 41) are only
            // used on the cards they were seen on: Maltese ID and residence cards. Elsewhere a right
            // PIN could go to the wrong reference and cost a try.
            if (layout == null && !knownDefaultsCard(certificate)) throw NoSigningKey(IOException("Unknown card layout"))
            if (sameAs != null && !sameAs.encoded.contentEquals(certificate.encoded)) throw OtherCard()

            val signatures = mutableListOf<ByteArray>()
            pins.forEachIndexed { k, pin ->
                val i = first + k
                selectSigningDf(service) // the PIN belongs to the DF
                // No "tries left" query first: this card answers an empty VERIFY under secure messaging
                // with 6988 and ends the session. A wrong PIN reports the tries left anyway.
                try {
                    verifyPin(service, pinRef, layout?.pin?.encode(pin) ?: ByteArray(pin.size) { pin[it].code.toByte() })
                } catch (e: PinError.Locked) {
                    throw PinError.Locked(certificate)
                } catch (e: PinError) {
                    throw e
                } catch (e: Exception) {
                    debug("VERIFY: no clear answer (${e.javaClass.simpleName})")
                    throw PinError.Unsure()
                }
                onStep(SignStep.PIN_OK, i)

                val mse = sendWrapped(service, CommandAPDU(0x00, 0x22, 0x41, 0xB6, byteArrayOf(0x80.toByte(), 0x01, ALG_RSA_PSS, 0x84.toByte(), 0x01, keyRef.toByte())))
                debug("MSE: SW %04X".format(mse.sw))
                if (mse.sw != 0x9000) throw IOException("MSE:SET: SW %04X".format(mse.sw))

                val hash = hashFor(i, certificate)
                require(hash.size == 32) { "SHA-256 hash expected" }
                // Le as in the sample (0x256): an extended Le, so the 256-byte signature fits through secure messaging.
                val pso = sendWrapped(service, CommandAPDU(0x00, 0x2A, 0x9E, 0x9A, hash, 0x256))
                debug("PSO: SW %04X, %d bytes".format(pso.sw, pso.data?.size ?: 0))
                if (pso.sw != 0x9000) throw IOException("PSO:CDS: SW %04X".format(pso.sw))
                val signature = pso.data ?: throw IOException("PSO:CDS: no signature")
                signatures += signature
                onSignature(i, signature)
                onStep(SignStep.SIGNED, i)
            }
            return CardSignatures(certificate, signatures)
        } catch (e: PinError) {
            throw e
        } catch (e: NoSigningKey) {
            throw e
        } catch (e: OtherCard) {
            throw e
        } catch (e: dev.cardsigner.link.LinkError) {
            throw e
        } catch (e: CardReadError) {
            throw e
        } catch (e: Exception) {
            throw if (isConnectionLost(e, cardService)) CardReadError.CardMoved(e) else e
        } finally {
            pins.forEach { it.fill('0') }
            runCatching { cardService.close() }
        }
    }

    /**
     * PINs replaced with the person's own (mocks P1–P7; Pluma's code), in the order
     * of [changes], one session: PACE with the CAN, the PINs from the card's PKCS#15 directories,
     * then for each the ISO PIN update `00 24 00 ref` with old || new (as rehearsed on a residence
     * card, 6 Dec 2026). Each current PIN is sent once and never again on its own; the first refusal
     * stops the rest. Lengths are checked against the card's before anything is sent.
     *
     * [onStep] gets null once the card is found, then each PIN once the card has taken it.
     */
    fun changePins(tag: Tag, can: String, changes: List<PinChange>, onStep: (CardPin?) -> Unit) {
        val isoDep = IsoDep.get(tag) ?: throw CardReadError.NotSupported("not ISO 14443-4")
        isoDep.timeout = 15_000
        val cardService = IsoDepCardService(isoDep)
        try {
            cardService.open()
            var service = newService(cardService)
            onStep(null)
            val paceInfos = readPaceInfos(service)
            doPace(service, can, paceInfos)
            val (prkdf, aodf) = try {
                readDirectories(service)
            } catch (e: IOException) {
                if (isConnectionLost(e, cardService)) throw e
                throw NoSigningKey(e)
            }
            val signing = Pkcs15.signing(prkdf, aodf) ?: throw NoSigningKey()
            val pins = mapOf(CardPin.SIGNATURE to signing.pin, CardPin.AUTHENTICATION to Pkcs15.authentication(aodf, signing.pin))
            debug("PINs: " + pins.entries.joinToString { (k, p) -> "$k " + (p?.let { "%02X (%d–%d, path %s)".format(it.reference, it.minLength, it.maxLength, it.path.joinToString("/") { f -> "%04X".format(f) }) } ?: "none") })
            // Everything checked before the first PIN goes to the card.
            changes.forEach { c ->
                val pin = pins[c.which] ?: throw NoSigningKey(IOException("No ${c.which} PIN"))
                if (!pin.supported) throw NoSigningKey(IOException("PIN type ${pin.type}"))
                if (c.new.size !in pin.minLength..pin.maxLength || c.old.size > pin.maxLength) throw PinChangeFailed(c.which, NewPinRefused(pin.minLength..pin.maxLength))
            }
            changes.forEach { c ->
                val pin = pins.getValue(c.which)!!
                val sw = if (c.which == CardPin.SIGNATURE) {
                    selectSigningDf(service)
                    updatePin(service, c, pin)
                } else {
                    // Without a path the PIN sits in the PKCS#15 application (5015); failing that, the MF.
                    listOf(0x3F00, 0x5015).forEach { selectWrapped(service, 0x00, it) }
                    updatePin(service, c, pin).let { first ->
                        if (first != 0x6A88) first else {
                            // "Reference not found": the PIN wasn't checked. Once more, in the MF.
                            service = freshSession(cardService, can, paceInfos)
                            selectWrapped(service, 0x00, 0x3F00)
                            updatePin(service, c, pin)
                        }
                    }
                }
                val reason: Exception? = when {
                    sw == 0x9000 -> null
                    sw and 0xFFF0 == 0x63C0 -> if (sw and 0x0F == 0) PinError.Locked() else PinError.Wrong(sw and 0x0F)
                    sw == 0x6983 -> PinError.Locked()
                    sw == 0x6A80 -> NewPinRefused()
                    else -> IOException("PIN update: SW %04X".format(sw))
                }
                if (reason != null) throw PinChangeFailed(c.which, reason)
                onStep(c.which)
            }
        } catch (e: PinChangeFailed) {
            throw e
        } catch (e: NoSigningKey) {
            throw e
        } catch (e: CardReadError) {
            throw e
        } catch (e: Exception) {
            throw if (isConnectionLost(e, cardService)) CardReadError.CardMoved(e) else e
        } finally {
            changes.forEach { it.old.fill('0'); it.new.fill('0') }
            runCatching { cardService.close() }
        }
    }

    /** One PIN update, its answer's status word; an answer that never came is [PinError.Unsure]. */
    private fun updatePin(service: PassportService, c: PinChange, pin: Pkcs15.Pin): Int {
        val old = pin.encode(c.old)
        val new = pin.encode(c.new)
        val data = old + new
        try {
            val rsp = sendWrapped(service, CommandAPDU(0x00, 0x24, 0x00, pin.reference, data))
            debug("PIN update %02X: SW %04X".format(pin.reference, rsp.sw))
            return rsp.sw
        } catch (e: Exception) {
            debug("PIN update %02X: no clear answer (%s)".format(pin.reference, e.javaClass.simpleName))
            throw PinChangeFailed(c.which, PinError.Unsure())
        } finally {
            old.fill(0); new.fill(0); data.fill(0)
        }
    }

    /** ODF (3F00/5015/5031) → PrKDF ([0]) and AODF ([8]) → the signing key and its PIN. */
    private fun readLayout(service: PassportService): Pkcs15.Signing? = readDirectories(service).let { (prkdf, aodf) -> Pkcs15.signing(prkdf, aodf) }

    /** The records of the PrKDF and the AODF, found through the ODF (3F00/5015/5031). */
    private fun readDirectories(service: PassportService): Pair<List<ByteArray>, List<ByteArray>> {
        selectWrapped(service, 0x00, 0x3F00)
        selectWrapped(service, 0x00, 0x5015)
        val odf = readFileWrapped(service, 0x5031).single()
        val dirs = ASN1InputStream(odf.copyOf(odf.indexOfLast { it != 0.toByte() } + 1)).use { ins ->
            generateSequence { runCatching { ins.readObject() }.getOrNull() }.toList()
        }.filterIsInstance<ASN1TaggedObject>().associate { t ->
            val octets = ASN1OctetString.getInstance(ASN1Sequence.getInstance(t.baseObject).getObjectAt(0)).octets
            t.tagNo to octets.toList().chunked(2).map { ((it[0].toInt() and 0xFF) shl 8) or (it[1].toInt() and 0xFF) }
        }
        fun records(path: List<Int>?): List<ByteArray> {
            path ?: return emptyList()
            val full = if (path.first() == 0x3F00) path else listOf(0x3F00, 0x5015) + path
            full.dropLast(1).forEach { selectWrapped(service, 0x00, it) }
            return readFileWrapped(service, full.last())
        }
        return records(dirs[0]) to records(dirs[8])
    }

    /** Selects an EF in the current DF and reads it: its records, or its content as one item. */
    private fun readFileWrapped(service: PassportService, fid: Int): List<ByteArray> {
        val fcp = sendWrapped(service, CommandAPDU(0x00, 0xA4, 0x02, 0x04, byteArrayOf((fid shr 8).toByte(), fid.toByte()), 256))
        if (fcp.sw != 0x9000) throw IOException("SELECT %04X: SW %04X".format(fid, fcp.sw))
        val data = fcp.data ?: ByteArray(0)
        val d = data.indexOfFirst { it == 0x82.toByte() }
        val structure = if (d >= 0 && d + 2 < data.size) data[d + 2].toInt() and 0x07 else 1
        if (structure != 1 && d + 6 < data.size) {
            val count = data[d + 6].toInt() and 0xFF
            return (1..count).map { r ->
                val rsp = sendWrapped(service, CommandAPDU(0x00, 0xB2, r, 0x04, 256))
                if (rsp.sw != 0x9000) throw IOException("READ RECORD $r: SW %04X".format(rsp.sw))
                rsp.data ?: ByteArray(0)
            }
        }
        val size = sizeFromFcp(data) ?: 1024
        val out = java.io.ByteArrayOutputStream()
        while (out.size() < size) {
            val offset = out.size()
            val rsp = sendWrapped(service, CommandAPDU(0x00, 0xB0, offset shr 8, offset and 0xFF, minOf(0xC8, size - offset)))
            if (rsp.sw != 0x9000 && rsp.sw != 0x6282) throw IOException("READ BINARY: SW %04X".format(rsp.sw))
            val chunk = rsp.data ?: ByteArray(0)
            out.write(chunk)
            if (chunk.isEmpty() || rsp.sw == 0x6282) break
        }
        return listOf(out.toByteArray())
    }

    /** File size from a SELECT's control parameters: tag 80 (data bytes) or 81, inside 62. */
    private fun sizeFromFcp(fcp: ByteArray): Int? {
        var i = if (fcp.firstOrNull() == 0x62.toByte()) 2 else 0
        while (i + 1 < fcp.size) {
            val tag = fcp[i].toInt() and 0xFF
            val len = fcp[i + 1].toInt() and 0xFF
            if ((tag == 0x80 || tag == 0x81) && len in 1..4 && i + 2 + len <= fcp.size) {
                var v = 0
                for (k in 0 until len) v = (v shl 8) or (fcp[i + 2 + k].toInt() and 0xFF)
                return v
            }
            i += 2 + len
        }
        return null
    }

    /** An error answer ends the card's secure messaging: start again with a new PACE. */
    private fun freshSession(cardService: IsoDepCardService, can: String, paceInfos: List<org.jmrtd.lds.PACEInfo>): PassportService {
        runCatching { cardService.transmit(CommandAPDU(0x00, 0xA4, 0x00, 0x0C, byteArrayOf(0x3F, 0x00))) }
        return newService(cardService).also { doPace(it, can, paceInfos) }
    }

    private fun selectSigningDf(service: PassportService) {
        listOf(0x3F00, 0x5015, DF_SIG).forEach { selectWrapped(service, 0x00, it) }
    }

    private fun verifyPin(service: PassportService, reference: Int, bytes: ByteArray) {
        try {
            val rsp = sendWrapped(service, CommandAPDU(0x00, 0x20, 0x00, reference, bytes))
            debug("VERIFY: SW %04X".format(rsp.sw))
            when {
                rsp.sw == 0x9000 -> return
                rsp.sw and 0xFFF0 == 0x63C0 -> throw if (rsp.sw and 0x0F == 0) PinError.Locked() else PinError.Wrong(rsp.sw and 0x0F)
                rsp.sw == 0x6983 -> throw PinError.Locked()
                else -> throw IOException("VERIFY: SW %04X".format(rsp.sw))
            }
        } finally {
            bytes.fill(0)
        }
    }

    private fun debug(text: String) { if (dev.cardsigner.BuildConfig.DEBUG) runCatching { android.util.Log.d("CardSigner", text) } }

    companion object {
        const val DF_SIG = Pkcs15.DF_SIG
        const val FID_SIG_CERT = 0x5401
        /** Defaults when the directories can't be read: as on a Maltese residence card (5 Dec 2026). */
        /** Issued by Malta's ID-card CAs (Citizen or Resident Electronic Identity CA, Government of Malta). */
        internal fun knownDefaultsCard(cert: X509Certificate): Boolean {
            val issuer = org.bouncycastle.asn1.x500.X500Name.getInstance(cert.issuerX500Principal.encoded)
            fun rdn(oid: org.bouncycastle.asn1.ASN1ObjectIdentifier) = issuer.getRDNs(oid).firstOrNull()?.first?.value?.toString()
            val c = rdn(org.bouncycastle.asn1.x500.style.BCStyle.C)
            val o = rdn(org.bouncycastle.asn1.x500.style.BCStyle.O)
            val cn = rdn(org.bouncycastle.asn1.x500.style.BCStyle.CN)
            return c == "MT" && o == "Government of Malta" && cn in setOf("Malta Citizen Electronic Identity CA", "Malta Resident Electronic Identity CA")
        }

        const val PIN_REF_SIG = 0x92
        const val KEY_REF_SIG = 0x41
        const val ALG_RSA_PSS: Byte = 0xEC.toByte()
    }
}
