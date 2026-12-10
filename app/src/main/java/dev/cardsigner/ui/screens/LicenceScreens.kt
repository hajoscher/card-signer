package dev.cardsigner.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cardsigner.R
import dev.cardsigner.i18n.L
import dev.cardsigner.ui.components.NavBar
import dev.cardsigner.ui.components.ScreenColumn
import dev.cardsigner.ui.theme.Pc
import dev.cardsigner.ui.theme.Type
import org.json.JSONObject

/**
 * Mocks L2, L3: the app's licence and every library's, from assets/licenses/libraries.json,
 * which the build writes from app/licences.json and the libraries it really contains.
 */
internal class Lib(
    val id: String,
    val name: String,
    val licence: String,
    val text: String,
    val notice: String?,
    val copyright: String,
    val source: String?,
    val lgpl: Boolean,
    val font: Boolean,
    val versions: List<String>,
    val members: List<String>,
)

internal class Licences(val appVersion: String, val appSource: String, val app: Lib, val libs: List<Lib>) {
    fun find(id: String) = if (id == APP) app else libs.firstOrNull { it.id == id }

    /** Where this version's LGPL sources are: its release on GitHub (the dev build has none). */
    val releaseUrl get() = if (appVersion.endsWith("-dev")) "$appSource/releases" else "$appSource/releases/tag/v$appVersion"

    companion object {
        const val APP = "app"

        fun load(context: Context): Licences {
            val json = JSONObject(context.assets.open("licenses/libraries.json").bufferedReader().use { it.readText() })
            val app = json.getJSONObject("app")
            val entries = json.getJSONArray("entries")
            fun strings(o: JSONObject, key: String) = o.optJSONArray(key)?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()
            val libs = List(entries.length()) { i ->
                val e = entries.getJSONObject(i)
                Lib(
                    id = e.getString("id"), name = e.getString("name"), licence = e.getString("licence"),
                    text = e.getString("text"), notice = e.optString("notice").ifEmpty { null },
                    copyright = e.optString("copyright"), source = e.optString("source").ifEmpty { null },
                    lgpl = e.optBoolean("lgpl"), font = e.optBoolean("font"),
                    versions = strings(e, "versions"), members = if (e.optBoolean("list")) strings(e, "members") else emptyList(),
                )
            }
            val version = app.getString("version")
            val source = app.getString("source")
            return Licences(version, source, Lib(APP, "Card Signer", app.getString("licence"), app.getString("text"), null,
                "", source, lgpl = false, font = false, versions = listOf(version), members = emptyList()), libs)
        }
    }
}

/** What each entry does, by its id in app/licences.json (translatable). */
private fun what(lib: Lib): String = when (lib.id) {
    "pdfbox" -> L.s(R.string.lib_pdfbox)
    "bouncycastle" -> L.s(R.string.lib_bouncycastle)
    "jmrtd" -> L.s(R.string.lib_jmrtd)
    "scuba" -> L.s(R.string.lib_scuba)
    "cvc" -> L.s(R.string.lib_cvc)
    "androidx" -> L.s(R.string.lib_androidx, lib.members.size)
    "google" -> L.s(R.string.lib_google, lib.members.size)
    "atkinson" -> L.s(R.string.lib_atkinson)
    "liberation" -> L.s(R.string.lib_liberation)
    else -> ""
}

/** The licence's full name, for L3. */
private fun fullName(licence: String) = when (licence) {
    "Apache 2.0" -> "Apache License 2.0"
    "MIT" -> "MIT License"
    "LGPL 2.1+" -> L.s(R.string.licence_lgpl)
    "OFL 1.1" -> "SIL Open Font License 1.1"
    "EUPL-1.2" -> "European Union Public Licence 1.2"
    else -> licence
}

@Composable
private fun rememberLicences(): Licences {
    val context = LocalContext.current
    return remember { Licences.load(context) }
}

// ── L2 ──

@Composable
fun LicencesScreen(a: Actions) = ScreenColumn(background = Pc.Paper) {
    val lic = rememberLicences()
    val uri = LocalUriHandler.current
    NavBar(L.s(R.string.licences_title), onBack = a.back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Card {
            LibRow("Card Signer ${lic.appVersion}", L.s(R.string.licences_app_body), "›") { a.licence(Licences.APP) }
            HorizontalDivider(color = Pc.Line)
            LinkRow(L.s(R.string.licences_source), "GitHub") { runCatching { uri.openUri(lic.appSource) } }
        }
        Section(L.s(R.string.licences_libraries))
        Card {
            lic.libs.filter { !it.font }.forEachIndexed { i, lib ->
                if (i > 0) HorizontalDivider(color = Pc.Line)
                val name = if (lib.members.isEmpty()) "${lib.name} ${lib.versions.joinToString(", ")}" else lib.name
                LibRow(name, what(lib), "${lib.licence} ›") { a.licence(lib.id) }
            }
        }
        Section(L.s(R.string.licences_fonts))
        Card {
            lic.libs.filter { it.font }.forEachIndexed { i, lib ->
                if (i > 0) HorizontalDivider(color = Pc.Line)
                LibRow(lib.name, what(lib), "${lib.licence} ›") { a.licence(lib.id) }
            }
        }
        Text(L.s(R.string.licences_lgpl_note), style = Type.Small, modifier = Modifier.padding(start = 2.dp, top = 10.dp, end = 2.dp, bottom = 16.dp))
    }
}

@Composable
private fun LibRow(name: String, what: String, end: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(name, style = Type.BodyStrong.copy(fontSize = 14.sp))
            if (what.isNotEmpty()) Text(what, style = Type.Small.copy(fontSize = 12.sp, lineHeight = 16.sp))
        }
        Text(end, style = Type.Small.copy(fontSize = 12.sp, color = Pc.Ink2))
    }
}

@Composable
private fun LinkRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Type.Small.copy(fontSize = 14.sp), modifier = Modifier.weight(1f))
        Text("$value ↗", style = Type.BodyStrong.copy(fontSize = 14.sp, color = Pc.Action))
    }
}

// ── L3 ──

@Composable
fun LicenceScreen(id: String, a: Actions) = ScreenColumn(background = Pc.Paper) {
    val lic = rememberLicences()
    val lib = lic.find(id) ?: return@ScreenColumn
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    val text = remember(lib.text) { reflow(context.assets.open("licenses/${lib.text}").bufferedReader().use { it.readText() }) }
    val notice = remember(lib.notice) { lib.notice?.let { n -> reflow(context.assets.open("licenses/$n").bufferedReader().use { it.readText() }) } }
    NavBar(lib.name, onBack = a.back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Card {
            if (lib.members.isEmpty() && lib.versions.isNotEmpty()) {
                Field(L.s(R.string.licence_version), lib.versions.joinToString(", "))
                HorizontalDivider(color = Pc.Line)
            }
            if (lib.copyright.isNotEmpty()) {
                Field(L.s(R.string.licence_copyright), lib.copyright)
                HorizontalDivider(color = Pc.Line)
            }
            Field(L.s(R.string.licence_licence), fullName(lib.licence))
            when {
                lib.lgpl -> {
                    HorizontalDivider(color = Pc.Line)
                    LinkRow(L.s(R.string.licence_source), L.s(R.string.licence_source_release, lic.appVersion)) { runCatching { uri.openUri(lic.releaseUrl) } }
                }
                lib.source != null -> {
                    HorizontalDivider(color = Pc.Line)
                    LinkRow(L.s(R.string.licence_source), lib.source.removePrefix("https://").substringBefore('/')) { runCatching { uri.openUri(lib.source) } }
                }
            }
        }
        when {
            lib.id == Licences.APP -> Text(L.s(R.string.licence_app_body), style = Type.Small, modifier = Modifier.padding(start = 2.dp, top = 8.dp, end = 2.dp))
            lib.lgpl -> Text(L.s(R.string.licence_unchanged), style = Type.Small, modifier = Modifier.padding(start = 2.dp, top = 8.dp, end = 2.dp))
        }
        if (lib.members.isNotEmpty()) {
            Section(L.s(R.string.licence_members, lib.members.size))
            Mono(lib.members.joinToString("\n"))
        }
        if (notice != null) {
            Section(L.s(R.string.licence_notice))
            Mono(notice, mono = false)
        }
        Section(L.s(R.string.licence_text))
        Mono(text, mono = false)
        Text("", modifier = Modifier.padding(bottom = 16.dp))
    }
}

/** Label left, value right, the value wrapping (copyright lines are long). */
@Composable
private fun Field(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp)) {
        Text(label, style = Type.Small.copy(fontSize = 14.sp), modifier = Modifier.padding(end = 16.dp))
        Text(value, style = Type.BodyStrong.copy(fontSize = 14.sp, textAlign = TextAlign.End), modifier = Modifier.weight(1f))
    }
}

/**
 * Licence files are wrapped at ~70 columns for a terminal; on a phone that breaks every line
 * twice. Each paragraph (between blank lines) becomes one line, its indentation dropped.
 */
internal fun reflow(text: String): String =
    text.replace("\r\n", "\n").split(Regex("\n\\s*\n"))
        .map { p -> p.lines().joinToString(" ") { it.trim() }.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n\n")

@Composable
private fun Mono(text: String, mono: Boolean = true) = Text(
    text,
    style = if (mono) Type.Small.copy(fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, lineHeight = 15.sp)
        else Type.Small.copy(fontSize = 12.sp, lineHeight = 17.sp),
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Pc.Surface)
        .border(1.dp, Pc.Line, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
)
