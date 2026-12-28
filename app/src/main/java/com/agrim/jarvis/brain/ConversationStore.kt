package com.agrim.jarvis.brain

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ChatMessage(val role: String, val content: String, val time: Long = System.currentTimeMillis())

object ConversationStore {
    private const val PREFS = "jarvis_conversations"
    private const val KEY = "messages"

    fun load(context: Context): List<ChatMessage> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val item = array.getJSONObject(i)
                ChatMessage(item.optString("role"), item.optString("content"), item.optLong("time"))
            }
        } catch (_: Exception) { emptyList() }
    }

    fun append(context: Context, message: ChatMessage) {
        val messages = (load(context) + message).takeLast(80)
        val array = JSONArray()
        messages.forEach {
            array.put(JSONObject().put("role", it.role).put("content", it.content).put("time", it.time))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}
