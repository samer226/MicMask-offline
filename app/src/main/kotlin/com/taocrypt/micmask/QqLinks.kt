package com.taocrypt.micmask

import java.net.URI
import java.net.URLDecoder
import java.util.Base64

/**
 * QQ guild / voice-room links (pure logic, easy to unit test).
 *
 * Launching QQ directly with `mqqguild://` showed a white screen in testing, so this uses the `mqqapi://forward/url` that the "Join guild" button on the QQ web page actually launches:
 * it makes QQ open the matching pd.qq.com page in its built-in browser ([forward]); if launching fails (QQ not installed, etc.) the page is opened in a browser instead ([web]).
 */
object QqLinks {
    /** Share page of the official guild MicMask001 (the qunpro/share long link, same as the web page's "Join guild"; keeps attaContentID) */
    const val CHANNEL_WEB = "https://pd.qq.com/qqweb/qunpro/share?_wv=3&_wwv=128&appChannel=share" +
        "&attaContentID=52e2f61d5f1b4354a3fc33b79c39a447&biz=ka&businessType=9&from=246610" +
        "&inviteCode=2ShAXwM1bvp&mainSourceId=share&subSourceId=others"
    /** Short link the official guild used before (old versions / remote config may still carry it; recognized and replaced with [CHANNEL_WEB]) */
    const val CHANNEL_SHORT = "https://pd.qq.com/s/0u1o5c1sow?b=9"
    private val CHANNEL_CODES = setOf("2ShAXwM1bvp", "0u1o5c1sow")

    /** Preferred QQ client package names (QQ, TIM) */
    val QQ_PACKAGES = listOf("com.tencent.mobileqq", "com.tencent.tim")

    /**
     * pd.qq.com page URL -> QQ launch URL; the format follows exactly what the QQ web page's "Join guild" does in testing:
     * `mqqapi://forward/url?` + encodeURIComponent(`src_type=web&version=1&url_prefix=<standard Base64(page URL)>&t=<milliseconds>`) + `&plg_auth=1`
     * (Base64 uses the standard alphabet with `=` padding; the whole inner string is encoded with encodeURIComponent, `=`→%3D, `&`→%26, and `+`/`/` are encoded too; plg_auth=1 is not encoded)
     */
    fun forward(webUrl: String, nowMs: Long): String {
        val b64 = Base64.getEncoder().encodeToString(webUrl.toByteArray(Charsets.UTF_8))
        return "mqqapi://forward/url?" + encodeUriComponent("src_type=web&version=1&url_prefix=$b64&t=$nowMs") + "&plg_auth=1"
    }

    /** Same as JS encodeURIComponent: keeps only A-Z a-z 0-9 - _ . ! ~ * ' ( ), everything else is percent-encoded as UTF-8 (uppercase hex) */
    fun encodeUriComponent(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = (b.toInt() and 0xff)
            val ch = c.toChar()
            if (c < 0x80 && (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch in "-_.!~*'()")) sb.append(ch)
            else sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
        return sb.toString()
    }

    /**
     * Guild / voice-room link -> the matching pd.qq.com page URL; returns null if it is not a guild / voice-room link.
     * - mqqguild:// with inviteCode: official guild (new and old invite codes) -> [CHANNEL_WEB], others -> `https://pd.qq.com/s/<inviteCode>`; unrecognized target -> [CHANNEL_WEB]
     * - https://pd.qq.com/...: old short link of the official guild -> [CHANNEL_WEB], others unchanged (e.g. voice room `https://pd.qq.com/s/329kebisgn?b=4`)
     */
    fun channelWeb(url: String): String? {
        val u = url.trim()
        if (u.startsWith("mqqguild:", ignoreCase = true)) {
            val code = u.substringAfter('?', "").split('&').firstNotNullOfOrNull { kv ->
                val k = kv.substringBefore('='); val v = kv.substringAfter('=', "")
                if (k.equals("inviteCode", true) && v.isNotEmpty()) runCatching { URLDecoder.decode(v, "UTF-8") }.getOrNull() else null
            }?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{4,64}")) }
            return if (code == null || code in CHANNEL_CODES) CHANNEL_WEB else "https://pd.qq.com/s/$code"
        }
        val host = runCatching { URI(u).takeIf { it.scheme.equals("https", true) || it.scheme.equals("http", true) }?.host }.getOrNull()
        if (host == null || !host.equals("pd.qq.com", ignoreCase = true)) return null
        val path = runCatching { URI(u).path }.getOrNull().orEmpty()
        return if (path.trimEnd('/').equals("/s/0u1o5c1sow", ignoreCase = true)) CHANNEL_WEB else u
    }

    /** Page URL used before opening a link: guild / voice-room links become [channelWeb], others unchanged (compatible with old callers) */
    fun web(url: String): String = channelWeb(url) ?: url
}
