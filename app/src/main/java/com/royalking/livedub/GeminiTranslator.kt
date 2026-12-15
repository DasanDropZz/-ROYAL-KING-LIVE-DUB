package com.royalking.livedub

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object GeminiTranslator {
    private const val WORKER_URL = "https://royal-king-live-dub.kalidasan441.workers.dev/"

    fun translate(text: String, sourceLanguage: String): String {
        val connection = (URL(WORKER_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 25000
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
            val responseStream = if (status in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val responseText = responseStream?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            }.orEmpty()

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
}
