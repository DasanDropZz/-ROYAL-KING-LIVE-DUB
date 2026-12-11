
package com.royalking.livedub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.util.Log
import android.speech.tts.TextToSpeech
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.zip.ZipInputStream

class LiveDubService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val CHANNEL_ID = "royal_live_dub"
        private const val NOTIFICATION_ID = 101
        private const val TAG = "RoyalLiveDub"

        private const val MODEL_URL =
            "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
    }

    private var projection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null

    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var translator: Translator? = null
    private var tts: TextToSpeech? = null

    @Volatile
    private var capturing = false

    @Volatile
    private var ttsReady = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tts = TextToSpeech(this, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale("ta", "IN"))
            ttsReady = result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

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

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0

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

            projection = manager.getMediaProjection(resultCode, resultData)

            projection?.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        stopCapture()
                        stopSelf()
                    }
                },
                null
            )

            Thread {
                try {
                    updateNotification("Loading English speech model...")
                    prepareModel()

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

    private fun prepareModel() {
        val modelDirectory = File(filesDir, "vosk-model-en-us")

        val acousticModel = File(modelDirectory, "am")
        val graphDirectory = File(modelDirectory, "graph")

        if (!acousticModel.exists() || !graphDirectory.exists()) {
            downloadAndExtractModel(modelDirectory)
        }

        model = Model(modelDirectory.absolutePath)
        recognizer = Recognizer(model, 16000.0f)

        translator = Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage("en")
                .setTargetLanguage("ta")
                .build()
        )

        translator?.downloadModelIfNeeded()
            ?.addOnFailureListener {
                Log.e(TAG, "Tamil translation model download failed", it)
            }

        updateNotification("English speech model ready")
    }

    private fun downloadAndExtractModel(destination: File) {
        val zipFile = File(filesDir, "vosk-en-model.zip")
        val connection = URL(MODEL_URL).openConnection()
                as HttpURLConnection

        connection.connectTimeout = 30000
        connection.readTimeout = 60000
        connection.connect()

        try {
            connection.inputStream.use { input ->
                FileOutputStream(zipFile).use { output ->
                    input.copyTo(output)
                }
            }
        } finally {
            connection.disconnect()
        }

        if (zipFile.length() < 1000000L) {
            throw IllegalStateException("Model download incomplete")
        }

        if (destination.exists()) {
            destination.deleteRecursively()
        }
        destination.mkdirs()

        ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry

            while (entry != null) {
                val prefix = "vosk-model-small-en-us-0.15/"
                val relativeName = entry.name.removePrefix(prefix)

                if (relativeName.isNotEmpty()) {
                    val outputFile = File(destination, relativeName)

                    if (!outputFile.canonicalPath.startsWith(
                            destination.canonicalPath + File.separator
                        )
                    ) {
                        throw SecurityException("Invalid model archive path")
                    }

                    if (entry.isDirectory) {
                        outputFile.mkdirs()
                    } else {
                        outputFile.parentFile?.mkdirs()
                        FileOutputStream(outputFile).use { output ->
                            zip.copyTo(output)
                        }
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

        capturing = true
        audioRecord?.startRecording()

        updateNotification("Listening to supported screen audio")

        captureThread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)

            val buffer = ShortArray(bufferSize)

            while (capturing) {
                val count = audioRecord?.read(
                    buffer,
                    0,
                    buffer.size
                ) ?: 0

                if (count > 0) {
                    try {
                        val completed = recognizer?.acceptWaveForm(
                            buffer,
                            count
                        ) ?: false

                        if (completed) {
                            val result = recognizer?.result
                            val spokenText = JSONObject(result ?: "{}")
                                .optString("text")

                            if (spokenText.isNotBlank()) {
                                translateAndSpeak(spokenText)
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Speech recognition error", e)
                    }
                }
            }
        }.apply {
            start()
        }
    }

    private fun translateAndSpeak(text: String) {
        translator?.translate(text)
            ?.addOnSuccessListener { translated ->
                if (translated.isNotBlank()) {
                    Log.d(TAG, "English: $text")
                    Log.d(TAG, "Tamil: $translated")

                    if (ttsReady) {
                        tts?.speak(
                            translated,
                            TextToSpeech.QUEUE_ADD,
                            null,
                            "royal-${System.currentTimeMillis()}"
                        )
                    }
                }
            }
            ?.addOnFailureListener {
                Log.e(TAG, "Tamil translation failed", it)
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

    private fun stopCapture() {
        capturing = false

        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }

        try {
            captureThread?.join(500)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }

        audioRecord?.release()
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
        stopCapture()

        try {
            projection?.stop()
        } catch (_: Exception) {
        }
        projection = null

        translator?.close()
        translator = null

        tts?.stop()
        tts?.shutdown()
        tts = null

        super.onDestroy()
    }
}
