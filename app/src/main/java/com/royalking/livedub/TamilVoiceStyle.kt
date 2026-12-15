package com.royalking.livedub

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice

/**
 * Shows the Tamil voices exposed by the active TTS engine without guessing
 * their gender. The engine's voice IDs are not reliable gender labels.
 */
object TamilVoiceStyle {
    const val PREFS = "royal_king_voice_settings"
    const val KEY = "selected_tamil_voice_style"

    data class Style(val name: String)

    val styles = listOf(
        Style("Tamil voice 1"),
        Style("Tamil voice 2")
    )

    fun availableTamilVoices(tts: TextToSpeech?): List<Voice> =
        tts?.voices
            ?.filter { it.locale.language.equals("ta", ignoreCase = true) }
            ?.distinctBy { it.name }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()

    fun voiceLabel(tts: TextToSpeech?, index: Int): String {
        val voice = availableTamilVoices(tts).getOrNull(index)
            ?: return "Tamil voice unavailable"
        return voice.name
    }

    /**
     * Do not force a voice until the active engine's IDs are verified.
     * This preserves the voice configured inside the user's TTS engine.
     */
    fun apply(tts: TextToSpeech?, index: Int): Boolean {
        val engine = tts ?: return false
        val voice = availableTamilVoices(engine).getOrNull(index) ?: return false
        return engine.setVoice(voice) == TextToSpeech.SUCCESS
    }
}
