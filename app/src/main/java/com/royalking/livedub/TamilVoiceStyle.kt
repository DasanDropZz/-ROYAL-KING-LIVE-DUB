package com.royalking.livedub

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/**
 * Selects the actual Tamil voices installed in the phone's TTS engine.
 * Voice I is Female and Voice II is Male, as confirmed in Android voice data.
 */
object TamilVoiceStyle {
    const val PREFS = "royal_king_voice_settings"
    const val KEY = "selected_tamil_voice_style"

    data class Style(val name: String)

    val styles = listOf(
        Style("Female • Voice I"),
        Style("Male • Voice II")
    )

    fun availableTamilVoices(tts: TextToSpeech?): List<Voice> {
        val candidates = tts?.voices
            ?.filter { it.locale.language.equals("ta", ignoreCase = true) }
            .orEmpty()
            .distinctBy { it.name }

        if (candidates.isEmpty()) return emptyList()

        // Prefer explicit gender markers when the TTS engine exposes them.
        val female = candidates.firstOrNull {
            it.name.contains("female", ignoreCase = true)
        }
        val male = candidates.firstOrNull {
            it.name.contains("male", ignoreCase = true) &&
                !it.name.contains("female", ignoreCase = true)
        }

        if (female != null && male != null) {
            return listOf(female, male)
        }

        // Otherwise retain the engine's own Voice I / Voice II order.
        return candidates
    }

    fun apply(tts: TextToSpeech?, index: Int): Boolean {
        val voices = availableTamilVoices(tts)
        val selected = voices.getOrNull(index.coerceIn(0, styles.lastIndex))
            ?: return false

        return tts?.setVoice(selected) == TextToSpeech.SUCCESS
    }
}
