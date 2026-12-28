package com.taocrypt.micmask

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * Runtime UI translation. Chinese literals in the source are the keys (interpolations written as {0}{1}…);
 * in English they are looked up in assets/i18n/en.json, falling back to Chinese when missing.
 *
 * - Language setting: int "lang" in prefs "ui": 0 follow system (English for a language the app doesn't have), 1 Simplified Chinese, 2 English, 3 French, 4 Arabic.
 *   French (fr.json) and Arabic (ar.json) fall back to English for what they lack, and so do the explanations ([help]) and the manual (ManualStore.doc)
 * - State lives in Compose mutableState: places in Compose that call [tr] recompose automatically after a language switch
 * - The shell process (injection service) doesn't call [init] and is always Chinese; logs are not translated
 */
object I18n {
    const val PREFS = "ui"
    const val KEY = "lang"

    /** See above, 0..4 */
    var lang by mutableIntStateOf(0); private set
    /** Whether the UI is in any language but Chinese (system language already taken into account) */
    var english by mutableStateOf(false); private set

    /** The language shown: zh, en, fr or ar */
    var code by mutableStateOf("zh"); private set
    /** Arabic runs from right to left */
    val rtl get() = code == "ar"

    @Volatile private var en: Map<String, String> = emptyMap()
    @Volatile private var app: Context? = null
    /** French or Arabic, on top of [en] */
    @Volatile private var own: Map<String, String> = emptyMap()
    @Volatile private var loaded = false
    @Volatile private var dyn = DynTr(emptyMap())

    fun init(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        // "1.5" on every phone: with a French or Arabic system it would be "1,5" or "١٫٥", which the number fields and saved settings can't read back
        Locale.setDefault(Locale.Category.FORMAT, Locale.US)
        if (!loaded) synchronized(this) {
            if (!loaded) {
                this.app = app
                en = load("i18n/en.json")
                loaded = true
            }
        }
        apply(app.getSharedPreferences(PREFS, 0).getInt(KEY, 0))
    }

    private fun load(name: String): Map<String, String> = runCatching {
        val o = org.json.JSONObject(app!!.assets.open(name).bufferedReader().use { it.readText() })
        val m = HashMap<String, String>(o.length() * 2)
        o.keys().forEach { k -> m[k] = o.optString(k) }
        m
    }.getOrElse { L.w("Failed to load translation ($name): ${it.message}"); emptyMap() }

    /** Switch language and save */
    fun set(ctx: Context, v: Int) {
        ctx.applicationContext.getSharedPreferences(PREFS, 0).edit().putInt(KEY, v).apply()
        apply(v)
    }

    private var shown = ""
    private fun apply(v: Int) {
        val now = pick(v, Locale.getDefault().language)
        synchronized(this) {
            if (now != shown) {
                own = if (now == "fr" || now == "ar") load("i18n/$now.json") else emptyMap()
                dyn = DynTr(en + own)
                shown = now
            }
        }
        lang = v; english = now != "zh"; code = now
    }

    /** The language for setting [v] on a phone set to [system] */
    internal fun pick(v: Int, system: String): String = when (v) { 1 -> "zh"; 2 -> "en"; 3 -> "fr"; 4 -> "ar"; else -> if (system in setOf("zh", "fr", "ar")) system else "en" }

    fun tr(zh: String, vararg a: Any?): String {
        var s = if (english) (own[zh] ?: en[zh])?.takeIf { it.isNotEmpty() } ?: zh else zh
        // Chinese arguments (shell messages, exception text) are translated too
        if (a.isNotEmpty()) for (i in a.indices) s = s.replace("{$i}", a[i].let { if (english && it is String) dyn.tr(it) else it.toString() })
        return s
    }

    /** French or Arabic explanations by their English text, with their language */
    @Volatile private var helps: Pair<String, Map<String, String>> = "" to emptyMap()

    /** An explanation written in English (ui2/HelpText.kt) in the language of the app; assets/i18n/help.fr.json or help.ar.json is loaded when the first one is shown */
    fun help(en: String): String {
        val c = code
        if (c != "fr" && c != "ar") return en
        val h = helps.takeIf { it.first == c } ?: (c to load("i18n/help.$c.json")).also { helps = it }
        return h.second[en] ?: en
    }

    /** Text composed elsewhere (shell process, exceptions): best-effort translation by key, template or parts */
    fun trDyn(s: String): String = if (english) dyn.tr(s) else s
}

/** Display-side translation of Chinese text that isn't a single tr() key (see [DynTr]) */
fun trDyn(s: String): String = I18n.trDyn(s)

/** UI text: Chinese template → current language. Placeholders {0}{1}… are replaced by the arguments in order. */
fun tr(zh: String, vararg a: Any?): String = I18n.tr(zh, *a)
