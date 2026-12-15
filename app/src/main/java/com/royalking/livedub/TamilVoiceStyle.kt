package com.royalking.livedub

import android.speech.tts.TextToSpeech

/**
 * Four selectable delivery styles using the Tamil voice installed on the phone.
 * These adjust pitch and speaking rate; they do not install additional voice packs.
 */
object TamilVoiceStyle {
    const val PREFS = "royal_king_voice_settings"
    const val KEY = "selected_tamil_voice_style"

    data class Style(
        val name: String,
        val pitch: Float,
        val rate: Float
    )

    val styles = listOf(
        Style("Male • Deep", 0.82f, 0.92f),
        Style("Male • Natural", 0.96f, 1.00f),
        Style("Female • Soft", 1.18f, 0.96f),
        Style("Female • Bright", 1.34f, 1.04f)
    )

    fun apply(tts: TextToSpeech?, index: Int) {
        val style = styles[index.coerceIn(0, styles.lastIndex)]
        tts?.setPitch(style.pitch)
        tts?.setSpeechRate(style.rate)
    }
}
