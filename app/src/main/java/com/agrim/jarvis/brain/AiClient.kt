package com.agrim.jarvis.brain

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object AiClient {
    fun reply(context: Context, prompt: String): String {
        val prefs = context.getSharedPreferences("jarvis_settings", Context.MODE_PRIVATE)
        val endpoint = prefs.getString("ai_endpoint", "https://openrouter.ai/api/v1")!!.trim().trimEnd('/')
        val model = prefs.getString("ai_model", "openrouter/free")!!.trim().ifBlank { "openrouter/free" }
        val apiKey = SecureStore.get(context, "api_key")
        if (apiKey.isBlank() || model.isBlank()) return "I can handle device commands locally. To enable AI conversations, add an OpenAI-compatible API endpoint, model and API key in Settings."

        val history = ConversationStore.load(context).dropLastWhile { it.role == "user" && it.content == prompt }.takeLast(12)
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content",
            "You are JARVIS, a concise, helpful Android personal assistant. Be clear and practical. " +
            "You cannot claim to have performed phone actions unless the app confirms them. " +
            "For actions requiring Android permissions or user approval, explain the next step."))
        history.forEach { messages.put(JSONObject().put("role", it.role).put("content", it.content)) }
        messages.put(JSONObject().put("role", "user").put("content", prompt))

        var connection: HttpURLConnection? = null
        return try {
            connection = (URL("$endpoint/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("HTTP-Referer", "https://github.com/agrim16/jarvis-android")
                setRequestProperty("X-Title", "JARVIS Android")
            }
            val body = JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("temperature", 0.35)
                .put("max_tokens", 450)
                .put("stream", false)
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream.bufferedReader().use { it.readText() }
            if (code !in 200..299) {
                val detail = JSONObject(response).optJSONObject("error")?.optString("message").orEmpty()
                "AI provider error ($code): ${detail.ifBlank { "Check your endpoint, model and API key." }}"
            } else {
                JSONObject(response).optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content")?.takeIf { it.isNotBlank() }
                    ?: "The AI provider returned an empty response."
            }
        } catch (e: Exception) {
            "I couldn't reach the AI provider: ${e.message ?: "network error"}. Your local commands are still available."
        } finally { connection?.disconnect() }
    }
}
