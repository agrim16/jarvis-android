package com.agrim.jarvis.brain

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.text.DecimalFormat
import com.agrim.jarvis.whatsapp.WhatsAppInbox

data class CommandResult(val title: String, val detail: String, val success: Boolean = true)

object CommandEngine {
    fun execute(context: Context, raw: String): CommandResult {
        val text = raw.trim()
        if (text.isEmpty()) return CommandResult("I’m listening", "Say a command after the wake phrase.")

        val lowerText = text.lowercase()
        val asksWhatsApp = lowerText.contains("whatsapp") &&
            (lowerText.startsWith("read ") || lowerText.startsWith("show ") ||
             lowerText.startsWith("check ") || lowerText.startsWith("what did ") ||
             lowerText.startsWith("what has ") || lowerText.startsWith("any new "))
        if (asksWhatsApp) {
            val sender = Regex("(?i)^what\\s+(?:did|has)\\s+(.+?)\\s+(?:message|text)\\s+me\\s+on\\s+whatsapp\\??$")
                .find(text)?.groupValues?.get(1)?.trim()
            return CommandResult("WhatsApp inbox", WhatsAppInbox.read(context, sender))
        }

        // WhatsApp compose commands must be parsed before the generic app-launch matcher.
        // The selected contact is opened in WhatsApp with a prefilled draft; the user sends it.
        val whatsappMessage = Regex(
            "(?i)^(?:please\\s+)?(?:open\\s+)?whatsapp(?:\\s+and)?\\s+(?:message|text|send)(?:\\s+to)?\\s+(.+?)\\s+(?:saying|that\\s+says|with\\s+message)\\s+(.+)$"
        ).find(text) ?: Regex(
            "(?i)^(?:please\\s+)?(?:open\\s+)?whatsapp(?:\\s+and)?\\s+(?:message|text|send)(?:\\s+to)?\\s+(\\S+)\\s+(.+)$"
        ).find(text) ?: Regex(
            "(?i)^(?:message|text|send)\\s+(.+?)\\s+on\\s+whatsapp(?:\\s+saying)?\\s+(.+)$"
        ).find(text)
        if (whatsappMessage != null) {
            val person = whatsappMessage.groupValues[1].trim()
            val body = whatsappMessage.groupValues[2].trim()
            context.getSharedPreferences("jarvis_pending", Context.MODE_PRIVATE).edit()
                .putString("recipient", person).putString("body", body).putString("action", "whatsapp").apply()
            return CommandResult(
                "Choose WhatsApp contact",
                "Select $person. WhatsApp will open with your message ready for you to review and send."
            )
        }

        val chainSeparator = Regex("(?i),?\\s+(?:and then|then|after that)\\s+|,\\s*(?=(?:do|calculate|compute|what is|open|launch|start|set|create|take a note|search|google|navigate)\\b)|\\s+and\\s+(?=(?:do|calculate|compute|what is|open|launch|start|set|create|take a note|search|google|navigate)\\b)")
        val actions = text.split(chainSeparator).map { it.trim() }.filter { it.isNotBlank() }
        if (actions.size > 1) {
            val results = actions.map { execute(context, it) }
            return CommandResult(
                "Completed ${results.size} actions",
                results.joinToString("\n") { "${it.title}: ${it.detail}" },
                results.all { it.success }
            )
        }

        var mathText = text.lowercase()
            .replace(Regex("^(what is|calculate|solve|do)\\s+"), "")
            .replace("×", "*").replace("÷", "/")
        val spokenNumbers = mapOf(
            "zero" to "0", "one" to "1", "two" to "2", "three" to "3", "four" to "4",
            "five" to "5", "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9",
            "ten" to "10", "eleven" to "11", "twelve" to "12", "thirteen" to "13",
            "fourteen" to "14", "fifteen" to "15", "sixteen" to "16", "seventeen" to "17",
            "eighteen" to "18", "nineteen" to "19", "twenty" to "20"
        )
        spokenNumbers.forEach { (word, digit) ->
            mathText = mathText.replace(Regex("\\b$word\\b"), digit)
        }
        evaluate(mathText)?.let { value ->
            return CommandResult("Calculation complete", "$text = ${DecimalFormat("0.########").format(value)}")
        }

        val appName = Regex("(?i)^(?:please\\s+)?(?:open|launch|start|bring up|pull up|show me)\\s+(.+)$").find(text)?.groupValues?.get(1)?.replace(Regex("(?i)^my\\s+"), "")
        if (appName != null) {
            val pm = context.packageManager
            val target = pm.getInstalledApplications(0).firstOrNull {
                pm.getApplicationLabel(it).toString().equals(appName, true) ||
                    pm.getApplicationLabel(it).toString().contains(appName, true)
            }
            if (target != null) {
                val launch = pm.getLaunchIntentForPackage(target.packageName)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                    return CommandResult("Opening ${pm.getApplicationLabel(target)}", "App launch requested.")
                }
            }
            return CommandResult("App not found", "I couldn’t find an installed app matching “$appName”.", false)
        }

        val message = Regex("(?i)^(?:message|text|sms)\\s+(?:my\\s+)?(.+?)[,:]\\s*(.+)$").find(text)
        if (message != null) {
            val person = message.groupValues[1].trim()
            val body = message.groupValues[2].trim()
            context.getSharedPreferences("jarvis_pending", Context.MODE_PRIVATE).edit()
                .putString("recipient", person).putString("body", body).putString("action", "message").apply()
            return CommandResult("Choose contact", "Select $person. JARVIS will prepare the message for you to review before sending.")
        }
        val note = Regex("(?i)^(?:take a note|note|remember this)\\s*[:,-]?\\s*(.+)$").find(text)
        if (note != null) {
            val value = note.groupValues[1].trim()
            val prefs = context.getSharedPreferences("jarvis_notes", Context.MODE_PRIVATE)
            val old = prefs.getString("items", "").orEmpty()
            val updated = (old.lines().filter { it.isNotBlank() } + value).takeLast(100).joinToString("\n")
            prefs.edit().putString("items", updated).apply()
            return CommandResult("Note saved", value)
        }

        val alarm = Regex("(?i)^(?:set|create)\\s+(?:an?\\s+)?alarm(?:\\s+for)?\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?$").find(text)
        if (alarm != null) {
            var hour = alarm.groupValues[1].toInt()
            val minute = alarm.groupValues[2].ifBlank { "0" }.toInt()
            when (alarm.groupValues[3].lowercase()) { "pm" -> if (hour < 12) hour += 12; "am" -> if (hour == 12) hour = 0 }
            if (hour !in 0..23 || minute !in 0..59) return CommandResult("Invalid alarm time", "Please say a valid time.", false)
            val intent = Intent(android.provider.AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(android.provider.AlarmClock.EXTRA_HOUR, hour)
                putExtra(android.provider.AlarmClock.EXTRA_MINUTES, minute)
                putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return launchIntent(context, intent, "Alarm ready", "Review and save the alarm in your Clock app.")
        }

        if (text.equals("show notes", true) || text.equals("read my notes", true)) {
            val notes = context.getSharedPreferences("jarvis_notes", Context.MODE_PRIVATE).getString("items", "").orEmpty()
            return CommandResult("Your notes", notes.ifBlank { "You haven't saved any notes yet." })
        }
        if (text.equals("clear notes", true) || text.equals("delete all notes", true)) {
            context.getSharedPreferences("jarvis_notes", Context.MODE_PRIVATE).edit().remove("items").apply()
            return CommandResult("Notes cleared", "Your locally saved notes have been cleared.")
        }

        val timer = Regex("(?i)^(?:set )?timer(?: for)? (\\d+)\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)$").find(text)
        if (timer != null) {
            val amount = timer.groupValues[1].toIntOrNull() ?: 0
            val unit = timer.groupValues[2].lowercase()
            val seconds = when {
                unit.startsWith("hour") || unit.startsWith("hr") -> amount * 3600
                unit.startsWith("min") -> amount * 60
                else -> amount
            }
            if (seconds <= 0 || seconds > 86400) return CommandResult("Invalid timer", "Choose a duration between 1 second and 24 hours.", false)
            val intent = Intent(android.provider.AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(android.provider.AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return launchIntent(context, intent, "Timer ready", "Review and start the $amount ${timer.groupValues[2]} timer in Clock.")
        }

        val navigation = Regex("(?i)^(?:navigate to|directions to|map)\\s+(.+)$").find(text)
        if (navigation != null) {
            val destination = navigation.groupValues[1].trim()
            val uri = Uri.parse("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(destination))
            return launchIntent(context, Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Opening directions", destination)
        }

        if (text.equals("what time is it", true) || text.equals("tell me the time", true)) {
            val now = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date())
            return CommandResult("Current time", now)
        }
        if (text.equals("what is the date", true) || text.equals("what's the date", true) || text.equals("tell me the date", true)) {
            val today = java.text.SimpleDateFormat("EEEE, d MMMM yyyy", java.util.Locale.getDefault()).format(java.util.Date())
            return CommandResult("Today's date", today)
        }

        val search = Regex("(?i)^(?:search(?: the web)? for|google)\\s+(.+)$").find(text)
        if (search != null) {
            val uri = Uri.parse("https://www.google.com/search?q=" + Uri.encode(search.groupValues[1]))
            return launchIntent(context, Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Searching the web", search.groupValues[1])
        }

        val website = Regex("(?i)^(?:go to|open website)\\s+([a-z0-9.-]+\\.[a-z]{2,})(?:/.*)?$").find(text)
        if (website != null) {
            val address = "https://" + website.groupValues[1]
            return launchIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse(address)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Opening website", address)
        }

        val dial = Regex("(?i)^(?:call|dial)\\s+(?:my\\s+)?(.+)$").find(text)
        if (dial != null) {
            val person = dial.groupValues[1].trim()
            context.getSharedPreferences("jarvis_pending", Context.MODE_PRIVATE).edit()
                .putString("recipient", person).putString("action", "call").apply()
            return CommandResult("Choose contact", "Select $person. JARVIS will open the dialler with the number ready; you decide whether to call.")
        }

        if (text.equals("open camera", true) || text.equals("launch camera", true)) {
            val intent = Intent("android.media.action.IMAGE_CAPTURE").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return launchIntent(context, intent, "Opening camera", "Camera launch requested.")
        }

        if (text.equals("open settings", true) || text.equals("phone settings", true)) {
            val intent = Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return launchIntent(context, intent, "Opening Settings", "Android Settings opened.")
        }

        val settingsIntent = when {
            text.contains("wifi") || text.contains("wi-fi") -> android.provider.Settings.ACTION_WIFI_SETTINGS
            text.contains("bluetooth") -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
            text.contains("display") -> android.provider.Settings.ACTION_DISPLAY_SETTINGS
            text.contains("sound") || text.contains("volume") -> android.provider.Settings.ACTION_SOUND_SETTINGS
            text.contains("battery") -> android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS
            else -> null
        }
        if (settingsIntent != null && (text.startsWith("open ") || text.startsWith("show "))) {
            val intent = Intent(settingsIntent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return launchIntent(context, intent, "Opening Android settings", "Opened the relevant system settings page.")
        }
        if (text.equals("open jarvis settings", true) || text.equals("open app settings", true)) {
            val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return launchIntent(context, intent, "Opening JARVIS app settings", "Android app settings opened.")
        }

        return CommandResult("I heard you", "“$text” — this command is not supported yet. Try “open calculator” or “what is 5 plus 5”.", false)
    }

    private fun launchIntent(context: Context, intent: Intent, title: String, detail: String): CommandResult =
        try {
            context.startActivity(intent)
            CommandResult(title, detail)
        } catch (_: Exception) {
            CommandResult("Couldn't perform that action", "No compatible Android app or activity was found.", false)
        }

    private fun evaluate(source: String): Double? {
        val normalized = source.lowercase()
            .replace(" plus ", "+").replace(" minus ", "-")
            .replace(" times ", "*").replace(" multiplied by ", "*")
            .replace(" divided by ", "/").replace(" over ", "/")
            .replace(" ", "")
        if (!normalized.matches(Regex("[0-9.+*/()%-]+"))) return null
        return try { ExpressionParser(normalized).parse().takeIf { it.isFinite() } } catch (_: Exception) { null }
    }
}

private class ExpressionParser(private val input: String) {
    private var pos = 0
    fun parse(): Double { val value = expression(); require(pos == input.length); return value }
    private fun expression(): Double {
        var value = term()
        while (pos < input.length && (input[pos] == '+' || input[pos] == '-')) {
            val op = input[pos++]; val rhs = term(); value = if (op == '+') value + rhs else value - rhs
        }
        return value
    }
    private fun term(): Double {
        var value = factor()
        while (pos < input.length && input[pos] in "*/%") {
            val op = input[pos++]; val rhs = factor()
            value = when (op) { '*' -> value * rhs; '/' -> value / rhs; else -> value % rhs }
        }
        return value
    }
    private fun factor(): Double {
        if (pos < input.length && input[pos] in "+-") {
            val sign = if (input[pos++] == '-') -1.0 else 1.0
            return sign * factor()
        }
        if (pos < input.length && input[pos] == '(') {
            pos++; val value = expression(); require(input.getOrNull(pos++) == ')'); return value
        }
        val start = pos
        while (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) pos++
        require(start < pos)
        return input.substring(start, pos).toDouble()
    }
}
