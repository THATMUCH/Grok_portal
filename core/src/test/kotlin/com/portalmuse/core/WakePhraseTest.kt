package com.portalmuse.core

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class WakePhraseTest {
    @Test fun phrasesAreTwoToFourWords() {
        assertEquals("dis jarvis", WakePhrase.clean("  Dis, Jarvis ! "))
        assertEquals("salut l'ami", WakePhrase.clean("Salut l’ami"))
        assertEquals("ok mon petit renard", WakePhrase.clean("OK mon petit renard"))
        for (bad in listOf("", "jarvis", "un deux trois quatre cinq", "dis 42", "dis [unk]", "dis \\ x",
            "a".repeat(30) + " " + "b".repeat(30))) {
            assertNull(bad, WakePhrase.clean(bad))
        }
    }

    @Test fun theGrammarOffersOtherWordsInTheLanguageOfTheModel() {
        assertEquals("fr", WakePhrase.language("vosk-model-small-fr-0.22"))
        assertEquals("en", WakePhrase.language("vosk-model-small-en-us-0.15"))
        assertEquals("de", WakePhrase.language("vosk-model-de-0.21"))
        fun words(language: String) = JSONArray(WakePhrase.grammar("dis jarvis", language))
            .let { list -> (0 until list.length()).map { list.getString(it) } }
        val french = words("fr")
        assertTrue(french.containsAll(listOf("dis jarvis", "dis", "jarvis", "bonjour", "[unk]")))
        assertEquals(french.size, french.distinct().size)
        assertTrue("hello" in words("en"))
        assertEquals(listOf("dis jarvis", "dis", "jarvis", "[unk]"), words("de"))
    }

    private fun answer(vararg words: Triple<String, Double, Double>) = """{"result":[${
        words.joinToString(",") { """{"word":"${it.first}","conf":${it.second},"end":${it.third}}""" }
    }],"text":"${words.joinToString(" ") { it.first }}"}"""

    @Test fun aSettledAnswerNeedsEveryWordWithConfidence() {
        val sure = answer(Triple("bon", 1.0, 0.4), Triple("dis", 0.9, 1.0), Triple("jarvis", 0.7, 1.6))
        assertEquals(1.6, WakePhrase.settled(sure, "dis jarvis")!!, 0.001)
        for (other in listOf(answer(Triple("dis", 1.0, 1.0), Triple("jarvis", 0.4, 1.6)),
            answer(Triple("jarvis", 1.0, 1.0), Triple("dis", 1.0, 1.6)), answer(Triple("dis", 1.0, 1.0)),
            """{"text":"dis jarvis"}""", """{"partial":"dis jarvis"}""", "x", "{}")) {
            assertNull(other, WakePhrase.settled(other, "dis jarvis"))
        }
        assertTrue(WakePhrase.guessed("""{"partial":"bon dis jarvis"}""", "dis jarvis"))
        for (other in listOf("""{"partial":""}""", """{"partial":"dis jarvisse"}""", "x")) {
            assertFalse(other, WakePhrase.guessed(other, "dis jarvis"))
        }
    }

    /** Says what it is told to say once a number of samples has reached it. */
    private class Script(
        val guessAt: Int, val settledAnswer: String, val endAt: Int = Int.MAX_VALUE,
    ) : SpeechRecognizer {
        var heard = 0
        var closed = false
        override fun accept(samples: ShortArray, count: Int): Boolean {
            heard += count
            return heard >= endAt
        }
        override fun result() = settledAnswer
        override fun partial() = if (heard >= guessAt) """{"partial":"dis jarvis"}""" else """{"partial":""}"""
        override fun finalResult() = settledAnswer
        override fun close() {
            closed = true
        }
    }

    private val chunk = ShortArray(320)

    private fun feed(spotter: PhraseSpotter, chunks: Int) =
        (1..chunks).mapNotNull { index -> spotter.feed(chunk, chunk.size)?.let { index to it } }

    @Test fun aGuessIsSettledHalfASecondLater() {
        val sure = answer(Triple("dis", 1.0, 0.5), Triple("jarvis", 1.0, 1.0))
        val spotter = PhraseSpotter("dis jarvis") { Script(guessAt = 16_000, settledAnswer = sure) }
        // Guessed at the 50th chunk, settled 25 chunks later: half a second after the end of the phrase.
        assertEquals(listOf(75 to 8_000), feed(spotter, 80))
    }

    @Test fun aRefusedGuessStartsAfresh() {
        val unsure = answer(Triple("dis", 0.2, 0.5), Triple("jarvis", 0.2, 1.0))
        val made = mutableListOf<Script>()
        val spotter = PhraseSpotter("dis jarvis") { Script(16_000, unsure).also(made::add) }
        assertTrue(feed(spotter, 160).isEmpty())
        assertEquals(3, made.size)
        assertTrue(made[0].closed && made[1].closed && !made[2].closed)
        spotter.close()
        assertTrue(made[2].closed)
    }

    @Test fun anUtteranceThatEndsFirstIsEnough() {
        val sure = answer(Triple("dis", 1.0, 0.1), Triple("jarvis", 1.0, 0.2))
        val spotter = PhraseSpotter("dis jarvis") { Script(Int.MAX_VALUE, sure, endAt = 6_400) }
        assertEquals(20 to 3_200, feed(spotter, 20).single())
    }

    @Test fun unknownWordsAreNamed() {
        val symbols = ByteArrayOutputStream().apply {
            write(byteArrayOf(7, 7))
            for (word in listOf("dis", "été")) {
                val letters = word.toByteArray()
                write(byteArrayOf(letters.size.toByte(), 0, 0, 0))
                write(letters)
                write(ByteArray(8))
            }
        }.toByteArray()
        assertEquals(emptyList<String>(), WakePhrase.unknownWords(symbols, "dis été"))
        assertEquals(listOf("di", "zorg"), WakePhrase.unknownWords(symbols, "di zorg"))
    }

    @Test fun theLatestSoundIsKept() {
        val recent = RecentSound(4)
        assertEquals(0, recent.last(3).size)
        recent.add(shortArrayOf(1, 2, 3), 3)
        recent.add(shortArrayOf(4, 5, 300), 3)
        assertEquals(listOf<Byte>(5, 0, 44, 1), recent.last(2).toList())
        assertEquals(listOf<Byte>(3, 0, 4, 0, 5, 0, 44, 1), recent.last(9).toList())
        assertEquals(0, recent.last(0).size)
    }
}
