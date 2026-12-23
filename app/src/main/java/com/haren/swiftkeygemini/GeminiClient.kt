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
import java.net.URLEncoder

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
            val cleanKey = apiKey.trim()
            val cleanModel = model.trim().lowercase().removePrefix("models/").ifBlank { "gemini-3.1-flash-lite" }
            val encodedKey = URLEncoder.encode(cleanKey, "UTF-8")
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent?key=$encodedKey"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 20_000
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
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() } }.orEmpty()
            conn.disconnect()

            if (code !in 200..299) {
                error("HTTP $code: $body")
            }

            val json = JSONObject(body)
            val first = json.optJSONArray("candidates")?.optJSONObject(0)
            val finishReason = first?.optString("finishReason").orEmpty()
            val parts = first?.optJSONObject("content")?.optJSONArray("parts")

            val sb = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val t = part.optString("text", "")
                    if (t.isNotBlank()) {
                        if (sb.isNotEmpty()) sb.append("\n")
                        sb.append(t.trim())
                    }
                }
            }

            val text = sb.toString().trim()
            if (text.isEmpty()) {
                val blockReason = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                error("Risposta vuota (finishReason=${finishReason.ifBlank { "n/a" }}, blockReason=${blockReason.ifBlank { "n/a" }})")
            }
            text
        }
    }
}
