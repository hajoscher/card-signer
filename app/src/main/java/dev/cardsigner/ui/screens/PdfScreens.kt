package dev.cardsigner.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cardsigner.R
import dev.cardsigner.Stage
import dev.cardsigner.i18n.L
import dev.cardsigner.pdf.PageSize
import dev.cardsigner.pdf.PdfDocument
import dev.cardsigner.pdf.PdfProblem
import dev.cardsigner.pdf.Place
import dev.cardsigner.pdf.Placement
import dev.cardsigner.ui.components.Banner
import dev.cardsigner.ui.components.BtnKind
import dev.cardsigner.ui.components.CenteredMessage
import dev.cardsigner.ui.components.IconBtn
import dev.cardsigner.ui.components.InfoRows
import dev.cardsigner.ui.components.NavBar
import dev.cardsigner.ui.components.PBtn
import dev.cardsigner.ui.components.PIcons
import dev.cardsigner.ui.components.ScreenColumn
import dev.cardsigner.ui.components.Tone
import dev.cardsigner.ui.components.ValueText
import dev.cardsigner.ui.theme.Pc
import dev.cardsigner.ui.theme.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/*
 * Signing a PDF on this phone (mocks F1–F7). What you see is what you sign: the pages are drawn
 * from the very bytes that are signed, and every page must have been shown before the card is asked.
 */

/** What the document screens can ask for. */
class PdfActions(
    val showPage: (Int) -> Unit,
    val move: (Place) -> Unit,
    val placeAt: (Int, Float, Float) -> Unit,
    val removePlace: () -> Unit,
    val sign: () -> Unit,
    val open: () -> Unit,
    val share: () -> Unit,
)

private val PageGround = Color(0xFFE4E8EE)

@Composable
fun OpeningScreen(a: Actions) = ScreenColumn {
    NavBar(L.s(R.string.pdf_title), leading = { IconBtn(PIcons.Cross, L.s(R.string.common_close), a.close) })
    Spacer(Modifier.weight(1f))
    Text(L.s(R.string.pdf_opening), style = Type.Body.copy(textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.weight(1f))
}

// ── F3, F3b ──

@Composable
fun DocumentScreen(s: Stage.Document, doc: PdfDocument, a: Actions, p: PdfActions) = ScreenColumn {
    val pages = doc.inspection.pages
    NavBar(L.s(R.string.pdf_title), leading = { IconBtn(PIcons.Cross, L.s(R.string.common_close), a.close) })
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
        Text(doc.name, style = Type.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(8.dp))
        Text(L.p(R.plurals.pdf_pages, pages) + " · " + sizeText(doc.bytes.size), style = Type.Small.copy(color = Pc.Ink3), maxLines = 1)
    }
    Column(
        Modifier.weight(1f).fillMaxWidth().padding(horizontal = 0.dp).clip(RoundedCornerShape(12.dp)).background(PageGround).padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Pager(s.page, pages, p.showPage)
        PageView(s, doc, p, Modifier.weight(1f).fillMaxWidth())
        if (pages > 1) PageStrip(pages, doc.inspection.sizes, s, p.showPage)
    }
    if (doc.inspection.signers.isNotEmpty()) {
        Banner(Tone.Ok, PIcons.Check, androidx.compose.ui.text.AnnotatedString(L.s(R.string.pdf_signed_by, names(doc.inspection.signers))), Modifier.padding(top = 8.dp))
    }
    // The note's line is always there, so nothing moves (F3b).
    val unseen = (0 until pages).filter { it !in s.seen }
    Row(Modifier.fillMaxWidth().height(36.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        val ok = unseen.isEmpty()
        Icon(if (ok) PIcons.Check else PIcons.Info, null, tint = if (ok) Pc.Ok else Pc.Warn, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        val text = when {
            !ok -> L.s(if (unseen.size == 1) R.string.pdf_not_seen_one else R.string.pdf_not_seen_many, names(unseen.map { "${it + 1}" }))
            pages == 1 -> L.s(R.string.pdf_one_seen)
            else -> L.s(R.string.pdf_all_seen, pages)
        }
        Text(text, style = Type.Small.copy(color = if (ok) Pc.Ok else Pc.Warn), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    PBtn(L.s(R.string.sign_with_my_card), p.sign, Modifier.fillMaxWidth())
}

/** "1, 2 and 3". */
private fun names(items: List<String>): String =
    if (items.size <= 1) items.joinToString() else L.s(R.string.pdf_and, items.dropLast(1).joinToString(", "), items.last())

private fun sizeText(bytes: Int): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024f / 1024f)
    else -> "${maxOf(1, bytes / 1024)} kB"
}

@Composable
private fun Pager(page: Int, pages: Int, onPage: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Arrow(PIcons.Back, L.s(R.string.pdf_previous), page > 0) { onPage(page - 1) }
        Text(L.s(R.string.pdf_page_of, page + 1, pages), style = Type.Small, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        Arrow(PIcons.Next, L.s(R.string.pdf_next), page < pages - 1) { onPage(page + 1) }
    }
}

@Composable
private fun Arrow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(32.dp, 28.dp).clip(RoundedCornerShape(6.dp)).background(Color.White)
            .border(1.dp, Pc.Line, RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = Pc.Ink2.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(16.dp)) }
}

/** The page as Android draws it, with the stamp; swipe for the next page, tap to put the stamp there. */
@Composable
private fun PageView(s: Stage.Document, doc: PdfDocument, p: PdfActions, modifier: Modifier) {
    val page = s.page
    val pages = doc.inspection.pages
    val size = doc.inspection.sizes.getOrNull(page) ?: PageSize(595f, 842f)
    val current by rememberUpdatedState(s)
    BoxWithConstraints(
        modifier.pointerInput(pages) {
            var total = 0f
            detectHorizontalDragGestures(onDragStart = { total = 0f }, onDragEnd = {
                val at = current.page
                if (total < -80f && at < pages - 1) p.showPage(at + 1)
                if (total > 80f && at > 0) p.showPage(at - 1)
            }) { c, dx -> c.consume(); total += dx }
        },
        contentAlignment = Alignment.Center,
    ) {
        val aspect = size.width / size.height
        val pw: Dp = if (maxWidth / maxHeight > aspect) maxHeight * aspect else maxWidth
        val ph: Dp = pw / aspect
        val density = LocalDensity.current
        val pxW = with(density) { pw.toPx() }
        val pxH = with(density) { ph.toPx() }
        val image by produceState<Bitmap?>(null, page, pxW.toInt()) {
            value = null
            value = withContext(Dispatchers.IO) { doc.pages.image(page, pxW.toInt().coerceIn(200, 2000)) }
        }
        Box(
            Modifier.size(pw, ph).shadow(2.dp).background(Color.White)
                .pointerInput(page, s.placement) {
                    detectTapGestures { o -> p.placeAt(page, o.x / pxW, o.y / pxH) }
                },
        ) {
            image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
            val placement = s.placement
            if (placement != null && placement.main.page == page) {
                val field = placement.field?.let { name -> doc.inspection.fields.firstOrNull { it.name == name }?.label ?: name }
                Stamp(
                    placement.main, pw, ph, pxW, pxH, field,
                    min = Place(page, 0f, 0f, 90f / size.width, 26f / size.height),
                    onChange = p.move, onRemove = p.removePlace,
                )
            }
        }
    }
}

/** The stamp: drag to move, pull a corner to resize, the bin for no visible stamp. A form's field ([field]) stays put. */
@Composable
private fun Stamp(place: Place, pw: Dp, ph: Dp, pxW: Float, pxH: Float, field: String?, min: Place, onChange: (Place) -> Unit, onRemove: () -> Unit) {
    val now by rememberUpdatedState(place)
    val change by rememberUpdatedState(onChange)
    val locked = field != null
    val date = remember { java.time.LocalDate.now().toString() }
    Box(
        Modifier
            .offset(pw * place.x, ph * place.y)
            .size(pw * place.w, ph * place.h)
            .border(3.dp, Pc.Action.copy(alpha = 0.18f), RoundedCornerShape(4.dp))
            .background(Pc.Action.copy(alpha = if (locked) 0.05f else 0.10f), RoundedCornerShape(3.dp))
            .drawBehind {
                drawRoundRect(
                    Pc.Action, cornerRadius = CornerRadius(3.dp.toPx()),
                    style = Stroke(1.5.dp.toPx(), pathEffect = if (locked) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())) else null),
                )
            }
            .pointerInput(locked) {
                if (!locked) detectDragGestures { c, d ->
                    c.consume()
                    change(now.moved(d.x / pxW, d.y / pxH))
                }
            },
    ) {
        val ink = Color(0xFF1D3A80)
        // Three lines that fit the box, as in the PDF (the text scales with the box there too).
        val fontSize = minOf(((ph * place.h).value - 4f) / 3.6f, (pw * place.w).value / 11f, 11f).coerceAtLeast(4f).sp
        if (locked) {
            Text(
                L.s(R.string.pdf_stamp_field, field!!), color = ink, fontSize = fontSize, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 4.dp),
            )
        } else {
            Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 4.dp)) {
                Text(L.s(R.string.pdf_stamp_your_name), color = ink, fontSize = fontSize, lineHeight = fontSize * 1.15, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(L.s(R.string.pdf_stamp_kind), color = ink, fontSize = fontSize, lineHeight = fontSize * 1.15, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(date, color = ink, fontSize = fontSize, lineHeight = fontSize * 1.15, maxLines = 1)
            }
        }
        // The bin above the stamp, or below it at the top of the page: over the page, so nothing moves.
        val above = ph * place.y >= 44.dp
        val label = L.s(R.string.pdf_remove_stamp)
        Box(
            Modifier.align(if (above) Alignment.TopCenter else Alignment.BottomCenter)
                .offset(y = if (above) (-40).dp else 40.dp)
                .requiredSize(36.dp)
                .clickable(onClickLabel = label, role = Role.Button, onClick = onRemove)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.requiredSize(28.dp).shadow(2.dp, CircleShape).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                Icon(PIcons.Trash, null, tint = Pc.Bad, modifier = Modifier.size(16.dp))
            }
        }
        if (!locked) {
            listOf(Alignment.TopStart, Alignment.TopEnd, Alignment.BottomStart, Alignment.BottomEnd).forEachIndexed { corner, align ->
                val dx = if (corner % 2 == 0) (-12).dp else 12.dp
                val dy = if (corner < 2) (-12).dp else 12.dp
                Box(
                    Modifier.align(align).offset(dx, dy).requiredSize(28.dp)
                        .pointerInput(corner) {
                            detectDragGestures { c, d ->
                                c.consume()
                                change(now.resized(corner, d.x / pxW, d.y / pxH, min.w, min.h))
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.requiredSize(12.dp).clip(CircleShape).background(Color.White).border(2.dp, Pc.Action, CircleShape)) }
            }
        }
    }
}

/** Small pages: the one shown framed, a green dot on those seen, a mark where the stamp is. */
@Composable
private fun PageStrip(pages: Int, sizes: List<PageSize>, s: Stage.Document, onPage: (Int) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(s.page) { state.animateScrollToItem(maxOf(0, s.page - 3)) }
    LazyRow(
        Modifier.fillMaxWidth().padding(top = 10.dp), state = state,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        items((0 until pages).toList()) { i ->
            val (mw, mh) = miniSize(sizes.getOrNull(i), 34.dp)
            val stamp = s.placement?.main?.takeIf { it.page == i }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Box(Modifier.padding(top = 4.dp, end = 4.dp)) {
                Box(
                    Modifier.size(mw, mh)
                        .background(Color.White, RoundedCornerShape(3.dp))
                        .border(if (i == s.page) 2.dp else 1.dp, if (i == s.page) Pc.Action else Pc.Line, RoundedCornerShape(3.dp))
                        .clickable(role = Role.Button, onClickLabel = L.s(R.string.pdf_page_of, i + 1, pages)) { onPage(i) },
                ) {
                    stamp?.let { b ->
                        Box(Modifier.offset(mw * b.x, mh * b.y).size(maxOf(4.dp, mw * b.w), maxOf(3.dp, mh * b.h)).background(Pc.ActionSoft).border(1.dp, Pc.Action))
                    }
                }
                if (i in s.seen) Box(
                    Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).size(11.dp)
                        .background(Color.White, CircleShape).padding(1.5.dp).background(Pc.Ok, CircleShape),
                )
            }
            Text("${i + 1}", style = Type.Tiny, modifier = Modifier.padding(end = 4.dp)) }
        }
    }
}

/** A small page of the page's shape, [long] on its longer side. */
private fun miniSize(size: PageSize?, long: Dp): Pair<Dp, Dp> {
    val aspect = size?.let { it.width / it.height } ?: 0.74f
    return if (aspect <= 1f) long * aspect to long else long to long / aspect
}

// ── F4 ──

@Composable
fun RefusedScreen(s: Stage.Refused, a: Actions) = ScreenColumn {
    NavBar(L.s(R.string.pdf_title), leading = { IconBtn(PIcons.Cross, L.s(R.string.common_close), a.close) })
    val name = s.name.ifBlank { "PDF" }
    val body = when (s.reason) {
        PdfProblem.Reason.SCRIPT -> R.string.refused_script
        PdfProblem.Reason.ACTIONS -> R.string.refused_actions
        PdfProblem.Reason.HIDDEN_PARTS -> R.string.refused_hidden
        PdfProblem.Reason.XFA -> R.string.refused_xfa
        PdfProblem.Reason.ATTACHMENTS -> R.string.refused_attachments
        PdfProblem.Reason.CHANGED_AFTER_SIGNING -> R.string.refused_changed
        PdfProblem.Reason.PROTECTED -> R.string.refused_protected
        PdfProblem.Reason.NO_CHANGES -> R.string.refused_no_changes
        PdfProblem.Reason.TOO_BIG -> R.string.refused_too_big
        null -> R.string.refused_unreadable
    }
    val title = L.s(if (s.reason == null) R.string.refused_unreadable_title else R.string.refused_title)
    CenteredMessage(PIcons.Alert, Pc.Bad, 52.dp, title, L.s(body, name), topSpace = 40.dp)
    val canPrint = s.reason !in setOf(PdfProblem.Reason.TOO_BIG, PdfProblem.Reason.NO_CHANGES)
    if (canPrint) Text(L.s(R.string.refused_hint), style = Type.Small.copy(textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth().padding(top = 10.dp, start = 12.dp, end = 12.dp))
    Spacer(Modifier.weight(1f))
    PBtn(L.s(R.string.common_close), a.close, Modifier.fillMaxWidth())
}

// ── F6, F7 ──

@Composable
fun SignedScreen(s: Stage.Signed, a: Actions, p: PdfActions) = ScreenColumn {
    NavBar(L.s(R.string.done_title), leading = { IconBtn(PIcons.Cross, L.s(R.string.common_close), a.close) }) { if (s.demo) DemoChip() }
    if (s.demo) Banner(Tone.Warn, PIcons.Info, bold(L.s(R.string.done_demo_title), L.s(R.string.signed_demo_body)), Modifier.padding(top = 6.dp, bottom = 10.dp))
    else Banner(Tone.Ok, PIcons.Check, bold(L.s(R.string.signed_saved_title), L.s(R.string.signed_saved_body)), Modifier.padding(top = 6.dp, bottom = 10.dp))
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        SignedPage(s.demo)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, style = Type.BodyStrong.copy(fontSize = 14.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(L.s(R.string.signed_in_downloads, L.p(R.plurals.pdf_pages, s.pages)), style = Type.Small.copy(color = Pc.Ink3))
        }
    }
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(s.time))
    InfoRows(listOfNotNull(
        L.s(R.string.signed_signature) to { ValueText(L.s(if (s.demo) R.string.signed_demo else if (s.qualified) R.string.signed_qes else R.string.signed_advanced)) },
        L.s(R.string.signed_by) to { ValueText(s.signer) },
        if (s.demo) null else L.s(R.string.done_issuer) to { ValueText(s.issuer) },
        L.s(R.string.signed_time) to { ValueText(L.s(R.string.signed_time_value, time)) },
    ))
    if (!s.demo) Text(L.s(R.string.signed_no_timestamp), style = Type.Small, modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 10.dp))
    Spacer(Modifier.weight(1f))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PBtn(L.s(R.string.signed_open), p.open, Modifier.weight(1f), kind = BtnKind.Secondary)
        PBtn(L.s(R.string.signed_share), p.share, Modifier.weight(1f), icon = PIcons.Share)
    }
}

/** A page with the stamp on it. */
@Composable
private fun SignedPage(demo: Boolean) = Canvas(Modifier.size(44.dp, 58.dp)) {
    val u = size.width / 44f
    drawRoundRect(Color.White, Offset.Zero, size, CornerRadius(3 * u))
    drawRoundRect(Pc.Line, Offset.Zero, size, CornerRadius(3 * u), style = Stroke(1.dp.toPx()))
    drawLine(Pc.Ghost, Offset(7 * u, 9 * u), Offset(26 * u, 9 * u), 3 * u, StrokeCap.Round)
    listOf(16f, 22f, 28f).forEach { y -> drawLine(Pc.Line, Offset(7 * u, y * u), Offset(37 * u, y * u), 2 * u, StrokeCap.Round) }
    val (fill, line) = if (demo) Pc.WarnSoft to Pc.Warn else Pc.ActionSoft to Pc.Action
    drawRect(fill, Offset(18 * u, 40 * u), Size(20 * u, 10 * u))
    drawRect(line, Offset(18 * u, 40 * u), Size(20 * u, 10 * u), style = Stroke(1.2f * u))
}
