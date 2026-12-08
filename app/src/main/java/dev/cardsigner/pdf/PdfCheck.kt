package dev.cardsigner.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.cms.CMSSignedData
import java.util.IdentityHashMap

/** Why a PDF can't be signed. */
sealed class PdfProblem(message: String) : Exception(message) {
    /** What every program must show the same way isn't certain (mock F4), or the PDF forbids signing. */
    class Refused(val reason: Reason) : PdfProblem("Refused: $reason")
    class NotAPdf(cause: Throwable? = null) : PdfProblem("Not a readable PDF: ${cause?.message}")
    /** The card's signature did not check out against its certificate. */
    class BadSignature : PdfProblem("The signature does not verify")

    enum class Reason {
        /** A password or restrictions. */
        PROTECTED,
        /** Certified so that no changes, signatures included, are allowed (DocMDP P=1). */
        NO_CHANGES,
        /** JavaScript anywhere. */
        SCRIPT,
        /** Actions that change fields or open other things: Launch, ImportData, ResetForm, Rendition. */
        ACTIONS,
        /** Optional content (layers), hide/show actions, annotations not shown on screen. */
        HIDDEN_PARTS,
        /** An XFA form, which draws itself. */
        XFA,
        /** Attached files: signed along, but not shown. */
        ATTACHMENTS,
        /** Bytes after the last signature: changes nobody signed. */
        CHANGED_AFTER_SIGNING,
        TOO_BIG,
    }
}

/** What the document screen (F3, F3b) needs from a PDF that may be signed. */
data class Inspection(val sizes: List<PageSize>, val fields: List<FormField>, val signers: List<String>) {
    val pages: Int get() = sizes.size
}

/**
 * "What you see is what you sign": a PDF is only signed when every program shows it the same
 * way as this phone does. Anything that can show something else (scripts, layers, hidden or
 * print-only parts, XFA, attachments, unsigned changes after a signature) is refused, not warned.
 */
object PdfCheck {

    /** Checks [pdf] and reads what the document screen needs; throws [PdfProblem]. */
    fun inspect(pdf: ByteArray): Inspection {
        val doc = try {
            PDDocument.load(pdf)
        } catch (e: InvalidPasswordException) {
            throw PdfProblem.Refused(PdfProblem.Reason.PROTECTED)
        } catch (e: Exception) {
            throw PdfProblem.NotAPdf(e)
        }
        doc.use {
            if (doc.isEncrypted) throw PdfProblem.Refused(PdfProblem.Reason.PROTECTED)
            if (doc.numberOfPages < 1) throw PdfProblem.NotAPdf()
            reason(doc, pdf)?.let { throw PdfProblem.Refused(it) }
            return Inspection(Placements.pageSizes(doc), Placements.emptyFields(doc), signers(doc, pdf))
        }
    }

    /** The first reason to refuse [doc], or null. */
    internal fun reason(doc: PDDocument, pdf: ByteArray): PdfProblem.Reason? {
        if (changesAllowed(doc) == 1) return PdfProblem.Reason.NO_CHANGES
        val catalog = doc.documentCatalog.cosObject
        if (catalog.containsKey(COSName.getPDFName("OCProperties"))) return PdfProblem.Reason.HIDDEN_PARTS
        val form = catalog.getDictionaryObject(COSName.ACRO_FORM) as? COSDictionary
        if (form?.containsKey(COSName.getPDFName("XFA")) == true || catalog.containsKey(COSName.getPDFName("NeedsRendering"))) return PdfProblem.Reason.XFA
        if (changedAfterSigning(doc, pdf)) return PdfProblem.Reason.CHANGED_AFTER_SIGNING
        return walk(doc.document.trailer)
    }

    /** Looks at every object reachable from the trailer, once each. */
    private fun walk(root: COSBase): PdfProblem.Reason? {
        val seen = IdentityHashMap<COSBase, Unit>()
        val todo = ArrayDeque<COSBase>().apply { add(root) }
        var found: PdfProblem.Reason? = null
        fun note(r: PdfProblem.Reason) { if (found == null || r.ordinal < found!!.ordinal) found = r }
        while (todo.isNotEmpty()) {
            val item = when (val b = todo.removeLast()) { is COSObject -> b.`object` ?: continue; else -> b }
            if (seen.put(item, Unit) != null) continue
            when (item) {
                is COSDictionary -> {
                    dictionaryReason(item)?.let(::note)
                    item.values.forEach { todo.add(it) }
                }
                is COSArray -> for (i in 0 until item.size()) item.get(i)?.let { todo.add(it) }
                else -> {}
            }
        }
        return found
    }

    private val JS = COSName.getPDFName("JS")
    private val S = COSName.getPDFName("S")
    private val EMBEDDED_FILES = COSName.getPDFName("EmbeddedFiles")
    private val SCRIPT = setOf("JavaScript")
    private val HIDE = setOf("Hide", "SetOCGState")
    private val ACTIONS = setOf("Launch", "ImportData", "ResetForm", "Rendition", "Movie", "Sound", "GoToE")

    private fun dictionaryReason(d: COSDictionary): PdfProblem.Reason? {
        if (d.containsKey(JS)) return PdfProblem.Reason.SCRIPT
        when ((d.getDictionaryObject(S) as? COSName)?.name) {
            in SCRIPT -> return PdfProblem.Reason.SCRIPT
            in HIDE -> return PdfProblem.Reason.HIDDEN_PARTS
            in ACTIONS -> return PdfProblem.Reason.ACTIONS
        }
        if (d.containsKey(EMBEDDED_FILES)) return PdfProblem.Reason.ATTACHMENTS
        val subtype = (d.getDictionaryObject(COSName.SUBTYPE) as? COSName)?.name
        if (subtype == "FileAttachment" || subtype == "RichMedia" || subtype == "3D") return PdfProblem.Reason.ATTACHMENTS
        // An annotation printed but not shown on screen, or shown only while the mouse is over it.
        if (d.containsKey(COSName.RECT) && subtype != null) {
            val flags = d.getInt(COSName.F, 0)
            if (flags and (NO_VIEW or TOGGLE_NO_VIEW) != 0 && flags and HIDDEN == 0) return PdfProblem.Reason.HIDDEN_PARTS
        }
        return null
    }

    private const val HIDDEN = 2
    private const val NO_VIEW = 32
    private const val TOGGLE_NO_VIEW = 256

    /** Something after the end of the last signature other than white space: changes nobody signed. */
    private fun changedAfterSigning(doc: PDDocument, pdf: ByteArray): Boolean {
        val ends = doc.signatureDictionaries.mapNotNull { s ->
            s.byteRange?.takeIf { it.size == 4 }?.let { it[2].toLong() + it[3] }
        }
        if (ends.isEmpty()) return false
        val end = ends.max()
        if (end > pdf.size) return true
        for (i in end.toInt() until pdf.size) if (pdf[i].toInt() !in WHITE_SPACE) return true
        return false
    }

    private val WHITE_SPACE = setOf(0, 9, 10, 12, 13, 32)

    /** The names of those who signed already (F3b): from each signature's certificate, else its /Name. */
    private fun signers(doc: PDDocument, pdf: ByteArray): List<String> = doc.signatureDictionaries.mapNotNull { s ->
        val fromCertificate = runCatching {
            val contents = s.getContents(pdf).let { it.copyOf(PdfSigner.derLength(it).coerceIn(0, it.size)) }
            val cms = CMSSignedData(contents)
            val signer = cms.signerInfos.signers.first()
            @Suppress("UNCHECKED_CAST")
            val holder = (cms.certificates as org.bouncycastle.util.Store<org.bouncycastle.cert.X509CertificateHolder>)
                .getMatches(null).first { signer.sid.match(it) }
            val name = X500Name.getInstance(holder.subject.encoded)
            fun rdn(oid: org.bouncycastle.asn1.ASN1ObjectIdentifier) = name.getRDNs(oid).firstOrNull()?.first?.value?.toString()
            val given = rdn(BCStyle.GIVENNAME); val sur = rdn(BCStyle.SURNAME)
            if (given != null && sur != null) "$given $sur" else rdn(BCStyle.CN)
        }.getOrNull()
        (fromCertificate ?: s.name)?.let(::clean)?.takeIf { it.isNotBlank() }
    }

    /** No control or direction characters from a PDF on the screen; at most 60 characters. */
    internal fun clean(text: String): String =
        text.filterNot { Character.getType(it) == Character.CONTROL.toInt() || Character.getType(it) == Character.FORMAT.toInt() }.trim().take(60)

    /**
     * The strictest of: the certification (DocMDP) and the locks of signed signature fields
     * (/Lock /P, PDF 2.0). 1: no changes, 2: forms and signing, 3: also comments; null: no limit.
     */
    fun changesAllowed(doc: PDDocument): Int? {
        val locks = runCatching {
            doc.documentCatalog.acroForm?.fieldTree?.filterIsInstance<com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField>()
                ?.filter { it.signature != null }
                ?.mapNotNull { f -> (f.cosObject.getDictionaryObject(COSName.getPDFName("Lock")) as? COSDictionary)?.getInt(COSName.P, -1)?.takeIf { it in 1..3 } }
        }.getOrNull().orEmpty()
        return (listOfNotNull(docMdpPermission(doc)) + locks).minOrNull()
    }

    /** DocMDP permission of a certified PDF (1: no changes, 2: forms and signing, 3: also comments), or null. */
    private fun docMdpPermission(doc: PDDocument): Int? {
        val perms = doc.documentCatalog.cosObject.getDictionaryObject(COSName.PERMS) as? COSDictionary ?: return null
        val sig = perms.getDictionaryObject(COSName.DOCMDP) as? COSDictionary ?: return null
        val refs = sig.getDictionaryObject(COSName.getPDFName("Reference")) as? COSArray ?: return null
        for (i in 0 until refs.size()) {
            val ref = refs.getObject(i) as? COSDictionary ?: continue
            if (ref.getDictionaryObject(COSName.getPDFName("TransformMethod")) != COSName.DOCMDP) continue
            val params = ref.getDictionaryObject(COSName.getPDFName("TransformParams")) as? COSDictionary ?: return 2
            return params.getInt(COSName.P, 2)
        }
        return null
    }
}
