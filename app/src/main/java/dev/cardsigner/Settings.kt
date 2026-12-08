package dev.cardsigner

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One line of "Recent" (S1): kept on this phone only. No document, no hash, no name of a person. [demo]: made with the demo key; [onPhone]: a PDF signed on this phone (F6), [computer] empty. */
data class Recent(val title: String, val signatures: Int, val computer: String, val time: Long, val demo: Boolean = false, val onPhone: Boolean = false)

/** The app's few settings, in its private storage. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** S13: one typed PIN for all signatures of a request. Off by default. */
    var pinOnce: Boolean
        get() = prefs.getBoolean("pin_once", false)
        set(value) = prefs.edit().putBoolean("pin_once", value).apply()

    fun recent(): List<Recent> = runCatching {
        val a = JSONArray(prefs.getString("recent", "[]"))
        List(a.length()) { i -> a.getJSONObject(i).let { Recent(it.getString("title"), it.getInt("n"), it.getString("computer"), it.getLong("time"), it.optBoolean("demo"), it.optBoolean("phone")) } }
    }.getOrDefault(emptyList())

    fun addRecent(r: Recent) {
        val list = (listOf(r) + recent()).take(MAX_RECENT)
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("title", it.title).put("n", it.signatures).put("computer", it.computer).put("time", it.time).put("demo", it.demo).put("phone", it.onPhone)) }
        prefs.edit().putString("recent", a.toString()).apply()
    }

    fun clearRecent() = prefs.edit().remove("recent").apply()

    private companion object {
        const val MAX_RECENT = 5
    }
}
