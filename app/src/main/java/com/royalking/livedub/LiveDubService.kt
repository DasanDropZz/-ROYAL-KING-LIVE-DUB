
package com.royalking.livedub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.sqrt
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipInputStream

class LiveDubService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_SOURCE_LANGUAGE = "source_language"
        const val ACTION_SET_VOICE_STYLE = "com.royalking.livedub.SET_VOICE_STYLE"
        const val EXTRA_VOICE_STYLE = "voice_style" // legacy compatibility
        const val EXTRA_VOICE_ID = "voice_id"

        private const val CHANNEL_ID = "royal_live_dub"
        private const val NOTIFICATION_ID = 101
        private const val TAG = "RoyalLiveDub"

        private const val DUPLICATE_WINDOW_MS = 10000L
        private const val MAX_PENDING_TTS = 12
        private const val ninePitchWindow = 9
    }

    private var projection: MediaProjection? = null
    @Volatile
    private var selectedSourceLanguage = "English"
    private var windowManager: WindowManager? = null
    private var floatingControls: android.view.View? = null
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null

    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var tts: TextToSpeech? = null

    @Volatile
    private var capturing = false

    @Volatile
    private var ttsReady = false

    private val pendingTts = AtomicInteger(0)
    private val pendingTranslations = AtomicInteger(0)
    private val translationExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "RoyalGeminiQueue")
    }
    private val sessionGeneration = AtomicLong(0)
    private val duplicateLock = Any()
    private val ttsLock = Any()
    private lateinit var audioManager: AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    // Keep TTS outside MEDIA/GAME capture usages to prevent the dub
    // from being re-captured and fed back into speech recognition.
    private val ttsAudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
    // Request focus as media so players that honor Android audio focus
    // can duck their original soundtrack while Tamil speech is playing.
    private val focusAudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    private var lastSpokenText = ""
    private var lastSpokenTime = 0L
    private var lastAcceptedWords = emptyList<String>()
    private val pitchLock = Any()
    private val recentPitchHz = ArrayList<Float>()
    private var consecutiveQuietFrames = 0
    private var lastAcceptedTime = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioFocusRequest = AudioFocusRequest.Builder(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        )
            .setAudioAttributes(focusAudioAttributes)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { }
            .build()
        tts = TextToSpeech(this, this, "com.nekospeak.tts")
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.setAudioAttributes(ttsAudioAttributes)
            val result = tts?.setLanguage(Locale("ta", "IN"))
            // Slightly slower Tamil delivery improves word separation and intelligibility.
            tts?.setSpeechRate(1.0f)
            val prefs = getSharedPreferences(TamilVoiceStyle.PREFS, MODE_PRIVATE)
            val voiceId = TamilVoiceStyle.selectedVoiceId(tts, prefs)
            val voiceApplied = TamilVoiceStyle.apply(tts, voiceId)
            Log.d(TAG, "TTS engine: ${tts?.defaultEngine}; requested voice ID: $voiceId; active voice: ${tts?.voice?.name}; voice apply: $voiceApplied")

            ttsReady =
                result != TextToSpeech.LANG_MISSING_DATA &&
                result != TextToSpeech.LANG_NOT_SUPPORTED

            tts?.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {

                    override fun onStart(utteranceId: String?) {
                    }

                    override fun onDone(utteranceId: String?) {
                        val remaining = pendingTts.updateAndGet {
                            (it - 1).coerceAtLeast(0)
                        }
                        if (remaining == 0) abandonDubbingAudioFocus()
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        val remaining = pendingTts.updateAndGet {
                            (it - 1).coerceAtLeast(0)
                        }
                        if (remaining == 0) abandonDubbingAudioFocus()
                    }

                    override fun onError(
                        utteranceId: String?,
                        errorCode: Int
                    ) {
                        val remaining = pendingTts.updateAndGet {
                            (it - 1).coerceAtLeast(0)
                        }
                        if (remaining == 0) abandonDubbingAudioFocus()
                    }

                    override fun onStop(
                        utteranceId: String?,
                        interrupted: Boolean
                    ) {
                        pendingTts.set(0)
                    }
                }
            )
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        if (intent?.action == ACTION_SET_VOICE_STYLE) {
            val voiceId = intent.getStringExtra(EXTRA_VOICE_ID)
                ?: run {
                    val legacyIndex = intent.getIntExtra(
                        EXTRA_VOICE_STYLE,
                        getSharedPreferences(TamilVoiceStyle.PREFS, MODE_PRIVATE)
                            .getInt(TamilVoiceStyle.KEY, 0)
                    )
                    if (legacyIndex == 1) "indic:ta:male" else "indic:ta:female"
                }

            getSharedPreferences(TamilVoiceStyle.PREFS, MODE_PRIVATE)
                .edit().putString(TamilVoiceStyle.KEY_VOICE_ID, voiceId).apply()

            synchronized(ttsLock) {
                // Reconnect NekoSpeak to begin a clean synthesis session for this voice.
                ttsReady = false
                try {
                    tts?.stop()
                    tts?.shutdown()
                } catch (_: Exception) {
                }
                tts = TextToSpeech(this, this, "com.nekospeak.tts")
                Log.d(TAG, "Reinitializing NekoSpeak for voice ID: $voiceId")
            }
            return START_STICKY
        }

        val notification = buildNotification("Preparing live dubbing...")

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Foreground start failed", e)
            stopSelf()
            return START_NOT_STICKY
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            stopSelf()
            return START_NOT_STICKY
        }

        selectedSourceLanguage = intent?.getStringExtra(EXTRA_SOURCE_LANGUAGE)
            ?.takeIf { it.isNotBlank() } ?: "English"

        val resultCode =
            intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0

        val resultData: Intent? =
            if (Build.VERSION.SDK_INT >= 33) {
                intent?.getParcelableExtra(
                    EXTRA_RESULT_DATA,
                    Intent::class.java
                )
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableExtra(EXTRA_RESULT_DATA)
            }

        if (resultCode == 0 || resultData == null) {
            updateNotification("Screen capture permission missing")
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val manager = getSystemService(
                Context.MEDIA_PROJECTION_SERVICE
            ) as MediaProjectionManager

            projection = manager.getMediaProjection(
                resultCode,
                resultData
            )

            showFloatingControls()

            projection?.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        Log.d(TAG, "Media projection stopped")
                        stopCapture()
                        stopSelf()
                    }
                },
                null
            )

            Thread {
                try {
                    updateNotification("Loading $selectedSourceLanguage speech model...")
                    prepareModel(selectedSourceLanguage)

                    if (!capturing && projection != null) {
                        startAudioCapture()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Model or audio setup failed", e)
                    updateNotification("Error: ${e.localizedMessage}")
                    stopSelf()
                }
            }.start()

        } catch (e: Exception) {
            Log.e(TAG, "Projection failed", e)
            updateNotification("Screen capture failed")
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private data class VoskModelSpec(
        val folderName: String,
        val downloadUrl: String,
        val bundledAsset: String? = null
    )

    private fun modelSpec(language: String): VoskModelSpec {
        val base = "https://alphacephei.com/vosk/models/"
        return when (language) {
            "English" -> VoskModelSpec(
                "vosk-model-small-en-us-0.15",
                base + "vosk-model-small-en-us-0.15.zip",
                "vosk-model-en-us-0.15.zip"
            )
            "Hindi" -> VoskModelSpec("vosk-model-small-hi-0.22", base + "vosk-model-small-hi-0.22.zip")
            "Telugu" -> VoskModelSpec("vosk-model-small-te-0.42", base + "vosk-model-small-te-0.42.zip")
            "French" -> VoskModelSpec("vosk-model-small-fr-0.22", base + "vosk-model-small-fr-0.22.zip")
            "Spanish" -> VoskModelSpec("vosk-model-small-es-0.42", base + "vosk-model-small-es-0.42.zip")
            "German" -> VoskModelSpec("vosk-model-small-de-0.15", base + "vosk-model-small-de-0.15.zip")
            "Japanese" -> VoskModelSpec("vosk-model-small-ja-0.22", base + "vosk-model-small-ja-0.22.zip")
            "Korean" -> VoskModelSpec("vosk-model-small-ko-0.22", base + "vosk-model-small-ko-0.22.zip")
            "Chinese" -> VoskModelSpec("vosk-model-small-cn-0.22", base + "vosk-model-small-cn-0.22.zip")
            else -> throw IllegalArgumentException("Screen dubbing model is not available for $language")
        }
    }

    private fun prepareModel(language: String) {
        val spec = modelSpec(language)
        val modelDirectory = File(filesDir, "vosk-${language.lowercase(Locale.ROOT)}")
        val acousticModel = File(modelDirectory, "am")
        val graphDirectory = File(modelDirectory, "graph")

        if (!acousticModel.exists() || !graphDirectory.exists()) {
            downloadAndExtractModel(modelDirectory, spec)
        }

        model = Model(modelDirectory.absolutePath)
        recognizer = Recognizer(model, 16000.0f)
        updateNotification("$language speech model ready")
    }

    private fun downloadAndExtractModel(destination: File, spec: VoskModelSpec) {
        val zipFile = File(filesDir, "${spec.folderName}.zip")
        var bundledModelCopied = false

        if (spec.bundledAsset != null) {
            bundledModelCopied = try {
                assets.open(spec.bundledAsset).use { input ->
                    FileOutputStream(zipFile).use { output -> input.copyTo(output) }
                }
                true
            } catch (_: java.io.IOException) {
                false
            }
        }

        if (!bundledModelCopied) {
            val connection = URL(spec.downloadUrl).openConnection() as HttpURLConnection
            connection.connectTimeout = 30000
            connection.readTimeout = 120000
            connection.instanceFollowRedirects = true
            try {
                connection.connect()
                if (connection.responseCode !in 200..299) {
                    throw IllegalStateException("Speech model download failed (HTTP ${connection.responseCode})")
                }
                connection.inputStream.use { input ->
                    FileOutputStream(zipFile).use { output -> input.copyTo(output) }
                }
            } finally {
                connection.disconnect()
            }
        }

        if (zipFile.length() < 1000000L) {
            zipFile.delete()
            throw IllegalStateException("Speech model download incomplete")
        }

        if (destination.exists()) destination.deleteRecursively()
        destination.mkdirs()

        ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry
            val prefix = spec.folderName + "/"
            while (entry != null) {
                val relativeName = entry.name.removePrefix(prefix)
                if (relativeName.isNotEmpty()) {
                    val outputFile = File(destination, relativeName)
                    if (!outputFile.canonicalPath.startsWith(destination.canonicalPath + File.separator)) {
                        throw SecurityException("Invalid model archive path")
                    }
                    if (entry.isDirectory) {
                        outputFile.mkdirs()
                    } else {
                        outputFile.parentFile?.mkdirs()
                        FileOutputStream(outputFile).use { output -> zip.copyTo(output) }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        zipFile.delete()
    }

    private fun startAudioCapture() {
        val mediaProjection = projection ?: return

        val config =
            android.media.AudioPlaybackCaptureConfiguration.Builder(
                mediaProjection
            )
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .excludeUid(applicationInfo.uid)
                .build()

        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(16000)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        val bufferSize = AudioRecord.getMinBufferSize(
            16000,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        if (bufferSize <= 0) {
            throw IllegalStateException("Invalid audio buffer")
        }

        audioRecord = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSize * 2)
            .setAudioPlaybackCaptureConfig(config)
            .build()

        if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
            throw IllegalStateException("Audio capture initialization failed")
        }

        synchronized(duplicateLock) {
            lastAcceptedWords = emptyList()
            lastAcceptedTime = 0L
        }

        sessionGeneration.incrementAndGet()
        capturing = true
        audioRecord?.startRecording()
        updateNotification("Listening for $selectedSourceLanguage speech...")

        captureThread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val buffer = ShortArray(bufferSize)
            var previousPartialWords = emptyList<String>()
            var committedWords = emptyList<String>()

            while (capturing) {
                val count = audioRecord?.read(
                    buffer,
                    0,
                    buffer.size
                ) ?: 0

                if (count <= 0) continue
                if (!capturing) break
                updateSpeakerPitch(buffer, count)

                try {
                    val currentRecognizer = recognizer ?: continue
                    val completed = currentRecognizer.acceptWaveForm(
                        buffer,
                        count
                    )

                    if (!capturing) break

                    if (!completed) {
                        // Use only the prefix that remains unchanged across consecutive
                        // Vosk partial updates. Keep the last two words as context.
                        val partialObject = JSONObject(
                            currentRecognizer.partialResult ?: "{}"
                        )
                        val partialWords = partialObject.optString("partial")
                            .lowercase()
                            .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
                            .trim()
                            .split(Regex("\\s+"))
                            .filter { it.isNotBlank() }

                        var stableCount = 0
                        while (
                            stableCount < previousPartialWords.size &&
                            stableCount < partialWords.size &&
                            previousPartialWords[stableCount] == partialWords[stableCount]
                        ) {
                            stableCount++
                        }

                        // Start dubbing after a shorter stable prefix instead of waiting
                        // for a long sentence. One trailing word is retained as context.
                        val safeEnd = stableCount
                        val availableStableWords = safeEnd - committedWords.size
                        if (availableStableWords >= 2) {
                            val chunkSize = minOf(availableStableWords, 6)
                            val chunk = partialWords
                                .drop(committedWords.size)
                                .take(chunkSize)
                                .joinToString(" ")

                            committedWords = partialWords
                                .take(committedWords.size + chunkSize)

                            if (chunk.isNotBlank()) {
                                Log.d(TAG, "Accepted stable live speech: $chunk")
                                translateAndSpeak(chunk)
                            }
                        }

                        previousPartialWords = partialWords
                        continue
                    }

                    val resultObject = JSONObject(
                        currentRecognizer.result ?: "{}"
                    )
                    val recognizedText = resultObject
                        .optString("text")
                        .trim()

                    val allWords = recognizedText
                        .lowercase()
                        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
                        .trim()
                        .split(Regex("\\s+"))
                        .filter { it.isNotBlank() }

                    // Final Vosk text flushes only the words not already sent
                    // from stable partial results.
                    val words = if (committedWords.isNotEmpty()) {
                        allWords.drop(minOf(committedWords.size, allWords.size))
                    } else {
                        allWords
                    }
                    committedWords = emptyList()
                    previousPartialWords = emptyList()
                    val finalText = words.joinToString(" ")

                    if (finalText.isBlank()) continue

                    if (words.size !in 2..28) {
                        Log.d(TAG, "Rejected short/long recognition: $finalText")
                        continue
                    }

                    val repeatedTokens = words
                        .groupingBy { it }
                        .eachCount()
                        .count { it.value >= 3 }

                    if (repeatedTokens > 1) {
                        Log.d(TAG, "Rejected repeated-word noise: $finalText")
                        continue
                    }

                    val resultWords = resultObject.optJSONArray("result")
                    var confidenceTotal = 0.0
                    var confidenceCount = 0

                    if (resultWords != null) {
                        for (i in 0 until resultWords.length()) {
                            val item = resultWords.optJSONObject(i) ?: continue
                            if (item.has("conf")) {
                                confidenceTotal += item.optDouble("conf", 0.0)
                                confidenceCount++
                            }
                        }
                    }

                    if (confidenceCount > 0) {
                        val averageConfidence =
                            confidenceTotal / confidenceCount

                        if (averageConfidence < 0.50) {
                            Log.d(
                                TAG,
                                "Rejected low-confidence speech ($averageConfidence): $finalText"
                            )
                            continue
                        }
                    }

                    val now = System.currentTimeMillis()
                    var newWords = words

                    synchronized(duplicateLock) {
                        val previous = lastAcceptedWords

                        if (
                            previous.isNotEmpty() &&
                            now - lastAcceptedTime < 20000L
                        ) {
                            if (
                                words == previous ||
                                (
                                    words.size > previous.size &&
                                    words.take(previous.size) == previous
                                )
                            ) {
                                newWords = emptyList()
                            } else {
                                val maxOverlap =
                                    minOf(previous.size, words.size, 8)
                                var overlap = 0

                                for (size in maxOverlap downTo 2) {
                                    if (
                                        previous.takeLast(size) ==
                                        words.take(size)
                                    ) {
                                        overlap = size
                                        break
                                    }
                                }

                                if (overlap > 0) {
                                    newWords = words.drop(overlap)
                                }
                            }
                        }

                        if (newWords.size >= 2) {
                            lastAcceptedWords = newWords
                            lastAcceptedTime = now
                        }
                    }

                    if (newWords.size >= 2) {
                        val speechToTranslate =
                            if (newWords.size == words.size) {
                                finalText
                            } else {
                                newWords.joinToString(" ")
                            }

                        Log.d(TAG, "Accepted final speech: $speechToTranslate")
                        translateAndSpeak(speechToTranslate)
                    } else {
                        Log.d(TAG, "Dropped duplicate/overlap: $finalText")
                    }

                } catch (e: Exception) {
                    if (capturing) {
                        Log.e(TAG, "Speech recognition error", e)
                    }
                }
            }
        }.apply {
            name = "RoyalKingAudioCapture"
            start()
        }
    }


    /**
     * Estimate dominant voiced pitch from captured source audio.
     * This is a conservative heuristic, not reliable biological gender detection.
     */
    private fun updateSpeakerPitch(samples: ShortArray, count: Int) {
        val size = minOf(count, 1024)
        if (size < 512) return
        val start = count - size
        var mean = 0.0
        for (i in 0 until size) mean += samples[start + i].toDouble()
        mean /= size
        var energy = 0.0
        for (i in 0 until size) {
            val value = samples[start + i].toDouble() - mean
            energy += value * value
        }
        val rms = sqrt(energy / size)
        if (rms < 180.0) {
            synchronized(pitchLock) {
                consecutiveQuietFrames++
                if (consecutiveQuietFrames >= 6) recentPitchHz.clear()
            }
            return
        }
        synchronized(pitchLock) { consecutiveQuietFrames = 0 }

        val minLag = 46
        val maxLag = 213
        var bestLag = 0
        var bestCorrelation = 0.0
        for (lag in minLag..maxLag) {
            var cross = 0.0
            var leftEnergy = 0.0
            var rightEnergy = 0.0
            val limit = size - lag
            for (i in 0 until limit) {
                val left = samples[start + i].toDouble() - mean
                val right = samples[start + i + lag].toDouble() - mean
                cross += left * right
                leftEnergy += left * left
                rightEnergy += right * right
            }
            val denominator = sqrt(leftEnergy * rightEnergy)
            val correlation = if (denominator > 0.0) cross / denominator else 0.0
            if (correlation > bestCorrelation) {
                bestCorrelation = correlation
                bestLag = lag
            }
        }
        if (bestLag == 0 || bestCorrelation < 0.58) return

        val pitchHz = 16000f / bestLag
        synchronized(pitchLock) {
            recentPitchHz.add(pitchHz)
            while (recentPitchHz.size > ninePitchWindow) recentPitchHz.removeAt(0)
        }
    }

    private fun detectedTamilVoiceId(): String {
        val medianPitch = synchronized(pitchLock) {
            if (recentPitchHz.size < 3) null
            else recentPitchHz.sorted()[recentPitchHz.size / 2]
        }
        return when {
            medianPitch != null && medianPitch < 165f -> "mithi:ta:satvik"
            medianPitch != null && medianPitch > 185f -> "mithi:ta:charvi"
            else -> {
                val prefs = getSharedPreferences(TamilVoiceStyle.PREFS, MODE_PRIVATE)
                TamilVoiceStyle.selectedVoiceId(tts, prefs)
            }
        }
    }

    // Lightweight expressive delivery based on Tamil dialogue cues.
    // The selected NekoSpeak voice remains unchanged; these are per-utterance prosody hints.
    private fun dialogueProsody(text: String): Pair<Float, Float> {
        val value = text.lowercase()
        val angry = listOf("டேய்", "ஏய்", "போடா", "முட்டாள்", "கொன்ற", "அடி", "சாவ", "அடிச்சு", "வேண்டாம்").any { value.contains(it) } ||
            value.count { it == '!' || it == '！' } >= 2
        val sad = listOf("அழு", "கண்ணீர்", "பிரிவு", "தனிமை", "மன்னிச்சு", "மன்னிக்க", "இழந்த", "வலிக்குது", "வருத்தம்").any { value.contains(it) }
        val excited = listOf("சூப்பர்", "அருமை", "ஜெயிச்ச", "வெற்றி", "வாழ்த்த", "சந்தோஷ", "வாவ்").any { value.contains(it) }
        val question = value.trimEnd().endsWith("?") || value.trimEnd().endsWith("？") ||
            listOf("ஏன்", "எப்படி", "என்ன", "யாரு", "யார்", "எங்கே", "எதுக்கு").any { value.contains(it) }

        return when {
            angry -> 1.04f to 0.94f
            sad -> 0.90f to 0.94f
            excited -> 1.10f to 1.06f
            question -> 1.02f to 1.03f
            else -> 1.0f to 1.0f
        }
    }

    private fun translateAndSpeak(text: String) {
        if (!capturing) return

        val cleanText = text.trim()
        if (cleanText.length < 4) return
        // Lock the source-speaker voice choice to this recognized chunk.
        val chunkVoiceId = detectedTamilVoiceId()

        val requestGeneration = sessionGeneration.get()
        val now = System.currentTimeMillis()
        val normalized = cleanText.lowercase()
            .replace(Regex("[^\\p{L}\\p{N} ]"), "")
            .trim()

        synchronized(duplicateLock) {
            if (normalized == lastSpokenText &&
                now - lastSpokenTime < DUPLICATE_WINDOW_MS
            ) return
            lastSpokenText = normalized
            lastSpokenTime = now
        }

        if (pendingTts.get() >= MAX_PENDING_TTS) return

        if (pendingTranslations.incrementAndGet() > 12) {
            pendingTranslations.decrementAndGet()
            Log.w(TAG, "Live translation queue full; dropping this chunk")
            return
        }

        translationExecutor.execute {
            try {
                if (!capturing || requestGeneration != sessionGeneration.get()) return@execute
                val translated = GeminiTranslator.translate(cleanText, selectedSourceLanguage)
                if (!capturing || requestGeneration != sessionGeneration.get()) return@execute
                if (translated.isBlank() || !ttsReady) return@execute
                if (pendingTts.get() >= MAX_PENDING_TTS) return@execute

                Handler(Looper.getMainLooper()).post {
                    if (!capturing || requestGeneration != sessionGeneration.get()) return@post
                    synchronized(ttsLock) {
                        if (!capturing || requestGeneration != sessionGeneration.get()) return@synchronized
                        Log.d(TAG, "English: $cleanText")
                        Log.d(TAG, "Tamil (Gemini): $translated")
                        if (!requestDubbingAudioFocus()) {
                            Log.w(TAG, "Could not obtain audio focus for Tamil dubbing")
                        }
                        pendingTts.incrementAndGet()
                        val prosody = dialogueProsody(translated)
                        val volumeParams = Bundle().apply {
                            // Keep NekoSpeak at Android's maximum supported TTS gain.
                            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                            // Per-utterance pace and pitch hints add subtle expression where supported by the TTS engine.
                            putString("rate", prosody.first.toString())
                            putString("pitch", prosody.second.toString())
                            putString("com.nekospeak.tts.modelId", "mithi_flash")
                            putString("com.nekospeak.tts.previewVoice", chunkVoiceId)
                        }
                        val result = tts?.speak(
                            translated,
                            TextToSpeech.QUEUE_ADD,
                            volumeParams,
                            "royal-${System.currentTimeMillis()}"
                        )
                        if (result == TextToSpeech.ERROR) {
                            val remaining = pendingTts.updateAndGet { (it - 1).coerceAtLeast(0) }
                            if (remaining == 0) abandonDubbingAudioFocus()
                        }
                    }
                }
            } catch (error: Exception) {
                if (capturing && requestGeneration == sessionGeneration.get()) {
                    Log.e(TAG, "Gemini translation failed", error)
                }
            } finally {
                pendingTranslations.decrementAndGet()
            }
        }
    }

    private fun showFloatingControls() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            !android.provider.Settings.canDrawOverlays(this)
        ) {
            Log.w(TAG, "Overlay permission not granted; floating controls unavailable")
            return
        }

        try {
            windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(18, 12, 18, 12)
                setBackgroundColor(android.graphics.Color.rgb(24, 24, 24))
            }

            val title = TextView(this).apply {
                text = "♛ ROYAL DUB"
                setTextColor(android.graphics.Color.rgb(212, 175, 55))
                textSize = 14f
                setPadding(0, 0, 14, 0)
            }

            val stopButton = Button(this).apply {
                text = "STOP"
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundColor(android.graphics.Color.rgb(150, 30, 30))
                setOnClickListener {
                    stopCapture()
                    stopSelf()
                }
            }

            panel.addView(title, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            panel.addView(stopButton, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = 18
                y = 150
            }

            floatingControls = panel
            windowManager?.addView(panel, params)
        } catch (error: Exception) {
            Log.e(TAG, "Could not show floating controls", error)
            floatingControls = null
        }
    }

    private fun removeFloatingControls() {
        val view = floatingControls ?: return
        try {
            windowManager?.removeView(view)
        } catch (error: Exception) {
            Log.w(TAG, "Floating controls already removed", error)
        } finally {
            floatingControls = null
            windowManager = null
        }
    }

    private fun buildNotification(message: String): Notification {
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("ROYAL KING LIVE DUB")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(message: String) {
        try {
            val manager = getSystemService(
                NotificationManager::class.java
            )

            manager.notify(
                NOTIFICATION_ID,
                buildNotification(message)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Notification update failed", e)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Royal King Live Dub",
                NotificationManager.IMPORTANCE_LOW
            )

            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun requestDubbingAudioFocus(): Boolean {
        val request = audioFocusRequest ?: return false
        return audioManager.requestAudioFocus(request) ==
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonDubbingAudioFocus() {
        audioFocusRequest?.let { request ->
            try {
                audioManager.abandonAudioFocusRequest(request)
            } catch (error: Exception) {
                Log.w(TAG, "Audio focus release failed", error)
            }
        }
    }

    private fun stopCapture() {
        // Invalidate all pending translation results first.
        sessionGeneration.incrementAndGet()

        capturing = false

        // Clear current and queued Tamil speech immediately.
        synchronized(ttsLock) {
            try {
                tts?.stop()
            } catch (e: Exception) {
                Log.e(TAG, "TTS stop failed", e)
            }

            pendingTts.set(0)
            abandonDubbingAudioFocus()
        }

        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }

        val thread = captureThread
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(700)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }

        audioRecord = null
        captureThread = null

        try {
            recognizer?.close()
        } catch (_: Exception) {
        }

        recognizer = null

        try {
            model?.close()
        } catch (_: Exception) {
        }

        model = null
    }

    override fun onDestroy() {
        Log.d(TAG, "Service destroyed")

        removeFloatingControls()

        // This prevents delayed ML Kit callbacks from speaking.
        stopCapture()

        val oldProjection = projection
        projection = null

        try {
            oldProjection?.stop()
        } catch (e: Exception) {
            Log.e(TAG, "Projection stop failed", e)
        }

        translationExecutor.shutdownNow()

        synchronized(ttsLock) {
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (e: Exception) {
                Log.e(TAG, "TTS shutdown failed", e)
            }

            tts = null
            ttsReady = false
            pendingTts.set(0)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }

        super.onDestroy()
    }
}
