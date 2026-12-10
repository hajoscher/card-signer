package dev.cardsigner

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.nfc.Tag
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.cardsigner.card.CardPin
import dev.cardsigner.card.CardReadError
import dev.cardsigner.card.CardSigner
import dev.cardsigner.card.CertificateInfo
import dev.cardsigner.card.NewPinRefused
import dev.cardsigner.card.NoSigningKey
import dev.cardsigner.card.OtherCard
import dev.cardsigner.card.PinChange
import dev.cardsigner.card.PinChangeFailed
import dev.cardsigner.card.PinError
import dev.cardsigner.card.SignStep
import dev.cardsigner.link.Conversation
import dev.cardsigner.link.Ended
import dev.cardsigner.link.FromComputer
import dev.cardsigner.link.LinkError
import dev.cardsigner.link.QrCode
import dev.cardsigner.i18n.L
import dev.cardsigner.pdf.Inspection
import dev.cardsigner.pdf.PdfCheck
import dev.cardsigner.pdf.PdfDocument
import dev.cardsigner.pdf.PdfPages
import dev.cardsigner.pdf.PdfProblem
import dev.cardsigner.pdf.PdfSigner
import dev.cardsigner.pdf.Place
import dev.cardsigner.pdf.Placement
import dev.cardsigner.pdf.SignatureBox
import java.security.cert.X509Certificate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Where the app is (mocks S1–S13). */
sealed interface Stage {
    data object Home : Stage
    data class Scan(val refused: Boolean = false) : Stage
    data class Connecting(val computer: String) : Stage
    data object BluetoothOff : Stage
    data object BluetoothDenied : Stage
    data class NotFound(val computer: String) : Stage
    data class Request(val computer: String, val r: FromComputer.Request) : Stage
    /** [pdf]: for a PDF on this phone (F5), else for a computer. */
    data class Can(val wrong: Boolean = false, val pdf: Boolean = false) : Stage
    /** [index]: the signature this PIN is for; [once]: one PIN for all that are left. */
    data class Pin(val index: Int, val total: Int, val once: Boolean, val triesLeft: Int? = null, val unsure: Boolean = false, val alreadySigned: Int = 0, val demo: Boolean = false, val pdf: Boolean = false) : Stage
    /** [demo]: the demo key signs, no card (DM3). [pdf]: the name of the PDF signed on this phone. */
    data class Tap(val step: SignStep? = null, val current: Int, val total: Int, val certificateSent: Boolean, val busy: Boolean = false, val demo: Boolean = false, val pdf: String? = null) : Stage
    data class Done(val computer: String, val title: String, val count: Int, val qualified: Boolean, val issuer: String, val demo: Boolean = false) : Stage
    data class Problem(val kind: Kind, val signed: Int = 0, val total: Int = 0, val code: String? = null, val pdf: Boolean = false) : Stage {
        enum class Kind { LOST, WRONG_COMPUTER, STOPPED, MOVED, NO_KEY, OTHER_CARD, LOCKED, BAD_SIGNATURE, NOT_SAVED, OTHER }
    }

    // Signing a PDF on this phone (mocks F1–F7)
    data object Opening : Stage
    /** F3: [page] is shown, [seen] the pages looked at; [placement] null: no visible stamp. */
    data class Document(val page: Int, val seen: Set<Int>, val placement: Placement?) : Stage
    /** F4: [reason] null when it isn't a PDF this phone can read. */
    data class Refused(val name: String, val reason: PdfProblem.Reason?) : Stage
    /** F6, F7. */
    data class Signed(val name: String, val pages: Int, val qualified: Boolean, val signer: String, val issuer: String, val time: Long, val demo: Boolean) : Stage
    data object Settings : Stage
    data object PinSetting : Stage
    /** L2: the app's licence and its libraries'. */
    data object Licences : Stage
    /** L3: one entry of L2 ("app" for Card Signer itself). */
    data class Licence(val id: String) : Stage

    // Changing a PIN (mocks P1–P7). [ChangeChoose]'s answers only set the words of the next screens.
    data class ChangeChoose(val which: CardPin = CardPin.SIGNATURE, val fromLetter: Boolean = true) : Stage
    data class ChangeCan(val wrong: Boolean = false) : Stage
    /** One entry: the PIN now, the new one, or the new one again; with why the new one is asked again. */
    data class ChangeEntry(
        val kind: Kind, val which: CardPin, val fromLetter: Boolean, val range: IntRange = PinRules.DEFAULT_RANGE,
        val mismatch: Boolean = false, val tooEasy: Boolean = false, val refused: Boolean = false, val outOfRange: Boolean = false,
    ) : Stage {
        enum class Kind { OLD, NEW, AGAIN }
    }
    data class ChangeTap(val found: Boolean = false, val busy: Boolean = false) : Stage
    data class ChangeDone(val which: CardPin) : Stage
    data class ChangeProblem(val kind: Kind, val which: CardPin, val fromLetter: Boolean, val triesLeft: Int = 0, val sw: String? = null) : Stage {
        enum class Kind { WRONG, LOCKED, UNSURE, MOVED, NO_KEY, OTHER }
    }
}

/**
 * One signing request at a time: the Bluetooth conversation, the person's answers and the card.
 *
 * The CAN and the PINs live in memory only, for this request, and are wiped when it ends. A PIN
 * goes to the card once per signature; with "once per request" (S13) the one typed PIN goes before
 * each signature of this request. A refused or unclear PIN is never sent again without the person
 * typing it again. Nothing about the person or the document is logged.
 */
class SignerFlow(private val app: Context) {
    var stage by mutableStateOf<Stage>(Stage.Home)
        private set

    val settings = Settings(app)
    private val main = Handler(Looper.getMainLooper())
    private var conversation: Conversation? = null
    private var qrText: String? = null
    private var computer = ""
    private var request: FromComputer.Request? = null
    private var connected = false

    private var can: String? = null
    /** CAN 000000: the demo key signs (DemoSigner). */
    private val demo get() = can == DemoSigner.CAN
    private val pins = mutableListOf<CharArray>()
    private var once = false
    /** Signatures the computer has; the next one is number [signed]. */
    @Volatile private var signed = 0
    @Volatile private var certificateSent = false
    @Volatile private var certificate: X509Certificate? = null
    private val hashes = mutableMapOf<Int, ByteArray>()
    private val busy = AtomicBoolean(false)
    /** This phone ended the session on purpose and already chose the screen. */
    @Volatile private var endedHere = false

    /** The PDF being signed on this phone (F2–F6); null when signing for a computer. */
    var document: PdfDocument? = null
        private set
    /** The document screen as the person left it for the card number: where the stamp goes. */
    private var documentView: Stage.Document? = null
    private val pdfSigner by lazy { PdfSigner(app) }
    /** The signed copy in Downloads (F6), for Open and Share. */
    var signedUri: Uri? = null
        private set
    private var opening = 0
    private val isPdf get() = document != null

    /** How many signatures this request makes: one for a PDF on this phone. */
    private fun total(): Int = if (isPdf) 1 else request?.signatures ?: 0

    // ── S1, S2 ──

    /** Only the dev build signs for a computer (see app/build.gradle.kts). */
    fun scan() { if (BuildConfig.COMPUTER_LINK) stage = Stage.Scan() }
    fun openSettings() { stage = Stage.Settings }
    fun openLicences() { stage = Stage.Licences }
    fun openLicence(id: String) { stage = Stage.Licence(id) }
    fun openPinSetting() { stage = Stage.PinSetting }

    /** A code from the camera (or adb in debug builds). True if it is a Card Signer code. */
    fun scanned(text: String): Boolean {
        if (!BuildConfig.COMPUTER_LINK) return false
        val ok = runCatching { QrCode.parse(text) }.isSuccess
        if (!ok) { if (stage is Stage.Scan) stage = Stage.Scan(refused = true); return false }
        qrText = text
        return true
    }

    /** The activity checked the permission and that Bluetooth is on. */
    fun connect() {
        val qr = qrText ?: return
        endSession()
        val c = try {
            Conversation(app, qr, "${dev.cardsigner.i18n.L.appName} ${BuildConfig.VERSION_NAME}", events)
        } catch (e: LinkError) {
            stage = Stage.Scan(refused = true); return
        }
        conversation = c
        computer = c.computerName
        connected = false
        endedHere = false
        stage = Stage.Connecting(computer)
        c.start()
        val mine = c
        main.postDelayed({
            if (conversation === mine && stage is Stage.Connecting) {
                mine.stop()
                stage = Stage.NotFound(computer)
            }
        }, CONNECT_TIMEOUT_MS)
    }

    fun bluetoothOff() { stage = Stage.BluetoothOff }
    fun bluetoothDenied() { stage = Stage.BluetoothDenied }

    private val events = object : Conversation.Events {
        override fun onConnected(computer: String) = main.post { connected = true }.let {}
        override fun onRequest(request: FromComputer.Request) = main.post {
            this@SignerFlow.request = request
            signed = 0; certificateSent = false; certificate = null; hashes.clear()
            stage = Stage.Request(computer, request)
        }.let {}
        override fun onEnded(how: Ended) = main.post { ended(how) }.let {}
    }

    private fun ended(how: Ended) {
        val total = request?.signatures ?: 0
        when {
            how is Ended.Done -> {
                val cert = certificate
                val r = request
                if (cert != null && r != null) {
                    settings.addRecent(Recent(r.title, how.signed, computer, System.currentTimeMillis(), demo))
                    stage = Stage.Done(computer, r.title, how.signed, CertificateInfo.isQualifiedSignature(cert), CertificateInfo.commonName(cert.issuerX500Principal), demo)
                } else stage = Stage.Home
                clearSecrets()
            }
            how is Ended.Declined -> { clearSecrets(); stage = Stage.Home }
            endedHere -> clearSecrets() // the screen is already chosen
            how is Ended.Failed && how.code == "bad_message" && !connected -> { clearSecrets(); stage = Stage.Problem(Stage.Problem.Kind.WRONG_COMPUTER) }
            how is Ended.Lost && how.reason == "bluetooth_off" && !connected -> { clearSecrets(); stage = Stage.BluetoothOff }
            how is Ended.Stopped -> { clearSecrets(); stage = Stage.Problem(Stage.Problem.Kind.STOPPED, signed, total, how.code) }
            stage is Stage.Done || stage is Stage.Home || stage is Stage.NotFound -> {}
            else -> { clearSecrets(); stage = Stage.Problem(Stage.Problem.Kind.LOST, signed, total) }
        }
    }

    // ── S4 ──

    fun decline() {
        endedHere = true
        conversation?.decline()
        clearSecrets()
        stage = Stage.Home
    }

    fun accept() { stage = Stage.Can() }

    // ── CAN and PIN ──

    fun canEntered(number: String) {
        if (stage is Stage.ChangeCan) return changeCan(number)
        can = number
        once = settings.pinOnce && !isPdf
        val total = total().takeIf { it > 0 } ?: return
        stage = if (pinsComplete()) tapStage()
        else Stage.Pin(signed + pins.size, total, once && total - signed > 1, alreadySigned = signed, demo = demo, pdf = isPdf)
    }

    private fun tapStage() = Stage.Tap(current = signed, total = total(), certificateSent = certificateSent, demo = demo, pdf = document?.name)

    private fun pinsNeeded(): Int {
        val total = total()
        return if (once) minOf(1, total - signed) else total - signed
    }

    private fun pinsComplete() = pins.isNotEmpty() && pins.size == pinsNeeded()

    fun pinEntered(pin: CharArray) {
        val total = total().takeIf { it > 0 } ?: return pin.fill('0')
        pins += pin
        stage = if (pinsComplete()) tapStage()
        else Stage.Pin(signed + pins.size, total, false, alreadySigned = signed, demo = demo, pdf = isPdf)
    }

    // ── S6: the card ──

    fun onTag(tag: Tag) {
        when (stage) {
            is Stage.Tap -> run(tag)
            is Stage.ChangeTap -> runChange(tag)
            else -> {}
        }
    }

    /** Demo mode: the demo key signs as soon as the tap screen shows, no card needed. */
    fun demoStart() {
        if (demo && stage is Stage.Tap) run(null)
    }

    private fun run(tag: Tag?) {
        if (isPdf) return runPdf(tag)
        val s = stage as? Stage.Tap ?: return
        if (s.busy || !busy.compareAndSet(false, true)) return
        val c = conversation ?: return busy.set(false)
        val number = can ?: return busy.set(false)
        val total = request?.signatures ?: return busy.set(false)
        val first = signed
        val secrets = if (once) List(total - first) { pins[0].copyOf() } else pins.map { it.copyOf() }
        stage = s.copy(busy = true)
        thread(name = "card") {
            try {
                val onStep: (SignStep, Int) -> Unit = { step, i ->
                    main.post { (stage as? Stage.Tap)?.let { stage = it.copy(step = step, current = i, certificateSent = certificateSent) } }
                }
                val hashFor: (Int, X509Certificate) -> ByteArray = { i, cert ->
                    if (!certificateSent) {
                        certificate = cert
                        c.sendCertificate(cert.encoded)
                        certificateSent = true
                    }
                    synchronized(hashes) { hashes[i] } ?: c.nextHash(i).also { synchronized(hashes) { hashes[i] = it } }
                }
                val onSignature: (Int, ByteArray) -> Unit = { i, sig -> c.sendSignature(i, sig); signed = i + 1 }
                if (tag == null) {
                    val key = DemoSigner(app)
                    val cert = java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(key.certificate.inputStream()) as X509Certificate
                    for (i in first until total) { onStep(SignStep.PIN_OK, i); onSignature(i, key.sign(hashFor(i, cert))); onStep(SignStep.SIGNED, i) }
                    secrets.forEach { it.fill('0') }
                } else {
                    CardSigner().signEach(tag, number, secrets, onStep, hashFor, onSignature, first, certificate.takeIf { certificateSent })
                }
                main.post { endedHere = false; c.finish() } // S7 comes with Ended.Done
            } catch (e: Throwable) {
                if (BuildConfig.DEBUG) android.util.Log.d("SignerFlow", "stopped: ${e.javaClass.simpleName}")
                main.post { failed(e, c, total) }
            } finally {
                secrets.forEach { it.fill('0') }
                busy.set(false)
            }
        }
    }

    /** [c]: the computer's conversation; null for a PDF on this phone. */
    private fun failed(e: Throwable, c: Conversation?, total: Int) {
        val pdf = c == null
        fun problem(kind: Stage.Problem.Kind, code: String) {
            endedHere = true
            c?.fail(code)
            clearSecrets()
            stage = Stage.Problem(kind, signed, total, pdf = pdf)
        }
        val left = total - signed
        when (e) {
            // Nothing more went to the card than the person typed; they type again.
            is PinError.Wrong -> { clearPins(); stage = Stage.Pin(signed, total, once && left > 1, triesLeft = e.triesLeft, alreadySigned = signed, demo = demo, pdf = pdf) }
            is PinError.Unsure -> { clearPins(); stage = Stage.Pin(signed, total, once && left > 1, unsure = true, alreadySigned = signed, demo = demo, pdf = pdf) }
            is PinError.Locked -> problem(Stage.Problem.Kind.LOCKED, "pin_locked")
            is CardReadError.WrongCan -> { can = null; stage = Stage.Can(wrong = true, pdf = pdf) }
            // The PINs stay for "Try again": as in Pluma, the person taps again.
            is CardReadError.CardMoved -> stage = Stage.Problem(Stage.Problem.Kind.MOVED, signed, total, pdf = pdf)
            is OtherCard -> stage = Stage.Problem(Stage.Problem.Kind.OTHER_CARD, signed, total, pdf = pdf)
            is NoSigningKey, is CardReadError.NotSupported -> problem(Stage.Problem.Kind.NO_KEY, "no_signing_key")
            is LinkError -> if (stage !is Stage.Problem) problem(Stage.Problem.Kind.LOST, e.code)
            // Checked when the PDF was opened; PDFBox refusing only now still gets F4.
            is PdfProblem.Refused -> { val name = document?.name.orEmpty(); clearSecrets(); closeDocument(); stage = Stage.Refused(name, e.reason) }
            is PdfProblem.NotAPdf -> { val name = document?.name.orEmpty(); clearSecrets(); closeDocument(); stage = Stage.Refused(name, null) }
            is PdfProblem.BadSignature -> problem(Stage.Problem.Kind.BAD_SIGNATURE, "card_error")
            is NotSaved -> problem(Stage.Problem.Kind.NOT_SAVED, "card_error")
            else -> problem(Stage.Problem.Kind.OTHER, "card_error")
        }
    }

    /** "Try again" after the card moved or was another card: the same PINs, a new tap. */
    fun tapAgain() {
        if (total() == 0) return
        stage = tapStage()
    }

    // ── Signing a PDF on this phone (mocks F2–F7) ──

    /** "Sign a PDF" or a PDF from another app (F2): read once, checked, then shown (F3) or refused (F4). */
    fun openPdf(uri: Uri) {
        close()
        val mine = ++opening
        stage = Stage.Opening
        thread(name = "pdf") {
            val loaded = load(uri)
            main.post {
                val d = loaded.result as? PdfDocument
                if (mine != opening || stage != Stage.Opening) { d?.pages?.close(); return@post }
                when (val r = loaded.result) {
                    is PdfDocument -> {
                        document = r
                        stage = Stage.Document(0, setOf(0), Placement.suggested(r.inspection.sizes, r.inspection.fields))
                    }
                    is PdfProblem.Refused -> stage = Stage.Refused(loaded.name, r.reason)
                    else -> stage = Stage.Refused(loaded.name, null)
                }
            }
        }
    }

    private class Loaded(val name: String, val result: Any)

    /** Off the main thread. Android's renderer and PDFBox must agree on the pages, or it isn't signed. */
    private fun load(uri: Uri): Loaded {
        val resolver = app.contentResolver
        var name = "document.pdf"
        var size = -1L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        name = PdfCheck.clean(name).ifBlank { "document.pdf" }
        return try {
            pdfSigner // PDFBox's resources, once
            if (size > MAX_PDF_BYTES) throw PdfProblem.Refused(PdfProblem.Reason.TOO_BIG)
            val bytes = resolver.openInputStream(uri)?.use { readAtMost(it, MAX_PDF_BYTES + 1) } ?: throw PdfProblem.NotAPdf()
            if (bytes.size > MAX_PDF_BYTES) throw PdfProblem.Refused(PdfProblem.Reason.TOO_BIG)
            val inspection: Inspection = PdfCheck.inspect(bytes)
            val pages = PdfPages.open(app.cacheDir, bytes) ?: throw PdfProblem.NotAPdf()
            if (pages.count != inspection.pages) { pages.close(); throw PdfProblem.NotAPdf() }
            Loaded(name, PdfDocument(name, bytes, inspection, pages))
        } catch (e: Throwable) {
            if (BuildConfig.DEBUG) android.util.Log.d("SignerFlow", "PDF not opened: ${e.javaClass.simpleName}: ${e.message}")
            Loaded(name, e)
        }
    }

    private fun readAtMost(input: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (out.size() < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** F3: another page; it counts as seen. */
    fun showPage(page: Int) {
        val s = stage as? Stage.Document ?: return
        if (page in 0 until (document?.inspection?.pages ?: 0)) stage = s.copy(page = page, seen = s.seen + page)
    }

    /** The stamp moved or resized. */
    fun movePlace(place: Place) {
        val s = stage as? Stage.Document ?: return
        if (s.placement?.field == null) stage = s.copy(placement = Placement(place))
    }

    /** A tap on the page: the stamp goes there, centred on ([fx], [fy]), out of a form's field if it was in one. */
    fun placeAt(page: Int, fx: Float, fy: Float) {
        val s = stage as? Stage.Document ?: return
        val size = document?.inspection?.sizes?.getOrNull(page) ?: return
        val box = Placement.bottomRight(page, size)
        val w = s.placement?.main?.takeIf { it.page == page && s.placement.field == null }?.w ?: box.w
        val h = s.placement?.main?.takeIf { it.page == page && s.placement.field == null }?.h ?: box.h
        stage = s.copy(placement = Placement(Place(page, (fx - w / 2).coerceIn(0f, 1f - w), (fy - h / 2).coerceIn(0f, 1f - h), w, h)))
    }

    /** The bin: no visible stamp. */
    fun removePlace() {
        val s = stage as? Stage.Document ?: return
        stage = s.copy(placement = null)
    }

    /** "Sign with my card": first to the next page not seen yet (F3b), then the card number. */
    fun signPdf() {
        val s = stage as? Stage.Document ?: return
        val pages = document?.inspection?.pages ?: return
        val unseen = (s.page + 1 until pages).firstOrNull { it !in s.seen } ?: (0 until pages).firstOrNull { it !in s.seen }
        if (unseen != null) return showPage(unseen)
        documentView = s
        signed = 0; certificateSent = false; certificate = null
        stage = Stage.Can(pdf = true)
    }

    private fun runPdf(tag: Tag?) {
        val s = stage as? Stage.Tap ?: return
        if (s.busy || !busy.compareAndSet(false, true)) return
        val d = document ?: return busy.set(false)
        val placement = documentView?.placement
        val number = can ?: return busy.set(false)
        val secrets = pins.take(1).map { it.copyOf() }
        if (secrets.isEmpty()) return busy.set(false)
        val isDemo = demo
        stage = s.copy(busy = true)
        thread(name = "card") {
            var prepared: PdfSigner.Prepared? = null
            try {
                val time = Calendar.getInstance()
                val onStep: (SignStep, Int) -> Unit = { step, _ ->
                    main.post { (stage as? Stage.Tap)?.let { stage = it.copy(step = step) } }
                }
                // Called once the card took the PIN: the PDF gets its signature place and its hash.
                val hashFor: (Int, X509Certificate) -> ByteArray = { _, cert ->
                    prepared?.close()
                    pdfSigner.prepare(d.bytes, cert, time, placement?.let { box(cert, time, isDemo) }, placement).also { prepared = it }.hash
                }
                val (cert, signature) = if (tag == null) {
                    val key = DemoSigner(app)
                    val cert = java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(key.certificate.inputStream()) as X509Certificate
                    onStep(SignStep.FOUND, 0); onStep(SignStep.PIN_OK, 0)
                    val sig = key.sign(hashFor(0, cert))
                    cert to sig
                } else {
                    val result = CardSigner().signEach(tag, number, secrets, onStep, hashFor, { _, _ -> })
                    result.certificate to result.signatures.single()
                }
                onStep(SignStep.SIGNED, 0)
                val pdf = (prepared ?: error("Not prepared")).finish(signature)
                val (uri, savedName) = save(d.name, pdf, isDemo)
                val result = Stage.Signed(
                    name = savedName, pages = d.inspection.pages,
                    qualified = !isDemo && CertificateInfo.isQualifiedSignature(cert),
                    signer = PdfSigner.holderName(cert), issuer = CertificateInfo.commonName(cert.issuerX500Principal),
                    time = time.timeInMillis, demo = isDemo,
                )
                settings.addRecent(Recent(savedName, 1, "", time.timeInMillis, isDemo, onPhone = true))
                main.post {
                    clearSecrets(); closeDocument()
                    signedUri = uri
                    stage = result
                }
            } catch (e: Throwable) {
                prepared?.close()
                if (BuildConfig.DEBUG) android.util.Log.d("SignerFlow", "PDF signing stopped: ${e.javaClass.simpleName}")
                main.post { failed(e, null, 1) }
            } finally {
                secrets.forEach { it.fill('0') }
                busy.set(false)
            }
        }
    }

    /** The visible stamp: who, when, and what kind of signature. */
    private fun box(cert: X509Certificate, time: Calendar, demo: Boolean): SignatureBox {
        val zoned = time.toInstant().atZone(ZoneId.systemDefault())
        val kind = L.s(when { demo -> R.string.box_demo; CertificateInfo.isQualifiedSignature(cert) -> R.string.box_qualified; else -> R.string.box_advanced })
        return SignatureBox(listOf(
            PdfSigner.holderName(cert),
            kind,
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(zoned),
        ))
    }

    private class NotSaved(cause: Throwable) : Exception(cause)

    /** "Lease agreement (signed).pdf" in Downloads; the name Android gave it (it adds " (1)" when taken). */
    private fun save(original: String, pdf: ByteArray, demo: Boolean): Pair<Uri, String> {
        val base = (if (original.endsWith(".pdf", ignoreCase = true)) original.dropLast(4) else original)
            .replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(80).ifBlank { "document" }
        val name = L.s(if (demo) R.string.saved_name_demo else R.string.saved_name, base)
        val resolver = app.contentResolver
        var inserted: Uri? = null
        val uri = try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)?.also { inserted = it } ?: error("No place in Downloads")
            resolver.openOutputStream(uri)?.use { it.write(pdf) } ?: error("Not writable")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            uri
        } catch (e: Exception) {
            // No half-written "(signed)" file left in Downloads.
            inserted?.let { runCatching { resolver.delete(it, null, null) } }
            throw NotSaved(e)
        }
        val saved = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: name
        return uri to saved
    }

    private fun closeDocument() {
        document?.pages?.close()
        document = null
        documentView = null
    }

    // ── Changing a PIN (P1–P7) ──
    //
    // The CAN, the PIN now and the new PIN live in memory only until the change ends. The PIN now
    // goes to the card once, together with the new one; a refused or unclear change is never sent
    // again without the person typing again.

    private var change = Stage.ChangeChoose()
    private var oldPin: CharArray? = null
    private var newPin: CharArray? = null
    private val ranges = mutableMapOf<CardPin, IntRange>()

    fun openPinChange() { clearSecrets(); stage = Stage.ChangeChoose() }

    /** P1's Continue. */
    fun changeChosen(which: CardPin, fromLetter: Boolean) {
        change = Stage.ChangeChoose(which, fromLetter)
        stage = Stage.ChangeCan()
    }

    private fun entry(kind: Stage.ChangeEntry.Kind) =
        Stage.ChangeEntry(kind, change.which, change.fromLetter, ranges[change.which] ?: PinRules.DEFAULT_RANGE)

    private fun changeCan(number: String) {
        can = number
        // After a refused CAN the PINs typed are still here (none went to the card).
        stage = if (oldPin != null && newPin != null) Stage.ChangeTap() else entry(Stage.ChangeEntry.Kind.OLD)
    }

    /** P2–P4: one entry typed. */
    fun changeEntered(pin: CharArray) {
        val s = stage as? Stage.ChangeEntry ?: return pin.fill('0')
        when (s.kind) {
            Stage.ChangeEntry.Kind.OLD -> { oldPin?.fill('0'); oldPin = pin; stage = entry(Stage.ChangeEntry.Kind.NEW) }
            Stage.ChangeEntry.Kind.NEW -> {
                if (PinRules.tooEasy(pin) || pin.size !in s.range) { pin.fill('0'); stage = entry(Stage.ChangeEntry.Kind.NEW).copy(tooEasy = true); return }
                newPin?.fill('0'); newPin = pin
                stage = entry(Stage.ChangeEntry.Kind.AGAIN)
            }
            Stage.ChangeEntry.Kind.AGAIN -> {
                val same = newPin?.contentEquals(pin) == true
                pin.fill('0')
                if (same) stage = Stage.ChangeTap()
                else { newPin?.fill('0'); newPin = null; stage = entry(Stage.ChangeEntry.Kind.NEW).copy(mismatch = true) }
            }
        }
    }

    private fun runChange(tag: Tag) {
        val s = stage as? Stage.ChangeTap ?: return
        if (s.busy || !busy.compareAndSet(false, true)) return
        val number = can ?: return busy.set(false)
        val old = oldPin?.copyOf() ?: return busy.set(false)
        val new = newPin?.copyOf() ?: return busy.set(false).also { old.fill('0') }
        val which = change.which
        stage = s.copy(busy = true)
        thread(name = "card") {
            try {
                // changePins wipes both copies.
                CardSigner().changePins(tag, number, listOf(PinChange(which, old, new))) { step ->
                    if (step == null) main.post { (stage as? Stage.ChangeTap)?.let { stage = it.copy(found = true) } }
                }
                main.post { clearSecrets(); stage = Stage.ChangeDone(which) }
            } catch (e: Throwable) {
                if (BuildConfig.DEBUG) android.util.Log.d("SignerFlow", "PIN change stopped: ${e.javaClass.simpleName}/${(e as? PinChangeFailed)?.reason?.javaClass?.simpleName}")
                main.post { changeFailed(e) }
            } finally {
                old.fill('0'); new.fill('0')
                busy.set(false)
            }
        }
    }

    private fun changeFailed(e: Throwable) {
        val (which, letter) = change
        fun problem(kind: Stage.ChangeProblem.Kind, triesLeft: Int = 0, sw: String? = null) {
            stage = Stage.ChangeProblem(kind, which, letter, triesLeft, sw)
        }
        val reason = (e as? PinChangeFailed)?.reason ?: e
        when (reason) {
            // P6: the CAN stays for "Try again"; both PINs are typed again.
            is PinError.Wrong -> { clearChangePins(); problem(Stage.ChangeProblem.Kind.WRONG, reason.triesLeft) }
            is PinError.Locked -> { clearSecrets(); problem(Stage.ChangeProblem.Kind.LOCKED) }
            is PinError.Unsure -> { clearSecrets(); problem(Stage.ChangeProblem.Kind.UNSURE) }
            // The card didn't count the PIN now: it stays, and the new one is chosen again.
            is NewPinRefused -> {
                reason.range?.let { ranges[which] = it }
                newPin?.fill('0'); newPin = null
                stage = entry(Stage.ChangeEntry.Kind.NEW).copy(refused = reason.range == null, outOfRange = reason.range != null)
            }
            is CardReadError.WrongCan -> { can = null; stage = Stage.ChangeCan(wrong = true) }
            // Nothing was sent yet: the same PINs, a new tap.
            is CardReadError.CardMoved -> problem(Stage.ChangeProblem.Kind.MOVED)
            is NoSigningKey, is CardReadError.NotSupported -> { clearSecrets(); problem(Stage.ChangeProblem.Kind.NO_KEY) }
            else -> { clearSecrets(); problem(Stage.ChangeProblem.Kind.OTHER, sw = reason.message?.substringAfter("SW ", "")?.take(4)?.takeIf { it.isNotEmpty() }) }
        }
    }

    /** P6's and the moved card's "Try again". */
    fun changeAgain() {
        val s = stage as? Stage.ChangeProblem ?: return
        stage = when (s.kind) {
            Stage.ChangeProblem.Kind.WRONG -> if (can != null) entry(Stage.ChangeEntry.Kind.OLD) else Stage.ChangeCan()
            Stage.ChangeProblem.Kind.MOVED -> if (can != null && oldPin != null && newPin != null) Stage.ChangeTap() else Stage.ChangeCan()
            else -> return
        }
    }

    private fun endChange() { clearSecrets(); stage = Stage.Settings }

    private fun clearChangePins() {
        oldPin?.fill('0'); oldPin = null
        newPin?.fill('0'); newPin = null
    }

    // ── Back, close ──

    fun back() {
        when (val s = stage) {
            is Stage.Scan, Stage.Settings, is Stage.NotFound, Stage.BluetoothOff, Stage.BluetoothDenied -> { endSession(); stage = Stage.Home }
            Stage.PinSetting, Stage.Licences -> stage = Stage.Settings
            is Stage.Licence -> stage = Stage.Licences
            is Stage.ChangeChoose -> endChange()
            is Stage.ChangeCan -> { clearSecrets(); stage = change }
            is Stage.ChangeEntry -> when (s.kind) {
                Stage.ChangeEntry.Kind.OLD -> { clearSecrets(); stage = Stage.ChangeCan() }
                Stage.ChangeEntry.Kind.NEW -> { oldPin?.fill('0'); oldPin = null; stage = entry(Stage.ChangeEntry.Kind.OLD) }
                Stage.ChangeEntry.Kind.AGAIN -> { newPin?.fill('0'); newPin = null; stage = entry(Stage.ChangeEntry.Kind.NEW) }
            }
            is Stage.ChangeTap -> if (!s.busy) { newPin?.fill('0'); newPin = null; stage = entry(Stage.ChangeEntry.Kind.NEW) }
            is Stage.ChangeDone, is Stage.ChangeProblem -> endChange()
            is Stage.Connecting -> { endSession(); stage = Stage.Home }
            is Stage.Request -> decline()
            is Stage.Can -> if (s.pdf) { can = null; stage = documentView ?: return close() } else stage = Stage.Request(computer, request ?: return close())
            is Stage.Pin -> if (pins.isEmpty()) stage = Stage.Can(pdf = s.pdf) else { pins.removeAt(pins.lastIndex).fill('0'); stage = s.copy(index = s.index - 1, triesLeft = null, unsure = false) }
            is Stage.Tap -> if (!s.busy) { pins.removeLastOrNull()?.fill('0'); stage = Stage.Pin(signed + pins.size, s.total, once && s.total - signed > 1, alreadySigned = signed, demo = demo, pdf = s.pdf != null) }
            is Stage.Problem -> close()
            Stage.Opening, is Stage.Document, is Stage.Refused, is Stage.Signed -> close()
            is Stage.Done, Stage.Home -> stage = Stage.Home
        }
    }

    /** Ends whatever runs: tells a connected computer the person stopped. */
    fun close() {
        endSession()
        clearSecrets() // also a PIN change's, which has no session
        closeDocument()
        opening++ // a PDF still loading is dropped
        signedUri = null
        stage = Stage.Home
    }

    private fun endSession() {
        val c = conversation ?: return
        endedHere = true
        if (connected) c.cancel() else c.stop()
        conversation = null
        clearSecrets()
    }

    private fun clearPins() {
        pins.forEach { it.fill('0') }
        pins.clear()
    }

    private fun clearSecrets() {
        clearPins()
        clearChangePins()
        can = null
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 30_000L
        /** The largest PDF read (as Pluma). */
        const val MAX_PDF_BYTES = 40 * 1024 * 1024
    }
}
