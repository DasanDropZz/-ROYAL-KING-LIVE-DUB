package com.royalking.livedub

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice

/**
 * Leaves voice selection to the active system TTS engine (NekoSpeak).
 *
 * NekoSpeak's voice IDs exposed to Android are generic locale IDs and do not
 * reliably identify gender. Calling setVoice() with an alphabetically chosen
 * ID can override the Male/Female voice selected inside NekoSpeak. Therefore
 * the app must preserve the engine's selected default voice until it has
 * reliable gender-labelled voice IDs for automatic switching.
 */
object TamilVoiceStyle {
    const val PREFS = "royal_king_voice_settings"
    const val KEY = "selected_tamil_voice_style"

    data class Style(val name: String)

    val styles = listOf(
        Style("System selected voice"),
        Style("System selected voice")
    )

    fun availableTamilVoices(tts: TextToSpeech?): List<Voice> =
        tts?.voices
            ?.filter { it.locale.language.equals("ta", ignoreCase = true) }
            ?.distinctBy { it.name }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()

    fun voiceLabel(tts: TextToSpeech?, index: Int): String {
        val voices = availableTamilVoices(tts)
        return voices.getOrNull(index)?.name ?: "NekoSpeak default"
    }

    /**
     * Do not call TextToSpeech.setVoice here. The selected NekoSpeak voice
     * should remain active for both the activity and live dubbing service.
     */
    fun apply(tts: TextToSpeech?, index: Int): Boolean =
        tts != null && availableTamilVoices(tts).isNotEmpty()
}
