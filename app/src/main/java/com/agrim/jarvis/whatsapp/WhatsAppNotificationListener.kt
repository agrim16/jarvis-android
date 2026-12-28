package com.agrim.jarvis.whatsapp

import android.app.Notification
import android.content.Context
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject

/** Stores WhatsApp notification previews only, after the user grants notification access. */
class WhatsAppNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.whatsapp" && sbn.packageName != "com.whatsapp.w4b") return
        val extras = sbn.notification.extras ?: return
        val title = (extras.getCharSequence(Notification.EXTRA_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE))?.toString()?.trim().orEmpty()
        // MessagingStyle notifications carry individual messages; use them when available
        // instead of storing only a generic "new messages" summary.
        val bundledMessages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            ?.mapNotNull { parcel ->
                val message = parcel as? Bundle ?: return@mapNotNull null
                message.getCharSequence("text")?.toString()?.trim()?.takeIf { it.isNotBlank() }
            }?.takeLast(3).orEmpty()
        val body = bundledMessages.joinToString("\\n").ifBlank {
            (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        }
        if (body.isBlank() || body.equals("Checking for new messages", true)) return
        val entry = JSONObject().put("sender", title.ifBlank { "WhatsApp" })
            .put("text", body).put("time", sbn.postTime)
        val prefs = getSharedPreferences("jarvis_whatsapp", Context.MODE_PRIVATE)
        synchronized(LOCK) {
            val old = try { JSONArray(prefs.getString("items", "[]")) } catch (_: Exception) { JSONArray() }
            val next = JSONArray()
            val first = (old.length() - 59).coerceAtLeast(0)
            for (i in first until old.length()) next.put(old.getJSONObject(i))
            next.put(entry)
            prefs.edit().putString("items", next.toString()).apply()
        }
    }

    companion object { private val LOCK = Any() }
}

object WhatsAppInbox {
    fun read(context: Context, senderFilter: String? = null): String {
        val items = try {
            JSONArray(context.getSharedPreferences("jarvis_whatsapp", Context.MODE_PRIVATE).getString("items", "[]"))
        } catch (_: Exception) { JSONArray() }
        if (items.length() == 0) {
            return "I haven't received WhatsApp notification previews yet. Enable JARVIS under Android Settings > Notification access, then wait for a new message."
        }
        val matches = (0 until items.length()).mapNotNull { i ->
            try { items.getJSONObject(i) } catch (_: Exception) { null }
        }.filter { item ->
            senderFilter.isNullOrBlank() ||
                item.optString("sender").contains(senderFilter, ignoreCase = true) ||
                item.optString("text").contains(senderFilter, ignoreCase = true)
        }.takeLast(8)
        if (matches.isEmpty()) return "I couldn't find a recent WhatsApp notification matching $senderFilter."
        return matches.joinToString("\n") { item ->
            val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
                .format(java.util.Date(item.optLong("time")))
            "${item.optString("sender")}: ${item.optString("text")} (${time})"
        }
    }
}
