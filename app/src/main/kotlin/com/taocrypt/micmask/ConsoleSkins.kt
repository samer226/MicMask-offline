package com.taocrypt.micmask

import android.content.Context
import com.taocrypt.micmask.skin.ConsoleSkin
import com.taocrypt.micmask.skin.ConsoleSkinStore

/** test17: Android-side entry for mixer skins: storage directory (filesDir/console_skins), current skin (Prefs cm_skin, empty = built-in teal), built-in skin display names */
object ConsoleSkins {
    @Volatile private var migrated = false
    /** test19: +1 when the skin list changes (import / save / delete, including import via 'Open with'); the in-app mixer card rereads based on it */
    val rev = androidx.compose.runtime.mutableIntStateOf(0)

    fun store(ctx: Context): ConsoleSkinStore {
        val s = ConsoleSkinStore(java.io.File(ctx.filesDir, "console_skins"))
        // test19: rename mixer skins saved as .mkxs by old versions to .mmcs (checked once per process)
        if (!migrated) { migrated = true; runCatching { s.migrate() }.onSuccess { if (it > 0) L.i("Mixer skins: $it old .mkxs migrated to .mmcs") }.onFailure { L.w("Mixer skin migration failed: ${it.message}") } }
        return s
    }
    fun currentId(ctx: Context): String = Prefs.main(ctx).getString("cm_skin", "").orEmpty().ifEmpty { ConsoleSkin.DEFAULT_ID }
    fun setCurrent(ctx: Context, id: String) {
        Prefs.main(ctx).edit().putString("cm_skin", if (id == ConsoleSkin.DEFAULT_ID) "" else id).apply()
        ConsoleFloatService.skinChanged(ctx)
    }
    /** built-in skin names are translated; imported / self-made ones show the name in the package */
    fun label(s: ConsoleSkin): String = when (s.id) {
        ConsoleSkin.DEFAULT_ID -> tr("青绿")
        "micmask.console.night" -> tr("夜蓝")
        "micmask.console.amber" -> tr("琥珀")
        "micmask.console.mono" -> tr("高对比")
        else -> s.name
    }

    /**
     * test19: import a mixer skin (shared by "Import" in the app and .mmcs files received via share / open with). Read and validated on a background thread; the result goes back to the main thread via [done] (null = success, otherwise the failure reason).
     * [name] = file display name: .mkxs is a kX skin and no longer treated as a mixer skin (rejected with an explanation); other extensions are rejected; if the name is unavailable try it as a mixer skin.
     */
    fun import(ctx: Context, uri: android.net.Uri, name: String?, done: (String?) -> Unit) {
        val app = ctx.applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val r = runCatching {
                when (ConsoleSkin.fileKind(name)) {
                    ConsoleSkin.Companion.FileKind.KX -> throw com.taocrypt.micmask.skin.SkinError("这是 kX 悬浮面板皮肤（.mkxs），调音台皮肤是 .mmcs")
                    ConsoleSkin.Companion.FileKind.OTHER -> throw com.taocrypt.micmask.skin.SkinError("不是调音台皮肤（.mmcs）：{0}", name.orEmpty())
                    ConsoleSkin.Companion.FileKind.CONSOLE -> {}
                }
                val b = app.contentResolver.openInputStream(uri)!!.use { s ->
                    val o = java.io.ByteArrayOutputStream(); val buf = ByteArray(65536); var t = 0L
                    while (true) { val n = s.read(buf); if (n < 0) break; t += n
                        if (t > com.taocrypt.micmask.skin.SkinPackage.MAX_PACKAGE) throw com.taocrypt.micmask.skin.SkinError("皮肤包过大（上限 {0} MB）", com.taocrypt.micmask.skin.SkinPackage.MAX_PACKAGE shr 20)
                        o.write(buf, 0, n) }
                    o.toByteArray()
                }
                store(app).import(b)
            }
            main.post {
                r.onSuccess { s -> L.i("UI mixer skin import: ${s.id}"); setCurrent(app, s.id); rev.intValue++; done(null) }
                    .onFailure { e -> L.w("Mixer skin import failed: ${e.message}")
                        done((e as? com.taocrypt.micmask.skin.SkinError)?.let { tr(it.key, *it.args) } ?: tr("不是有效的调音台皮肤（.mmcs）")) }
            }
        }.start()
    }
}
