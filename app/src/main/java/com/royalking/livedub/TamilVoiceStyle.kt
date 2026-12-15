package com.royalking.livedub

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice

/**
 * Uses the actual Tamil voices exposed by the phone's installed TTS engine.
 * The engine does not reliably expose gender labels, so the app displays the
 * real voice names and lets the user audition each voice before choosing.
 */
object TamilVoiceStyle {
    const val PREFS = "royal_king_voice_settings"
    const val KEY = "selected_tamil_voice_style"

    data class Style(val name: String)

    val styles = listOf(
        Style("Tamil Voice I"),
        Style("Tamil Voice II")
    )

    fun availableTamilVoices(tts: TextToSpeech?): List<Voice> =
        tts?.voices
            ?.filter { it.locale.language.equals("ta", ignoreCase = true) }
            ?.distinctBy { it.name }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()

    fun voiceLabel(tts: TextToSpeech?, index: Int): String {
        val voice = availableTamilVoices(tts).getOrNull(index) ?: return "Not available"
        return voice.name
    }

    fun apply(tts: TextToSpeech?, index: Int): Boolean {
        val selected = availableTamilVoices(tts).getOrNull(index) ?: return false
        val result = tts?.setVoice(selected) ?: return false
        return result == TextToSpeech.SUCCESS
    }
}
