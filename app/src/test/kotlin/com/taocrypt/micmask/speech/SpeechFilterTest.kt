package com.taocrypt.micmask.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechFilterTest {
    private fun c(t: String, fillers: Boolean = true, rules: String = "") = SpeechFilter.clean(t, fillers, SpeechFilter.rules(rules))

    @Test fun fillersGoRealWordsStay() {
        assertEquals("So I think we should, go.", c("Um, so I uh think we should, uhh, go."))
        assertEquals("Hmm.", c("Hmm.", fillers = false))
        assertEquals("", c("Um. Uh."))
        // words that only contain filler letters stay
        assertEquals("The umbrella is in the hummer, sure.", c("The umbrella is in the hummer, er, sure."))
        assertEquals("Ich weiß nicht.", c("Äh, ich weiß ähm nicht."))
        assertEquals("我觉得可以", c("嗯，我觉得可以"))
    }

    @Test fun replacementsAreWholeWordAndAnyCase() {
        val r = "Karam = Alex\nBerlin = the city\nsecret =\n\n= ignored\nno equals here"
        assertEquals("Hi, I'm Alex from the city.", c("Hi, I'm karam from Berlin.", rules = r))
        assertEquals("Karamel is sweet.", c("Karamel is sweet.", rules = r))
        assertEquals("It's a.", c("It's a secret.", rules = r))
        assertEquals("我是小王", c("我是小李", rules = "小李 = 小王"))
        assertEquals(3, SpeechFilter.rules(r).size)
        // replacement text is literal (no regex group references)
        assertEquals("cost \$1", c("cost price", rules = "price = \$1"))
    }
}
