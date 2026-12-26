package com.taocrypt.micmask

/**
 * test20: copyright usage notice for backing track capture. The disclaimer page ("Backing track capture" section of DisclaimerPage) and the confirm box shown the first time the backing source is switched to 'capture' share this text;
 * after "I understand" is tapped in the confirm box it is remembered (Prefs.main [KEY]) and not shown again; cancel means no switch. Both entries, the app's mixer card and the mixer floating window, go through here.
 */
object AccCapNotice {
    const val KEY = "acc_cap_notice_ok"
    fun title(): String = tr("伴奏抓取使用须知")
    fun text(): String = tr("伴奏抓取功能仅供在通话、直播、游戏语音中为自己的声音配乐等个人合法用途。禁止利用本功能录制、转存、传播其他 App 中受版权保护的音乐、视频或其他音源，或借此规避任何版权保护措施；由此产生的侵权及其他一切法律后果由使用者自行承担，与本软件及开发者无关。")
    fun acked(ctx: android.content.Context): Boolean = Prefs.main(ctx).getBoolean(KEY, false)
    fun ack(ctx: android.content.Context) { Prefs.main(ctx).edit().putBoolean(KEY, true).apply(); L.i("Backing track capture usage notice: user acknowledged") }
}
