package dev.cardsigner.pdf

/** A PDF opened to sign on this phone (mocks F2–F6): read once, kept in memory, never changed. */
class PdfDocument(val name: String, val bytes: ByteArray, val inspection: Inspection, val pages: PdfPages)
