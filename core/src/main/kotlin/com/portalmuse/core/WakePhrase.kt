// A wake phrase chosen by the owner, spotted with offline speech recognition: nothing to train.
package com.portalmuse.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

private const val RATE = 16_000
/** How long after a first guess the recognizer is asked to settle it. */
private const val SETTLE_SAMPLES = RATE / 2
/** Below this, a word of the phrase was more likely something else. */
private const val MIN_CONFIDENCE = 0.55

object WakePhrase {
    private const val MAX_CHARS = 40
    private val WORD = Regex("\\p{L}+(?:['-]\\p{L}+)*'?")

    /**
     * Frequent words, by language of the model. Offered to the recognizer beside the phrase so that ordinary talk
     * is heard as such: with the phrase alone, almost anything is taken for it.
     */
    private val COMMON = mapOf(
        "fr" to ("de la le et les des en un du une que est pour qui dans a par plus pas au sur ne se ce il sont ou " +
            "avec son lui je tu nous vous ils elle mais comme tout si bien aussi fait être avoir faire dire dit dis " +
            "aller voir savoir pouvoir vouloir venir prendre donner falloir devoir parler mettre moi toi oui non " +
            "merci bonjour salut alors donc très peu beaucoup encore toujours jamais rien quelque chose temps jour " +
            "an homme femme enfant monde vie main fois deux trois quatre cinq six sept huit neuf dix cent mille " +
            "grand petit bon beau nouveau vieux premier dernier autre même quand où comment pourquoi parce ici là " +
            "maintenant demain hier soir matin nuit maison porte table chambre salon cuisine bureau lumière télé " +
            "musique radio heure minute photo mot nom ça c'est j'ai y qu'il"),
        "en" to ("the of and a to in is you that it he was for on are as with his they i at be this have from or " +
            "one had by word but not what all were we when your can said there use an each which she do how their " +
            "if will up other about out many then them these so some her would make like him into time has look " +
            "two more write go see number no way could people my than first water been call who oil its now find " +
            "long down day did get come made may part hello hey yes okay thanks good new old great little house " +
            "room door kitchen light radio music today tomorrow night morning name"),
    )

    /** Two to four words in lower case, without punctuation; `null` otherwise. One word wakes too easily. */
    fun clean(input: String): String? {
        val words = input.lowercase(Locale.ROOT).replace('’', '\'').replace(Regex("[.,;:!?…\"«»]+"), " ")
            .split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size !in 2..4 || !words.all(WORD::matches)) return null
        return words.joinToString(" ").takeIf { it.length <= MAX_CHARS }
    }

    /** The language of a model, from a name such as `vosk-model-small-en-us-0.15`. */
    fun language(model: String): String = model.removePrefix("vosk-model-").removePrefix("small-").substringBefore('-')

    /** What the recognizer may answer: the phrase, its words apart, frequent words, or something unknown. */
    fun grammar(phrase: String, language: String): String {
        val answers = listOf(phrase) + phrase.split(' ') + COMMON[language]?.split(' ').orEmpty() + "[unk]"
        return JSONArray(answers.distinct()).toString()
    }

    /** True if a provisional answer of the recognizer contains the phrase. */
    fun guessed(answer: String, phrase: String): Boolean {
        val text = parse(answer)?.optString("partial") ?: return false
        return " $text ".contains(" $phrase ")
    }

    /**
     * Where the phrase ends, in seconds, in a settled answer that has it with enough confidence in each of its
     * words; `null` otherwise.
     */
    fun settled(answer: String, phrase: String): Double? {
        val words = parse(answer)?.optJSONArray("result") ?: return null
        val said = (0 until words.length()).map { words.optJSONObject(it) ?: return null }
        val wanted = phrase.split(' ')
        for (start in 0..said.size - wanted.size) {
            val run = said.subList(start, start + wanted.size)
            if (run.indices.all { run[it].optString("word") == wanted[it] && run[it].optDouble("conf") >= MIN_CONFIDENCE }) {
                return run.last().optDouble("end").takeIf { !it.isNaN() }
            }
        }
        return null
    }

    /**
     * The words of [phrase] the model does not know. [symbols]: the file of the model holding its words, each
     * written as its length on four bytes followed by its letters.
     */
    fun unknownWords(symbols: ByteArray, phrase: String): List<String> = phrase.split(' ').filter { word ->
        val letters = word.toByteArray()
        val entry = ByteBuffer.allocate(4 + letters.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(letters.size).put(letters).array()
        !contains(symbols, entry)
    }

    private fun parse(answer: String) = try {
        JSONObject(answer)
    } catch (e: JSONException) {
        null
    }

    private fun contains(data: ByteArray, wanted: ByteArray): Boolean {
        val first = wanted[0]
        var at = 0
        while (at <= data.size - wanted.size) {
            if (data[at] == first) {
                var i = 1
                while (i < wanted.size && data[at + i] == wanted[i]) i++
                if (i == wanted.size) return true
            }
            at++
        }
        return false
    }
}

/** What [PhraseSpotter] needs from a speech recognizer; answers are Vosk's JSON, with the time of each word. */
interface SpeechRecognizer : AutoCloseable {
    /** 16 bit samples at 16 kHz; true if an utterance has just ended. */
    fun accept(samples: ShortArray, count: Int): Boolean
    fun result(): String
    fun partial(): String
    /** Settles what has been heard so far. The recognizer is not used afterwards. */
    fun finalResult(): String
    override fun close()
}

/**
 * Spots [phrase] in a stream of sound. A first guess is not enough: half a second later the recognizer is asked
 * to settle it, which turns down most mistakes without waiting for the end of the sentence.
 */
class PhraseSpotter(private val phrase: String, private val create: () -> SpeechRecognizer) : AutoCloseable {
    private var recognizer = create()
    /** Samples given to the current recognizer. */
    private var fed = 0
    private var settleAt: Int? = null

    /**
     * `null` while the phrase is not heard; otherwise the number of samples that followed it, up to the last one
     * given.
     */
    fun feed(samples: ShortArray, count: Int): Int? {
        fed += count
        if (recognizer.accept(samples, count)) {
            settleAt = null
            return after(recognizer.result())
        }
        val due = settleAt
        if (due == null) {
            if (WakePhrase.guessed(recognizer.partial(), phrase)) settleAt = fed + SETTLE_SAMPLES
            return null
        }
        if (fed < due) return null
        val tail = after(recognizer.finalResult())
        recognizer.close()
        recognizer = create()
        fed = 0
        settleAt = null
        return tail
    }

    private fun after(answer: String): Int? =
        WakePhrase.settled(answer, phrase)?.let { end -> (fed - (end * RATE).toInt()).coerceIn(0, fed) }

    override fun close() = recognizer.close()
}
