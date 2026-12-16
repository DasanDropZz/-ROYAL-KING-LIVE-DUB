
package com.royalking.livedub

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.net.Uri
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

private data class SourceLanguage(
    val label: String,
    val speechTag: String,
    val mlKitCode: String
)

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {

    private val gold = Color(0xFFD4AF37)
    private val dark = Color(0xFF101010)

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val translationGeneration = AtomicLong(0)

    private var selectedLanguage by mutableStateOf(
        SourceLanguage("English", "en-IN", "en")
    )

    private var listening by mutableStateOf(false)
    private var screenCaptureStarted by mutableStateOf(false)
    private var status by mutableStateOf("Ready. Choose a language.")
    private var sourceText by mutableStateOf("")
    private var tamilText by mutableStateOf("")
    private var selectedVoiceId by mutableStateOf("")
    private var voiceMenuExpanded by mutableStateOf(false)

    private val languages = listOf(
        SourceLanguage("English", "en-IN", "en"),
        SourceLanguage("Hindi", "hi-IN", "hi"),
        SourceLanguage("Telugu", "te-IN", "te"),
        SourceLanguage("Kannada", "kn-IN", "kn"),
        SourceLanguage("Malayalam", "ml-IN", "ml"),
        SourceLanguage("French", "fr-FR", "fr"),
        SourceLanguage("Spanish", "es-ES", "es"),
        SourceLanguage("German", "de-DE", "de"),
        SourceLanguage("Japanese", "ja-JP", "ja"),
        SourceLanguage("Korean", "ko-KR", "ko"),
        SourceLanguage("Arabic", "ar-SA", "ar"),
        SourceLanguage("Chinese", "zh-CN", "zh")
    )

    private val permissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) startListeningNow()
            else status = "Microphone permission is required."
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            status = if (granted) {
                "Notification permission granted."
            } else {
                "Notification permission denied."
            }
        }

    private val screenCaptureLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->

            if (result.resultCode == RESULT_OK && result.data != null) {

                val serviceIntent = Intent(
                    this,
                    LiveDubService::class.java
                ).apply {
                    putExtra(
                        LiveDubService.EXTRA_RESULT_CODE,
                        result.resultCode
                    )
                    putExtra(
                        LiveDubService.EXTRA_RESULT_DATA,
                        result.data
                    )
                    putExtra(
                        LiveDubService.EXTRA_SOURCE_LANGUAGE,
                        selectedLanguage.label
                    )
                }

                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(serviceIntent)
                    } else {
                        startService(serviceIntent)
                    }

                    screenCaptureStarted = true
                    status = "Screen audio capture requested."

                } catch (e: Exception) {
                    screenCaptureStarted = false
                    status = "Service error: ${e.localizedMessage}"
                }

            } else {
                status = "Screen capture permission cancelled."
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        tts = TextToSpeech(this, this, "com.nekospeak.tts")

        if (
            Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(
                Manifest.permission.POST_NOTIFICATIONS
            )
        }

        setContent {
            RoyalKingScreen()
        }
    }

    override fun onInit(statusCode: Int) {
        ttsReady = statusCode == TextToSpeech.SUCCESS

        if (ttsReady) {
            tts?.language = Locale("ta", "IN")
            val prefs = getSharedPreferences(TamilVoiceStyle.PREFS, MODE_PRIVATE)
            selectedVoiceId = TamilVoiceStyle.selectedVoiceId(tts, prefs)
            if (selectedVoiceId.isNotBlank()) {
                TamilVoiceStyle.apply(tts, selectedVoiceId)
                prefs.edit().putString(TamilVoiceStyle.KEY_VOICE_ID, selectedVoiceId).apply()
            }
            val voices = TamilVoiceStyle.availableTamilVoices(tts)
            val installedEngines = tts?.engines.orEmpty().joinToString(" / ") { "${it.label} [${it.name}]" }
            status = "NekoSpeak Tamil voices detected: ${voices.size} | Active: ${tts?.voice?.name ?: "unknown"} | Engines: $installedEngines"
        }
    }

    @Composable
    private fun RoyalKingScreen() {

        var expanded by remember { mutableStateOf(false) }

        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = gold,
                onPrimary = Color.Black,
                background = dark,
                surface = Color(0xFF1B1B1B),
                onSurface = Color.White
            )
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = dark
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {

                    Spacer(Modifier.height(24.dp))

                    Text("♛", color = gold, fontSize = 48.sp)

                    Text(
                        "ROYAL KING",
                        color = gold,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Black
                    )

                    Text(
                        "LIVE DUB",
                        color = Color.White,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 5.sp
                    )

                    Spacer(Modifier.height(8.dp))

                    Text(
                        "Speak in another language • Hear Tamil",
                        color = Color.LightGray
                    )

                    Spacer(Modifier.height(28.dp))

                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF202020)
                        )
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {

                            Text(
                                "SOURCE LANGUAGE",
                                color = gold,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(Modifier.height(8.dp))

                            Box {
                                OutlinedButton(
                                    onClick = { expanded = true },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        selectedLanguage.label,
                                        color = Color.White
                                    )
                                }

                                DropdownMenu(
                                    expanded = expanded,
                                    onDismissRequest = {
                                        expanded = false
                                    }
                                ) {
                                    languages.forEach { language ->
                                        DropdownMenuItem(
                                            text = { Text(language.label) },
                                            onClick = {
                                                selectedLanguage = language
                                                expanded = false
                                            }
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(14.dp))

                            Text(
                                "TAMIL DUBBING VOICE",
                                color = gold,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(6.dp))
                            Box {
                                OutlinedButton(
                                    onClick = { voiceMenuExpanded = true },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        selectedVoiceId.ifBlank { "Choose installed Tamil voice" },
                                        color = Color.White
                                    )
                                }
                                DropdownMenu(
                                    expanded = voiceMenuExpanded,
                                    onDismissRequest = { voiceMenuExpanded = false }
                                ) {
                                    TamilVoiceStyle.availableTamilVoices(tts).forEach { voice ->
                                        DropdownMenuItem(
                                            text = { Text(voice.name) },
                                            onClick = {
                                                selectedVoiceId = voice.name
                                                getSharedPreferences(TamilVoiceStyle.PREFS, MODE_PRIVATE)
                                                    .edit().putString(TamilVoiceStyle.KEY_VOICE_ID, voice.name).apply()
                                                ttsReady = false
                                                try {
                                                    tts?.stop()
                                                    tts?.shutdown()
                                                } catch (_: Exception) {
                                                }
                                                tts = TextToSpeech(
                                                    this@MainActivity,
                                                    this@MainActivity,
                                                    "com.nekospeak.tts"
                                                )
                                                if (screenCaptureStarted) {
                                                    val voiceIntent = Intent(
                                                        this@MainActivity,
                                                        LiveDubService::class.java
                                                    ).apply {
                                                        action = LiveDubService.ACTION_SET_VOICE_STYLE
                                                        putExtra(LiveDubService.EXTRA_VOICE_ID, voice.name)
                                                    }
                                                    startService(voiceIntent)
                                                }
                                                voiceMenuExpanded = false
                                                status = "Switching to ${voice.name}… wait for TTS to reconnect."
                                            }
                                        )
                                    }
                                }
                            }
                            Text(
                                "All Tamil voices detected from NekoSpeak are listed here. Tap PLAY TAMIL VOICE to test your selection.",
                                color = Color.Gray,
                                fontSize = 11.sp
                            )

                            Spacer(Modifier.height(12.dp))

                            Button(
                                onClick = {
                                    if (listening) {
                                        stopListening()
                                    } else {
                                        if (
                                            ContextCompat.checkSelfPermission(
                                                this@MainActivity,
                                                Manifest.permission.RECORD_AUDIO
                                            ) == PackageManager.PERMISSION_GRANTED
                                        ) {
                                            startListeningNow()
                                        } else {
                                            permissionLauncher.launch(
                                                Manifest.permission.RECORD_AUDIO
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = gold,
                                    contentColor = Color.Black
                                )
                            ) {
                                Text(
                                    if (listening) "STOP LISTENING"
                                    else "START LIVE MIC DUB",
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(Modifier.height(12.dp))

                            Button(
                                onClick = {
                                    if (screenCaptureStarted) {
                                        stopScreenCapture()
                                    } else {
                                        requestScreenCapture()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF333333),
                                    contentColor = gold
                                )
                            ) {
                                Text(
                                    if (screenCaptureStarted) {
                                        "STOP SCREEN SHARE"
                                    } else {
                                        "START SCREEN SHARE"
                                    },
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(Modifier.height(8.dp))

                            Text(
                                status,
                                color = Color.LightGray,
                                fontSize = 13.sp
                            )
                        }
                    }

                    Spacer(Modifier.height(18.dp))

                    OutputCard(
                        "ORIGINAL SPEECH",
                        sourceText.ifBlank {
                            "Recognized speech will appear here."
                        }
                    )

                    Spacer(Modifier.height(12.dp))

                    OutputCard(
                        "TAMIL TRANSLATION",
                        tamilText.ifBlank {
                            "தமிழ் மொழிபெயர்ப்பு இங்கே தோன்றும்."
                        }
                    )

                    Spacer(Modifier.height(12.dp))

                    OutlinedButton(
                        onClick = {
                            if (tamilText.isNotBlank() && ttsReady) {
                                speakTamil(tamilText, "royal-tamil")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "▶ PLAY TAMIL VOICE",
                            color = gold,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(Modifier.height(20.dp))

                    Text(
                        "ROYAL KING • LIVE AUDIO CAPTURE TEST",
                        color = Color.Gray,
                        fontSize = 11.sp
                    )

                    Text(
                        "Screen-share supports English, Hindi, Telugu, French, Spanish, German, Japanese, Korean and Chinese models. First use downloads that language model.",
                        color = Color.Gray,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }

    @Composable
    private fun OutputCard(title: String, body: String) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = Color(0xFF202020)
            )
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Text(
                    title,
                    color = gold,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    body,
                    color = Color.White,
                    fontSize = 16.sp
                )
            }
        }
    }

    // Re-apply the chosen NekoSpeak voice immediately before every utterance.
    // Some TTS engines fall back to their default voice between language and speak calls.
    private fun speakTamil(text: String, utteranceId: String) {
        val engine = tts ?: return
        if (!ttsReady || text.isBlank()) return

        val voiceId = selectedVoiceId.ifBlank {
            TamilVoiceStyle.selectedVoiceId(engine, getSharedPreferences(TamilVoiceStyle.PREFS, MODE_PRIVATE))
        }
        val applied = TamilVoiceStyle.apply(engine, voiceId)
        val activeVoice = engine.voice?.name ?: "unknown"
        status = "Tamil voice: $activeVoice | Applied: $applied"

        // Pin the Mithi Flash model and exact selected voice for NekoSpeak.
        // setVoice() alone can be lost when the engine resolves a request.
        val synthesisParams = Bundle().apply {
            putString("com.nekospeak.tts.modelId", "mithi_flash")
            putString("com.nekospeak.tts.previewVoice", voiceId)
        }
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, synthesisParams, utteranceId)
    }

    private fun requestScreenCapture() {
        val screenSupportedLanguages = setOf(
            "English", "Hindi", "Telugu", "French", "Spanish",
            "German", "Japanese", "Korean", "Chinese"
        )
        if (selectedLanguage.label !in screenSupportedLanguages) {
            status = "Screen-share STT model is not available for ${selectedLanguage.label} yet. MIC mode can still use Android speech recognition."
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !Settings.canDrawOverlays(this)
        ) {
            status = "Allow the ROYAL KING floating control, then tap START SCREEN SHARE again."
            val overlayIntent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(overlayIntent)
            return
        }

        val manager = getSystemService(
            Context.MEDIA_PROJECTION_SERVICE
        ) as MediaProjectionManager

        screenCaptureLauncher.launch(
            manager.createScreenCaptureIntent()
        )
    }

    private fun stopScreenCapture() {

        // Invalidate every pending translation callback.
        translationGeneration.incrementAndGet()

        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }

        speechRecognizer = null
        listening = false

        // Stop MainActivity TTS.
        try {
            tts?.stop()
        } catch (_: Exception) {
        }

        // Stop background dubbing service.
        stopService(
            Intent(this, LiveDubService::class.java)
        )

        screenCaptureStarted = false
        status = "Screen share stopped. Tamil voice stopped."
    }

    private fun startListeningNow() {

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status = "Speech recognition is unavailable."
            return
        }

        speechRecognizer?.destroy()

        speechRecognizer = SpeechRecognizer
            .createSpeechRecognizer(this)
            .also { recognizer ->

                recognizer.setRecognitionListener(
                    object : RecognitionListener {

                        override fun onReadyForSpeech(params: Bundle?) {
                            status = "Listening... speak now."
                        }

                        override fun onBeginningOfSpeech() {
                            listening = true
                        }

                        override fun onRmsChanged(rmsdB: Float) {}

                        override fun onBufferReceived(buffer: ByteArray?) {}

                        override fun onEndOfSpeech() {
                            listening = false
                            status = "Processing speech..."
                        }

                        override fun onError(error: Int) {
                            listening = false
                            status = "Speech error $error. Try again."
                        }

                        override fun onResults(results: Bundle?) {
                            listening = false

                            val text = results
                                ?.getStringArrayList(
                                    SpeechRecognizer.RESULTS_RECOGNITION
                                )
                                ?.firstOrNull()
                                .orEmpty()

                            if (text.isNotBlank()) {
                                sourceText = text
                                translateToTamil(text)
                            } else {
                                status = "No speech detected."
                            }
                        }

                        override fun onPartialResults(
                            partialResults: Bundle?
                        ) {
                            val partial = partialResults
                                ?.getStringArrayList(
                                    SpeechRecognizer.RESULTS_RECOGNITION
                                )
                                ?.firstOrNull()

                            if (!partial.isNullOrBlank()) {
                                sourceText = partial
                            }
                        }

                        override fun onEvent(
                            eventType: Int,
                            params: Bundle?
                        ) {}
                    }
                )
            }

        val intent = Intent(
            RecognizerIntent.ACTION_RECOGNIZE_SPEECH
        ).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE,
                selectedLanguage.speechTag
            )
            putExtra(
                RecognizerIntent.EXTRA_PARTIAL_RESULTS,
                true
            )
            putExtra(
                RecognizerIntent.EXTRA_MAX_RESULTS,
                1
            )
        }

        listening = true
        status = "Starting microphone..."

        speechRecognizer?.startListening(intent)
    }

    private fun translateToTamil(text: String) {
        val requestGeneration = translationGeneration.get()
        val language = selectedLanguage.label
        status = "Gemini is translating..."

        Thread {
            try {
                val translated = GeminiTranslator.translate(text, language)
                runOnUiThread {
                    if (requestGeneration != translationGeneration.get()) return@runOnUiThread
                    tamilText = translated
                    status = "Gemini Tamil translation ready."
                    if (ttsReady) {
                        speakTamil(translated, "royal-auto")
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    if (requestGeneration == translationGeneration.get()) {
                        status = "Gemini translation failed: ${error.localizedMessage}"
                    }
                }
            }
        }.apply { name = "RoyalGeminiMicTranslate"; start() }
    }

    private fun stopListening() {
        translationGeneration.incrementAndGet()

        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }

        try {
            tts?.stop()
        } catch (_: Exception) {
        }

        listening = false
        status = "Stopped."
    }

    override fun onDestroy() {
        translationGeneration.incrementAndGet()

        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }

        speechRecognizer = null

        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }

        tts = null
        ttsReady = false

        super.onDestroy()
    }
}
