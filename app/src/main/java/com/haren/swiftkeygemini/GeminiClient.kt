package com.haren.swiftkeygemini

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object GeminiClient {

    enum class Mode(val instruction: String) {
        FIX("Correggi grammatica, ortografia e punteggiatura mantenendo lingua e tono originali. Restituisci solo il testo corretto."),
        PRO("Riscrivi in modo chiaro, autorevole e professionale mantenendo la lingua originale. Restituisci solo il testo riscritto."),
        BETTER("Migliora fluidità, stile e chiarezza mantenendo significato e lingua originali. Restituisci solo il testo."),
        SHORTER("Accorcia il testo mantenendo i punti essenziali e la lingua originale. Restituisci solo il testo."),
        POLITE("Riscrivi con un tono gentile, cortese e collaborativo nella stessa lingua. Restituisci solo il testo.")
    }

    suspend fun rewrite(
        apiKey: String,
        model: String,
        mode: Mode,
        sourceText: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val url = URL(endpoint)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 30_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            val payload = JSONObject().apply {
                put("system_instruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", mode.instruction)))
                })
                put("contents", JSONArray().put(JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", sourceText)))
                }))
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            conn.disconnect()

            if (code !in 200..299) {
                error("HTTP $code: $body")
            }

            val json = JSONObject(body)
            val candidates = json.optJSONArray("candidates")
            val content = candidates?.optJSONObject(0)?.optJSONObject("content")
            val parts = content?.optJSONArray("parts")
            val text = parts?.optJSONObject(0)?.optString("text")?.trim()

            if (text.isNullOrEmpty()) {
                error("Risposta vuota da Gemini.")
            }
            text
        }
    }
}
