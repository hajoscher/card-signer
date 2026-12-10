package dev.cardsigner

import dev.cardsigner.ui.screens.reflow
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The licence catalogue (app/licences.json) and its texts; the build checks the libraries themselves. */
class LicencesTest {
    private val catalogue = JSONObject(File("licences.json").readText()).getJSONArray("entries")
    private val texts = File("src/main/assets/licenses")

    @Test fun everyTextAndNoticeIsThere() {
        for (i in 0 until catalogue.length()) {
            val e = catalogue.getJSONObject(i)
            listOf("text", "notice").mapNotNull { e.optString(it).ifEmpty { null } }.forEach { name ->
                val f = File(texts, name)
                assertTrue("${e.getString("id")}: $name missing", f.isFile && f.length() > 100)
            }
        }
    }

    @Test fun everyEntryHasAWhatString() {
        val strings = File("src/main/res/values/strings.xml").readText()
        for (i in 0 until catalogue.length()) {
            val id = catalogue.getJSONObject(i).getString("id")
            assertTrue("no string lib_$id", strings.contains("name=\"lib_$id\""))
        }
    }

    @Test fun reflowJoinsLinesKeepsParagraphs() {
        assertEquals("One two three\n\nFour", reflow("  One two\n   three\n\n\n  Four\n"))
        assertEquals("A B", reflow("A\r\nB\r\n"))
    }
}
