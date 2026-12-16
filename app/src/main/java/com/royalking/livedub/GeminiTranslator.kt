package com.royalking.livedub

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object GeminiTranslator {
    private const val WORKER_URL = "https://royal-king-live-dub.kalidasan441.workers.dev/"
    private const val MAX_ATTEMPTS = 3

    fun translate(text: String, sourceLanguage: String): String {
        var lastError: Exception? = null
        for (attempt in 1..MAX_ATTEMPTS) {
            try {
                return translateOnce(text, sourceLanguage, 15000, 25000)
            } catch (error: Exception) {
                lastError = error
                if (attempt == MAX_ATTEMPTS || !isTemporaryCapacityError(error)) throw error
                Thread.sleep(1000L * attempt)
            }
        }
        throw lastError ?: IllegalStateException("Translation failed")
    }

    /** Low-wait request path for live audio. Do not let retries build a long dubbing backlog. */
    fun translateLive(text: String, sourceLanguage: String): String =
        translateOnce(text, sourceLanguage, 5000, 9000)

    private fun translateOnce(
        text: String,
        sourceLanguage: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): String {
        val connection = (URL(WORKER_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            val payload = JSONObject()
                .put("text", text)
                .put("sourceLanguage", sourceLanguage)
                .toString()
            connection.outputStream.use { output ->
                output.write(payload.toByteArray(Charsets.UTF_8))
            }
            val status = connection.responseCode
            val responseStream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = responseStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = JSONObject(responseText.ifBlank { "{}" })
            if (status !in 200..299) {
                throw IllegalStateException(json.optString("error", "Translation request failed (HTTP $status)"))
            }
            return json.optString("translation").trim().also {
                if (it.isBlank()) throw IllegalStateException("Gemini returned an empty translation")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun isTemporaryCapacityError(error: Exception): Boolean {
        val message = error.message.orEmpty().lowercase()
        return message.contains("high demand") ||
            message.contains("currently experiencing") ||
            message.contains("resource_exhausted") ||
            message.contains("too many requests") ||
            message.contains("rate limit") ||
            message.contains("http 429") ||
            message.contains("http 503") ||
            message.contains("service unavailable")
    }
}
