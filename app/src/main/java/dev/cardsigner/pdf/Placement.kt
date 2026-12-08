package dev.cardsigner.pdf

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.util.Matrix

/*
 * Where the signature shows (mock F3), from Pluma's Placement.kt: one box, no extra places.
 */

/**
 * A box on a page, as fractions of the page as it is shown: upright, from the top left. Kept in
 * fractions so the screen and the PDF agree whatever the zoom.
 */
data class Place(val page: Int, val x: Float, val y: Float, val w: Float, val h: Float) {
    /** Moved by fractions of the page, staying on it. */
    fun moved(dx: Float, dy: Float) = copy(x = (x + dx).coerceIn(0f, 1f - w), y = (y + dy).coerceIn(0f, 1f - h))

    /** A corner pulled by (dx, dy): 0 top left, 1 top right, 2 bottom left, 3 bottom right; at least [minW]×[minH]. */
    fun resized(corner: Int, dx: Float, dy: Float, minW: Float, minH: Float): Place {
        var x1 = x; var y1 = y; var x2 = x + w; var y2 = y + h
        if (corner % 2 == 0) x1 += dx else x2 += dx
        if (corner < 2) y1 += dy else y2 += dy
        x1 = x1.coerceIn(0f, maxOf(0f, x2 - minW)); y1 = y1.coerceIn(0f, maxOf(0f, y2 - minH))
        x2 = x2.coerceIn(minOf(1f, x1 + minW), 1f); y2 = y2.coerceIn(minOf(1f, y1 + minH), 1f)
        return copy(x = x1, y = y1, w = x2 - x1, h = y2 - y1)
    }
}

/** The size of a page in points, as shown (with its rotation applied). */
data class PageSize(val width: Float, val height: Float)

/** An empty signature field of the form (mock F3b): its name, what it is called, and where it is. */
data class FormField(val name: String, val label: String, val place: Place)

/** Where the signature shows: a box on a page, in the form's own field when [field] is set. */
data class Placement(val main: Place, val field: String? = null) {
    companion object {
        /** The box's natural size in points (three lines). */
        const val MAIN_W = 210f
        const val MAIN_H = 49f
        private const val MARGIN = 36f

        /** A box of [w]×[h] points at the bottom right of [page]. */
        fun bottomRight(page: Int, size: PageSize, w: Float = MAIN_W, h: Float = MAIN_H): Place {
            val fw = (w / size.width).coerceAtMost(0.9f)
            val fh = (h / size.height).coerceAtMost(0.3f)
            return Place(page, (1f - fw - MARGIN / size.width).coerceAtLeast(0f), (1f - fh - MARGIN / size.height).coerceAtLeast(0f), fw, fh)
        }

        /** The suggestion: the form's first empty signature field, else the bottom right of the last page. */
        fun suggested(sizes: List<PageSize>, fields: List<FormField>): Placement? {
            fields.firstOrNull()?.let { return Placement(it.place, it.name) }
            val last = sizes.lastIndex.takeIf { it >= 0 } ?: return null
            return Placement(bottomRight(last, sizes[last]))
        }
    }
}

/** Turns places on a shown page into PDF coordinates and back, for any page rotation. */
internal class PageGeometry(page: PDPage) {
    private val crop: PDRectangle = page.cropBox
    val rotation: Int = ((page.rotation % 360) + 360) % 360
    private val w = crop.width
    private val h = crop.height

    val shown: PageSize get() = if (rotation == 90 || rotation == 270) PageSize(h, w) else PageSize(w, h)

    private fun toPdf(fx: Float, fy: Float): Pair<Float, Float> = when (rotation) {
        90 -> crop.lowerLeftX + fy * w to crop.lowerLeftY + fx * h
        180 -> crop.lowerLeftX + (1 - fx) * w to crop.lowerLeftY + fy * h
        270 -> crop.lowerLeftX + (1 - fy) * w to crop.lowerLeftY + (1 - fx) * h
        else -> crop.lowerLeftX + fx * w to crop.lowerLeftY + (1 - fy) * h
    }

    private fun fromPdf(x: Float, y: Float): Pair<Float, Float> {
        val u = (x - crop.lowerLeftX) / w
        val v = (y - crop.lowerLeftY) / h
        return when (rotation) {
            90 -> v to u
            180 -> 1 - u to v
            270 -> 1 - v to 1 - u
            else -> u to 1 - v
        }
    }

    fun rect(p: Place): PDRectangle {
        val (x1, y1) = toPdf(p.x, p.y)
        val (x2, y2) = toPdf(p.x + p.w, p.y + p.h)
        return PDRectangle(minOf(x1, x2), minOf(y1, y2), kotlin.math.abs(x2 - x1), kotlin.math.abs(y2 - y1))
    }

    fun place(page: Int, r: PDRectangle): Place {
        val (u1, v1) = fromPdf(r.lowerLeftX, r.lowerLeftY)
        val (u2, v2) = fromPdf(r.upperRightX, r.upperRightY)
        return Place(page, minOf(u1, u2), minOf(v1, v2), kotlin.math.abs(u2 - u1), kotlin.math.abs(v2 - v1))
    }

    /** The box's size in points as shown (upright). */
    fun shownSize(p: Place): Pair<Float, Float> = p.w * shown.width to p.h * shown.height

    /** Turns an upright appearance so it reads upright on the rotated page. */
    val appearanceMatrix: Matrix get() = Matrix.getRotateInstance(Math.toRadians(rotation.toDouble()), 0f, 0f)
}

/** Reading and drawing the box in a PDF. */
internal object Placements {

    fun pageSizes(doc: PDDocument): List<PageSize> = doc.pages.map { PageGeometry(it).shown }

    /** The form's empty, visible signature fields, in page order. */
    fun emptyFields(doc: PDDocument): List<FormField> {
        val form = doc.documentCatalog.acroForm ?: return emptyList()
        return form.fieldTree.filterIsInstance<PDSignatureField>().filter { it.signature == null }.mapNotNull { f ->
            val widget = f.widgets.firstOrNull() ?: return@mapNotNull null
            val rect = widget.rectangle ?: return@mapNotNull null
            if (rect.width < 4 || rect.height < 4 || widget.isHidden || widget.isNoView) return@mapNotNull null
            val page = widget.page?.let { doc.pages.indexOf(it) }?.takeIf { it >= 0 }
                ?: doc.pages.indexOfFirst { p -> p.annotations.any { it.cosObject == widget.cosObject } }.takeIf { it >= 0 }
                ?: return@mapNotNull null
            val label = (f.alternateFieldName ?: f.partialName ?: f.fullyQualifiedName).trim()
            FormField(f.fullyQualifiedName, label, PageGeometry(doc.getPage(page)).place(page, rect))
        }.sortedWith(compareBy({ it.place.page }, { it.place.y }))
    }

    /**
     * The box's look as a form XObject: a light see-through fill, a thin border, and the lines of
     * text scaled to fit. Drawn upright at [width]×[height] points and turned with the page.
     */
    fun appearance(doc: PDDocument, width: Float, height: Float, lines: List<String>, geometry: PageGeometry?, font: PDFont): PDFormXObject {
        val xobj = PDFormXObject(doc).apply {
            resources = PDResources()
            bBox = PDRectangle(width, height)
            formType = 1
            geometry?.let { if (it.rotation != 0) setMatrix(it.appearanceMatrix.createAffineTransform()) }
        }
        val first = 8.5f
        val rest = 7.5f
        val naturalW = (lines.mapIndexed { i, l -> runCatching { font.getStringWidth(printable(l, font)) / 1000f * (if (i == 0) first else rest) }.getOrDefault(100f) }
            .maxOrNull() ?: 100f) + 16f
        val naturalH = 16f + 11f * lines.size
        val scale = minOf(width / naturalW, height / naturalH).coerceIn(0.4f, 2f)
        PDPageContentStream(doc, PDAppearanceStream(xobj.cosObject)).use { cs ->
            // A see-through fill: the box must never hide what is signed underneath it.
            cs.saveGraphicsState()
            cs.setGraphicsStateParameters(com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 0.45f })
            cs.setNonStrokingColor(0.88f, 0.92f, 0.99f)
            cs.addRect(0f, 0f, width, height); cs.fill()
            cs.restoreGraphicsState()
            cs.setStrokingColor(0.16f, 0.34f, 0.75f)
            cs.setLineWidth(0.8f)
            cs.addRect(0.4f, 0.4f, width - 0.8f, height - 0.8f); cs.stroke()
            // Text from the top left, scaled; vertically centred when there is room to spare.
            val used = naturalH * scale
            cs.saveGraphicsState()
            cs.transform(Matrix.getTranslateInstance(0f, maxOf(0f, (height - used) / 2)))
            cs.transform(Matrix.getScaleInstance(scale, scale))
            cs.setNonStrokingColor(0.09f, 0.14f, 0.25f)
            lines.forEachIndexed { i, line ->
                cs.beginText()
                cs.setFont(font, if (i == 0) first else rest)
                cs.newLineAtOffset(8f, naturalH - 14f - 11f * i)
                cs.showText(printable(line, font))
                cs.endText()
            }
            cs.restoreGraphicsState()
        }
        return xobj
    }

    fun printable(text: String, font: PDFont): String =
        text.map { c -> if (runCatching { font.encode(c.toString()) }.isSuccess) c else '?' }.joinToString("")
}
