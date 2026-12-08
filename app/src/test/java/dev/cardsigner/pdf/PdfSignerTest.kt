package dev.cardsigner.pdf

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionJavaScript
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import dev.cardsigner.DemoSigner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Calendar

/** Signing a PDF on the phone (F3–F6) with the demo key, and the PDFs that are refused (F4). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PdfSignerTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val demo by lazy { DemoSigner(context) }
    private val certificate: X509Certificate by lazy {
        CertificateFactory.getInstance("X.509").generateCertificate(demo.certificate.inputStream()) as X509Certificate
    }

    private fun pdf(pages: Int = 2, change: (PDDocument) -> Unit = {}): ByteArray = PDDocument().use { doc ->
        repeat(pages) { doc.addPage(PDPage()) }
        change(doc)
        ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
    }

    private fun sign(bytes: ByteArray, placement: Placement? = null, box: SignatureBox? = SignatureBox(listOf("Demo", "demo signature, not valid", "2026-12-08 14:02"))): ByteArray {
        val signer = PdfSigner(context)
        val prepared = signer.prepare(bytes, certificate, Calendar.getInstance(), box, placement)
        return prepared.finish(demo.sign(prepared.hash))
    }

    private fun refusedFor(bytes: ByteArray): PdfProblem.Reason? = try {
        PdfCheck.inspect(bytes); null
    } catch (e: PdfProblem.Refused) {
        e.reason
    }

    @Test
    fun signsAndChecks() {
        val signed = sign(pdf())
        assertTrue(PdfSigner(context).verify(signed, certificate))
        java.io.File("build/pdfsigner-test.pdf").writeBytes(signed) // for checking with other tools
        PDDocument.load(signed).use { doc ->
            val sig = doc.signatureDictionaries.single()
            assertEquals("ETSI.CAdES.detached", sig.subFilter)
            assertEquals(2, doc.numberOfPages)
            assertEquals(1, doc.getPage(1).annotations.size) // the stamp, bottom right of the last page
        }
    }

    @Test
    fun invisibleSignature() {
        val signed = sign(pdf(), box = null)
        assertTrue(PdfSigner(context).verify(signed, certificate))
        PDDocument.load(signed).use { doc -> assertTrue(doc.pages.all { p -> p.annotations.none { it.rectangle.width > 0f } }) }
    }

    @Test
    fun aChangedByteFails() {
        val signed = sign(pdf())
        // In the signed part: the header's version, "%PDF-1.4" to "%PDF-1.5" (the signature slot itself isn't signed).
        val i = 7
        val bad = signed.copyOf().also { it[i] = (it[i] + 1).toByte() }
        assertFalse(PdfSigner(context).verify(bad, certificate))
    }

    /** A turned page: the stamp lands where it was put, as shown. */
    @Test
    fun placesOnATurnedPage() {
        val bytes = pdf(3) { it.getPage(1).rotation = 90 }
        val sizes = PdfCheck.inspect(bytes).sizes
        assertTrue(sizes[1].width > sizes[1].height)
        val place = Placement.bottomRight(1, sizes[1])
        val signed = sign(bytes, Placement(place))
        PDDocument.load(signed).use { doc ->
            val back = PageGeometry(doc.getPage(1)).place(1, doc.getPage(1).annotations.single().rectangle)
            assertEquals(place.x, back.x, 0.001f)
            assertEquals(place.y, back.y, 0.001f)
        }
    }

    /** A form with an empty signature field "Tenant": found, suggested and signed into. */
    @Test
    fun signsIntoTheFormsField() {
        val bytes = pdf(2) { doc ->
            val form = PDAcroForm(doc)
            doc.documentCatalog.acroForm = form
            val field = PDSignatureField(form)
            field.partialName = "Tenant"
            val widget = field.widgets[0]
            widget.rectangle = PDRectangle(350f, 100f, 180f, 50f)
            widget.page = doc.getPage(0)
            doc.getPage(0).annotations.add(widget)
            form.fields.add(field)
        }
        val inspection = PdfCheck.inspect(bytes)
        assertEquals("Tenant", inspection.fields.single().label)
        val placement = Placement.suggested(inspection.sizes, inspection.fields)!!
        assertEquals("Tenant", placement.field)
        val signed = sign(bytes, placement)
        PDDocument.load(signed).use { doc ->
            val field = doc.documentCatalog.acroForm.fieldTree.filterIsInstance<PDSignatureField>().single()
            assertTrue(field.signature != null)
        }
        // Signed once: the next signer sees the first, and the PDF is not refused.
        val again = PdfCheck.inspect(signed)
        assertEquals(listOf("Card Signer demo key (not a real signature)"), again.signers)
        assertTrue(again.fields.isEmpty())
        val twice = sign(signed)
        assertTrue(PdfSigner(context).verify(twice, certificate))
        java.io.File("build/pdfsigner-twice.pdf").writeBytes(twice)
        assertEquals(2, PDDocument.load(twice).use { it.signatureDictionaries.size })
    }

    @Test
    fun refusesScripts() {
        val bytes = pdf { doc -> doc.documentCatalog.openAction = PDActionJavaScript("app.alert('hi')") }
        assertEquals(PdfProblem.Reason.SCRIPT, refusedFor(bytes))
    }

    @Test
    fun refusesLayers() {
        val bytes = pdf { doc -> doc.documentCatalog.cosObject.setItem(COSName.getPDFName("OCProperties"), COSDictionary()) }
        assertEquals(PdfProblem.Reason.HIDDEN_PARTS, refusedFor(bytes))
    }

    @Test
    fun refusesAnnotationsNotShownOnScreen() {
        val bytes = pdf { doc ->
            val note = PDAnnotationText().apply { rectangle = PDRectangle(50f, 50f, 100f, 40f); isNoView = true; isPrinted = true }
            doc.getPage(0).annotations.add(note)
        }
        assertEquals(PdfProblem.Reason.HIDDEN_PARTS, refusedFor(bytes))
    }

    @Test
    fun refusesXfa() {
        val bytes = pdf { doc ->
            val form = PDAcroForm(doc)
            form.cosObject.setItem(COSName.getPDFName("XFA"), COSDictionary())
            doc.documentCatalog.acroForm = form
        }
        assertEquals(PdfProblem.Reason.XFA, refusedFor(bytes))
    }

    @Test
    fun refusesChangesAfterASignature() {
        val signed = sign(pdf())
        // Something appended after the signature, as an unsigned incremental update would be.
        val changed = signed + "\n1 0 obj\n<< >>\nendobj\n".toByteArray()
        assertEquals(PdfProblem.Reason.CHANGED_AFTER_SIGNING, refusedFor(changed))
        assertEquals(null, refusedFor(signed + "\r\n".toByteArray()))
    }

    @Test
    fun refusesAPassword() {
        val bytes = pdf { doc ->
            val policy = com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy("owner", "user", com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission())
            policy.encryptionKeyLength = 128
            doc.protect(policy)
        }
        assertEquals(PdfProblem.Reason.PROTECTED, refusedFor(bytes))
    }

    @Test
    fun notAPdf() {
        try {
            PdfCheck.inspect("hello".toByteArray()); fail()
        } catch (e: PdfProblem.NotAPdf) {
        }
    }

    @Test
    fun cleansNames() {
        assertEquals("Maria Borg", PdfCheck.clean("Maria‮ Borg\u0000"))
        assertEquals(60, PdfCheck.clean("x".repeat(100)).length)
    }

    @Test
    fun plainPdfPasses() {
        val inspection = PdfCheck.inspect(pdf(4))
        assertEquals(4, inspection.pages)
        assertTrue(inspection.signers.isEmpty())
    }
}
