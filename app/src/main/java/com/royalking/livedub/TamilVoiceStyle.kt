package com.royalking.livedub

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice

/**
 * Selects the installed Tamil voice explicitly.
 *
 * The user confirmed that the first Tamil voice exposed by NekoSpeak is
 * female and the second is male. Keep this order stable and apply the
 * selected Voice object after setLanguage() has selected Tamil.
 */
object TamilVoiceStyle {
    const val PREFS = "royal_king_voice_settings"
    const val KEY = "selected_tamil_voice_style"

    data class Style(val name: String)

    val styles = listOf(
        Style("Female"),
        Style("Male")
    )

    fun availableTamilVoices(tts: TextToSpeech?): List<Voice> =
        tts?.voices
            ?.filter { it.locale.language.equals("ta", ignoreCase = true) }
            ?.distinctBy { it.name }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()

    fun voiceLabel(tts: TextToSpeech?, index: Int): String {
        val voices = availableTamilVoices(tts)
        val voice = voices.getOrNull(index) ?: return "Tamil voice unavailable"
        val gender = styles.getOrNull(index)?.name ?: "Tamil"
        return "$gender • ${voice.name}"
    }

    fun apply(tts: TextToSpeech?, index: Int): Boolean {
        tts ?: return false
        val voice = availableTamilVoices(tts).getOrNull(index) ?: return false
        return tts.setVoice(voice) == TextToSpeech.SUCCESS
    }
}
