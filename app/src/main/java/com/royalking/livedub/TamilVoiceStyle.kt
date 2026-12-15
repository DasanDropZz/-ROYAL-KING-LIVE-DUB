package com.royalking.livedub

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice

/** Lists and selects every Tamil voice exposed by the configured TTS engine. */
object TamilVoiceStyle {
    const val PREFS = "royal_king_voice_settings"
    const val KEY = "selected_tamil_voice_style" // legacy preference
    const val KEY_VOICE_ID = "selected_tamil_voice_id"

    fun availableTamilVoices(tts: TextToSpeech?): List<Voice> =
        tts?.voices
            ?.filter { it.locale.language.equals("ta", ignoreCase = true) }
            ?.distinctBy { it.name }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()

    fun selectedVoiceId(tts: TextToSpeech?, prefs: android.content.SharedPreferences): String {
        val voices = availableTamilVoices(tts)
        val savedId = prefs.getString(KEY_VOICE_ID, null)
        if (!savedId.isNullOrBlank() && voices.any { it.name == savedId }) return savedId
        val legacyIndex = prefs.getInt(KEY, 0)
        val legacyId = if (legacyIndex == 1) "indic:ta:male" else "indic:ta:female"
        return voices.firstOrNull { it.name.equals(legacyId, ignoreCase = true) }?.name
            ?: voices.firstOrNull()?.name.orEmpty()
    }

    fun apply(tts: TextToSpeech?, voiceId: String): Boolean {
        val engine = tts ?: return false
        if (voiceId.isBlank()) return false
        val voice = availableTamilVoices(engine).firstOrNull { it.name == voiceId } ?: return false
        return engine.setVoice(voice) == TextToSpeech.SUCCESS
    }
}
