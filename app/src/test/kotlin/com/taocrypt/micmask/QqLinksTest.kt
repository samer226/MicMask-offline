package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** QQ channel / voice room: first launch QQ via mqqapi://forward/url to open the pd.qq.com web page, fall back to the web page on failure (launching via mqqguild gives a white screen and is no longer used) */
class QqLinksTest {
    private val sampleWeb = "https://pd.qq.com/qqweb/qunpro/share?_wv=3&_wwv=128&appChannel=share&attaContentID=52e2f61d5f1b4354a3fc33b79c39a447&biz=ka&businessType=9&from=246610&inviteCode=2ShAXwM1bvp&mainSourceId=share&subSourceId=others"

    @Test fun channelUsesLongShareLink() {
        assertEquals(sampleWeb, QqLinks.CHANNEL_WEB)
        assertEquals(QqLinks.CHANNEL_WEB, com.taocrypt.micmask.ui2.AboutLinks.QQ_CHANNEL)
        assertEquals("MicMask001", com.taocrypt.micmask.ui2.AboutLinks.QQ_CHANNEL_NO)
    }

    /** The "join channel" launch address captured by the user from the QQ web page on a real device (t=1796231926962), byte-for-byte identical */
    @Test fun forwardMatchesCapturedSample() {
        val expected = "mqqapi://forward/url?src_type%3Dweb%26version%3D1%26url_prefix%3D" +
            "aHR0cHM6Ly9wZC5xcS5jb20vcXF3ZWIvcXVucHJvL3NoYXJlP193dj0zJl93d3Y9MTI4JmFwcENoYW5uZWw9c2hhcmUmYXR0YUNvbnRlbnRJRD01MmUyZjYxZDVmMWI0MzU0YTNmYzMzYjc5YzM5YTQ0NyZiaXo9a2EmYnVzaW5lc3NUeXBlPTkmZnJvbT0yNDY2MTAmaW52aXRlQ29kZT0yU2hBWHdNMWJ2cCZtYWluU291cmNlSWQ9c2hhcmUmc3ViU291cmNlSWQ9b3RoZXJz" +
            "%26t%3D1796231926962&plg_auth=1"
        assertEquals(expected, QqLinks.forward(sampleWeb, 1796231926962L))
        // the Base64 part decodes back to the original web address
        val b64 = expected.substringAfter("url_prefix%3D").substringBefore("%26t%3D")
        assertEquals(sampleWeb, String(java.util.Base64.getDecoder().decode(b64), Charsets.UTF_8))
    }

    @Test fun forwardPaddingAndSpecialChars() {
        // when the length is not a multiple of 3 it is padded with '=', and the padding is also encoded as %3D along with the inner string
        val f = QqLinks.forward("https://pd.qq.com/s/329kebisgn?b=4", 1L)
        assertEquals("mqqapi://forward/url?src_type%3Dweb%26version%3D1%26url_prefix%3DaHR0cHM6Ly9wZC5xcS5jb20vcy8zMjlrZWJpc2duP2I9NA%3D%3D%26t%3D1&plg_auth=1", f)
        // encodeURIComponent rules: + / are encoded, unreserved stays as is
        assertEquals("a%2Bb%2Fc%3D-_.!~*'()", QqLinks.encodeUriComponent("a+b/c=-_.!~*'()"))
    }

    @Test fun mqqguildMappedToWeb() {
        // the channel launch link used in the app before (old invite code), the new invite code → official channel web page
        assertEquals(QqLinks.CHANNEL_WEB, QqLinks.web("mqqguild://guild/share?_wv=3&_wwv=128&appChannel=share&inviteCode=0u1o5c1sow"))
        assertEquals(QqLinks.CHANNEL_WEB, QqLinks.web("mqqguild://guild/share?inviteCode=2ShAXwM1bvp"))
        // other channel / voice room shares → the corresponding pd.qq.com/s/<inviteCode>
        assertEquals("https://pd.qq.com/s/abc123XYZ", QqLinks.web("MQQGUILD://guild/share?inviteCode=abc123XYZ&from=room"))
        // mqqguild with an unrecognizable target → official channel web page; an illegal inviteCode is not spliced into the link
        assertEquals(QqLinks.CHANNEL_WEB, QqLinks.web("mqqguild://guild/open?guildId=1"))
        assertEquals(QqLinks.CHANNEL_WEB, QqLinks.web("mqqguild://guild/share?inviteCode=a%2Fb%3F"))
    }

    @Test fun pdQqWebLinks() {
        // official channel old short link → new long link; voice rooms and other pd.qq.com links as is (also launched via QQ first)
        assertEquals(QqLinks.CHANNEL_WEB, QqLinks.channelWeb(QqLinks.CHANNEL_SHORT))
        assertEquals("https://pd.qq.com/s/329kebisgn?b=4", QqLinks.channelWeb("https://pd.qq.com/s/329kebisgn?b=4"))
        assertEquals(QqLinks.CHANNEL_WEB, QqLinks.channelWeb(QqLinks.CHANNEL_WEB))
    }

    @Test fun otherLinksUntouched() {
        for (u in listOf("https://qm.qq.com/q/WHDZb3bXws", "mqqapi://card/show_pslcard?uin=1", "https://github.com/Taocrypt/MicMask", "https://evilpd.qq.com/s/x", "not a url")) {
            assertNull(QqLinks.channelWeb(u))
            assertEquals(u, QqLinks.web(u))
        }
    }
}
