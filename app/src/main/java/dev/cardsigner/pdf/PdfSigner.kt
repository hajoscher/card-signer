package dev.cardsigner.pdf

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.ExternalSigningSupport
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import dev.cardsigner.R
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.IssuerAndSerialNumber
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.cms.SignerIdentifier
import org.bouncycastle.asn1.cms.SignerInfo
import org.bouncycastle.asn1.ess.ESSCertIDv2
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.RSASSAPSSparams
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.Certificate
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.IssuerSerial
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.util.Calendar

/** The text of the visible signature box: already in the app's language. */
data class SignatureBox(val lines: List<String>)

/**
 * Signs a PDF on the phone as PAdES Baseline B (ETSI EN 319 142-1), with the signature made by
 * the card (Pluma's PdfSigner, without the timestamp and the CA chain: this app has no internet).
 *
 * - The PDF gets a signature field (or the form's own empty one), visible where the person put
 *   it or invisible; it is saved incrementally, so earlier signatures stay valid.
 * - The CMS signature (SubFilter ETSI.CAdES.detached) signs three attributes: content type,
 *   message digest of the PDF's byte ranges, and signing-certificate-v2. No signing-time
 *   attribute: PAdES puts the time in the signature dictionary (/M).
 * - The card computes RSASSA-PSS with SHA-256 over the hash of those attributes. Its salt length
 *   is found from the signature itself and written into the algorithm identifier.
 *
 * Whether a PDF may be signed at all is [PdfCheck]'s job, before this.
 */
class PdfSigner(
    /** The application context; null in unit tests that need no box font. */
    private val app: Context?,
) {

    init { app?.let { PDFBoxResourceLoader.init(it) } }

    /** A PDF with its signature place ready, waiting for the card's signature. */
    inner class Prepared internal constructor(
        private val doc: PDDocument,
        private val options: SignatureOptions,
        private val external: ExternalSigningSupport,
        private val output: ByteArrayOutputStream,
        private val signedAttributes: DERSet,
        val certificate: X509Certificate,
    ) : Closeable {
        /** The 32-byte hash the card signs. */
        val hash: ByteArray = sha256(signedAttributes.getEncoded(ASN1Encoding.DER))

        /** Embeds the card's signature and returns the signed PDF, checked from its bytes. */
        fun finish(signature: ByteArray): ByteArray {
            val signed = embed(signature)
            if (!verify(signed, certificate)) throw PdfProblem.BadSignature()
            return signed
        }

        /** The signed PDF, not yet checked. */
        internal fun embed(signature: ByteArray): ByteArray {
            val tbs = signedAttributes.getEncoded(ASN1Encoding.DER)
            val salt = pssSaltLength(certificate, tbs, signature) ?: throw PdfProblem.BadSignature()
            external.setSignature(cms(signedAttributes, signature, salt))
            close()
            return output.toByteArray()
        }

        override fun close() {
            runCatching { doc.close() }
            runCatching { options.close() }
        }

        private fun cms(attrs: DERSet, signature: ByteArray, salt: Int): ByteArray {
            val sha256 = AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256)
            val sid = SignerIdentifier(IssuerAndSerialNumber(X500Name.getInstance(certificate.issuerX500Principal.encoded), certificate.serialNumber))
            val signerInfo = SignerInfo(sid, sha256, attrs, pssAlgorithm(salt), DEROctetString(signature), null)
            val signedData = SignedData(
                DERSet(sha256),
                ContentInfo(CMSObjectIdentifiers.data, null),
                DERSet(arrayOf(Certificate.getInstance(certificate.encoded))),
                null,
                DERSet(signerInfo),
            )
            return ContentInfo(CMSObjectIdentifiers.signedData, signedData).getEncoded(ASN1Encoding.DER)
        }
    }

    /**
     * Opens [pdf] and readies a signature by [certificate]'s holder at [time].
     * [box]: the text of the visible signature box, or null for an invisible signature.
     * [placement]: where it shows (default: bottom right of the last page).
     */
    fun prepare(pdf: ByteArray, certificate: X509Certificate, time: Calendar, box: SignatureBox?, placement: Placement? = null): Prepared {
        val doc = try {
            PDDocument.load(pdf)
        } catch (e: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
            throw PdfProblem.Refused(PdfProblem.Reason.PROTECTED)
        } catch (e: Exception) {
            throw PdfProblem.NotAPdf(e)
        }
        try {
            if (doc.isEncrypted) throw PdfProblem.Refused(PdfProblem.Reason.PROTECTED)
            if (PdfCheck.changesAllowed(doc) == 1) throw PdfProblem.Refused(PdfProblem.Reason.NO_CHANGES)

            val signature = PDSignature().apply {
                setFilter(PDSignature.FILTER_ADOBE_PPKLITE)
                setSubFilter(PDSignature.SUBFILTER_ETSI_CADES_DETACHED)
                name = holderName(certificate)
                signDate = time
            }
            val where = placement ?: Placement.suggested(Placements.pageSizes(doc), emptyList())
            if (box != null && where != null) {
                if (where.main.page !in 0 until doc.numberOfPages) error("No such page")
                // The form's own field: PDFBox signs into a field whose value is this signature.
                where.field?.let { name ->
                    val field = doc.documentCatalog.acroForm?.fieldTree?.filterIsInstance<PDSignatureField>()
                        ?.firstOrNull { it.fullyQualifiedName == name && it.signature == null } ?: error("No such field")
                    field.cosObject.setItem(COSName.V, signature)
                    field.cosObject.setNeedToBeUpdated(true)
                    field.widgets.forEach { it.cosObject.setNeedToBeUpdated(true) }
                    doc.documentCatalog.acroForm.cosObject.setNeedToBeUpdated(true)
                }
            }
            val options = SignatureOptions().apply {
                preferredSignatureSize = 16 * 1024 // the card's certificate and the signature fit easily
                if (box != null && where != null) {
                    setVisualSignature(boxTemplate(doc, where.main, box))
                    page = where.main.page
                }
            }
            doc.addSignature(signature, options)
            val output = ByteArrayOutputStream()
            val external = doc.saveIncrementalForExternalSigning(output)
            val content = external.content.use { it.readBytes() }
            return Prepared(doc, options, external, output, signedAttributes(sha256(content), certificate), certificate)
        } catch (e: Exception) {
            runCatching { doc.close() }
            throw e
        }
    }

    /** Checks the newest signature in [pdf]: byte ranges, message digest and the card's signature. */
    fun verify(pdf: ByteArray, certificate: X509Certificate): Boolean = runCatching {
        PDDocument.load(pdf).use { doc ->
            // The newest is the one whose byte ranges reach the end of the file, from its start.
            val sig = doc.signatureDictionaries.firstOrNull { d ->
                val r = d.byteRange
                r != null && r.size == 4 && r[0] == 0 && r[1] < r[2] && r[2].toLong() + r[3] == pdf.size.toLong()
            } ?: return false
            val signedContent = sig.getSignedContent(ByteArrayInputStream(pdf))
            // The /Contents slot is padded with zeros after the CMS; read just the CMS.
            val contents = sig.getContents(pdf).let { it.copyOf(derLength(it).coerceIn(0, it.size)) }
            val cms = CMSSignedData(CMSProcessableByteArray(signedContent), contents)
            val signer = cms.signerInfos.signers.singleOrNull() ?: return false
            val matches = signer.sid.match(JcaX509CertificateHolder(certificate))
            val ok = signer.verify(JcaSimpleSignerInfoVerifierBuilder().setProvider(BouncyCastleProvider()).build(certificate))
            matches && ok
        }
    }.getOrDefault(false)

    private fun signedAttributes(messageDigest: ByteArray, certificate: X509Certificate): DERSet {
        val issuerSerial = IssuerSerial(
            GeneralNames(GeneralName(X500Name.getInstance(certificate.issuerX500Principal.encoded))),
            ASN1Integer(certificate.serialNumber),
        )
        val v = ASN1EncodableVector()
        v.add(Attribute(CMSAttributes.contentType, DERSet(PKCSObjectIdentifiers.data)))
        v.add(Attribute(CMSAttributes.messageDigest, DERSet(DEROctetString(messageDigest))))
        v.add(Attribute(PKCSObjectIdentifiers.id_aa_signingCertificateV2, DERSet(SigningCertificateV2(arrayOf(ESSCertIDv2(sha256(certificate.encoded), issuerSerial))))))
        return DERSet(v)
    }

    /** The signature box: a template page whose signature widget carries the appearance and the place. */
    private fun boxTemplate(src: PDDocument, place: Place, box: SignatureBox): InputStream {
        val page = src.getPage(place.page)
        val geometry = PageGeometry(page)
        val (w, h) = geometry.shownSize(place)
        PDDocument().use { doc ->
            val tpl = PDPage(page.mediaBox)
            doc.addPage(tpl)
            val form = PDAcroForm(doc)
            doc.documentCatalog.acroForm = form
            val field = PDSignatureField(form)
            val widget = field.widgets[0]
            form.isSignaturesExist = true
            form.isAppendOnly = true
            form.cosObject.isDirect = true
            form.fields.add(field)
            widget.rectangle = geometry.rect(place)
            widget.page = tpl
            tpl.annotations.add(widget)

            val xobj = Placements.appearance(doc, w, h, box.lines, geometry, loadFont(doc))
            widget.appearance = PDAppearanceDictionary().apply {
                cosObject.isDirect = true
                setNormalAppearance(PDAppearanceStream(xobj.cosObject))
            }
            val out = ByteArrayOutputStream()
            doc.save(out)
            return ByteArrayInputStream(out.toByteArray())
        }
    }

    /** The app's own font, so Maltese letters (ħ, ġ, ż) print; the built-in Helvetica if that fails. */
    @android.annotation.SuppressLint("ResourceType") // a font file opens as a raw resource
    private fun loadFont(doc: PDDocument): PDFont =
        runCatching { app!!.resources.openRawResource(R.font.atkinson_next).use { PDType0Font.load(doc, it) } }
            .getOrElse { PDType1Font.HELVETICA }

    companion object {
        fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

        fun pssAlgorithm(salt: Int): AlgorithmIdentifier {
            val sha256 = AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256, DERNull.INSTANCE)
            val params = RSASSAPSSparams(
                sha256,
                AlgorithmIdentifier(PKCSObjectIdentifiers.id_mgf1, sha256),
                ASN1Integer(salt.toLong()),
                RSASSAPSSparams.DEFAULT_TRAILER_FIELD,
            )
            return AlgorithmIdentifier(PKCSObjectIdentifiers.id_RSASSA_PSS, params)
        }

        /**
         * The salt length the card used for RSASSA-PSS (SHA-256, MGF1 with SHA-256), or null if the
         * signature does not verify with any. 32 (the hash length) is the usual choice and tried first.
         */
        fun pssSaltLength(certificate: X509Certificate, data: ByteArray, signature: ByteArray): Int? {
            val bits = (certificate.publicKey as? java.security.interfaces.RSAPublicKey)?.modulus?.bitLength() ?: return null
            val keyBytes = (bits + 7) / 8
            val max = keyBytes - 32 - 2
            val order = (listOf(32, 0, 20, 64, max) + (0..max)).distinct().filter { it in 0..max }
            val provider = BouncyCastleProvider()
            return order.firstOrNull { salt ->
                runCatching {
                    Signature.getInstance("SHA256withRSAandMGF1", provider).run {
                        setParameter(PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, salt, 1))
                        initVerify(certificate.publicKey)
                        update(data)
                        verify(signature)
                    }
                }.getOrDefault(false)
            }
        }

        /** Name for /Name and the box: given name and surname from the certificate, else its common name. */
        fun holderName(certificate: X509Certificate): String {
            val name = X500Name.getInstance(certificate.subjectX500Principal.encoded)
            fun rdn(oid: org.bouncycastle.asn1.ASN1ObjectIdentifier) = name.getRDNs(oid).firstOrNull()?.first?.value?.toString()
            val given = rdn(org.bouncycastle.asn1.x500.style.BCStyle.GIVENNAME)
            val sur = rdn(org.bouncycastle.asn1.x500.style.BCStyle.SURNAME)
            return if (given != null && sur != null) "$given $sur" else dev.cardsigner.card.CertificateInfo.commonName(certificate.subjectX500Principal)
        }

        /** The length of the DER element at the start of [der] (tag, length and content), or its size if unreadable. */
        internal fun derLength(der: ByteArray): Int {
            if (der.size < 2) return der.size
            val first = der[1].toInt() and 0xFF
            if (first < 0x80) return 2 + first
            val n = first and 0x7F
            if (n == 0 || n > 4 || der.size < 2 + n) return der.size
            var len = 0
            for (i in 0 until n) len = (len shl 8) or (der[2 + i].toInt() and 0xFF)
            return 2 + n + len
        }
    }
}
