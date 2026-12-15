package com.royalking.livedub

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice

/**
 * Maps the NekoSpeak Tamil voice IDs to their actual gender labels.
 */
object TamilVoiceStyle {
    const val PREFS = "royal_king_voice_settings"
    const val KEY = "selected_tamil_voice_style"

    data class Style(val name: String, val voiceId: String)

    // NekoSpeak exposes these exact IDs on the user's device.
    val styles = listOf(
        Style("Female", "indic:ta:female"),
        Style("Male", "indic:ta:male")
    )

    fun availableTamilVoices(tts: TextToSpeech?): List<Voice> {
        val voices = tts?.voices
            ?.filter { it.locale.language.equals("ta", ignoreCase = true) }
            .orEmpty()

        // Keep the app's Female / Male choices in a stable, known order.
        return styles.mapNotNull { style ->
            voices.firstOrNull { it.name.equals(style.voiceId, ignoreCase = true) }
        } + voices.filter { voice ->
            styles.none { it.voiceId.equals(voice.name, ignoreCase = true) }
        }.sortedBy { it.name.lowercase() }
    }

    fun voiceLabel(tts: TextToSpeech?, index: Int): String {
        val style = styles.getOrNull(index) ?: return "Tamil voice unavailable"
        val voice = availableTamilVoices(tts)
            .firstOrNull { it.name.equals(style.voiceId, ignoreCase = true) }
            ?: return "Tamil voice unavailable"
        return style.name
    }

    fun apply(tts: TextToSpeech?, index: Int): Boolean {
        val engine = tts ?: return false
        val style = styles.getOrNull(index) ?: return false
        val voice = engine.voices
            ?.firstOrNull { it.name.equals(style.voiceId, ignoreCase = true) }
            ?: return false
        return engine.setVoice(voice) == TextToSpeech.SUCCESS
    }
}
