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
        FIX("Correggi solo grammatica, ortografia e punteggiatura nella stessa lingua. Restituisci solo il testo corretto, senza spiegazioni né virgolette."),
        PRO("Riscrivi il testo in modo chiaro, formale e professionale nella stessa lingua. Restituisci solo il testo riscritto, senza spiegazioni."),
        BETTER("Riscrivi il testo rendendolo più naturale, scorrevole, chiaro ed efficace, evitando ripetizioni e frasi goffe, nella stessa lingua. Non limitarti a copiare l'originale: miglioralo davvero mantenendo il senso. Restituisci solo il testo riscritto."),
        SHORTER("Rendi il testo più breve e diretto mantenendo i concetti chiave e la stessa lingua. Restituisci solo il testo riscritto."),
        POLITE("Riscrivi con tono gentile, educato e collaborativo nella stessa lingua. Restituisci solo il testo riscritto."),
        SUMMARY("Riassumi il testo in modo essenziale e leggibile nella stessa lingua. Restituisci solo il riassunto."),
        EXPAND("Espandi il testo aggiungendo dettagli utili e contesto coerente nella stessa lingua. Restituisci solo il testo."),
        BULLETS("Converti il testo in un elenco puntato sintetico e chiaro nella stessa lingua. Restituisci solo l'elenco."),
        TRANSLATE_EN("Traduci il testo in inglese naturale e idiomatico. Restituisci solo la traduzione."),
        TRANSLATE_IT("Traduci il testo in italiano naturale e scorrevole. Restituisci solo la traduzione.")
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
                connectTimeout = 8_000
                readTimeout = 15_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            val payload = JSONObject().apply {
                put("system_instruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", mode.instruction)))
                })
                put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sourceText)))))
                put("generationConfig", JSONObject().apply {
                    put("temperature", if (mode == Mode.FIX) 0.1 else 0.4)
                    put("thinkingConfig", JSONObject().apply {
                        put("thinkingBudget", 0)
                    })
                })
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
