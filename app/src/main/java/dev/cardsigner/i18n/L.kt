package dev.cardsigner.i18n

import android.content.Context
import android.content.res.Resources
import androidx.annotation.StringRes
import dev.cardsigner.R

/** Every text the person reads (res/values/strings.xml; Maltese to come). Works outside screens too. */
object L {
    @Volatile private var res: Resources? = null
    @Volatile var appName: String = "Card Signer"
        private set

    fun init(context: Context) {
        res = context.applicationContext.resources
        appName = context.getString(R.string.app_name)
    }

    /** A text that depends on a number; the number is `%1$d`. */
    fun p(@androidx.annotation.PluralsRes id: Int, n: Int, vararg args: Any): String {
        val raw = res?.getQuantityString(id, n) ?: error("L.init was not called")
        return String.format(raw, n, *args).replace("{app}", appName)
    }

    fun s(@StringRes id: Int, vararg args: Any): String {
        val raw = res?.getString(id) ?: error("L.init was not called")
        val text = if (args.isEmpty()) raw else String.format(raw, *args)
        return text.replace("{app}", appName)
    }
}
