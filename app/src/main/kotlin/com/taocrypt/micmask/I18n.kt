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
 * - Language setting: int "lang" in prefs "ui": 0 follow system (English when the system language isn't Chinese), 1 Simplified Chinese, 2 English
 * - State lives in Compose mutableState: places in Compose that call [tr] recompose automatically after a language switch
 * - The shell process (injection service) doesn't call [init] and is always Chinese; logs are not translated
 */
object I18n {
    const val PREFS = "ui"
    const val KEY = "lang"

    /** 0 follow system 1 Simplified Chinese 2 English */
    var lang by mutableIntStateOf(0); private set
    /** Whether the UI is currently English (system language already taken into account) */
    var english by mutableStateOf(false); private set

    @Volatile private var en: Map<String, String> = emptyMap()
    @Volatile private var loaded = false
    @Volatile private var dyn = DynTr(emptyMap())

    fun init(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        if (!loaded) synchronized(this) {
            if (!loaded) {
                fun load(name: String): Map<String, String> = runCatching {
                    val o = org.json.JSONObject(app.assets.open(name).bufferedReader().use { it.readText() })
                    val m = HashMap<String, String>(o.length() * 2)
                    o.keys().forEach { k -> m[k] = o.optString(k) }
                    m
                }.getOrElse { L.w("Failed to load English translation ($name): ${it.message}"); emptyMap() }
                en = load("i18n/en.json")
                // en.dyn.json: text composed outside tr() (shell-process status, exception messages); only trDyn uses it
                dyn = DynTr(load("i18n/en.dyn.json") + en)
                loaded = true
            }
        }
        apply(app.getSharedPreferences(PREFS, 0).getInt(KEY, 0))
    }

    /** Switch language and save */
    fun set(ctx: Context, v: Int) {
        ctx.applicationContext.getSharedPreferences(PREFS, 0).edit().putInt(KEY, v).apply()
        apply(v)
    }

    private fun apply(v: Int) {
        lang = v
        english = when (v) {
            1 -> false
            2 -> true
            else -> Locale.getDefault().language != "zh"
        }
    }

    fun tr(zh: String, vararg a: Any?): String {
        var s = if (english) en[zh]?.takeIf { it.isNotEmpty() } ?: zh else zh
        // Chinese arguments (shell messages, exception text) are translated too
        if (a.isNotEmpty()) for (i in a.indices) s = s.replace("{$i}", a[i].let { if (english && it is String) dyn.tr(it) else it.toString() })
        return s
    }

    /** Text composed elsewhere (shell process, exceptions): best-effort translation by key, template or parts */
    fun trDyn(s: String): String = if (english) dyn.tr(s) else s
}

/** Display-side translation of Chinese text that isn't a single tr() key (see [DynTr]) */
fun trDyn(s: String): String = I18n.trDyn(s)

/** UI text: Chinese template → current language. Placeholders {0}{1}… are replaced by the arguments in order. */
fun tr(zh: String, vararg a: Any?): String = I18n.tr(zh, *a)
