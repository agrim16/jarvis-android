package com.agrim.jarvis.brain

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.text.DecimalFormat

data class CommandResult(val title: String, val detail: String, val success: Boolean = true)

object CommandEngine {
    fun execute(context: Context, raw: String): CommandResult {
        val text = raw.trim()
        if (text.isEmpty()) return CommandResult("I’m listening", "Say a command after the wake phrase.")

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

        val appName = Regex("(?i)^(?:please\\s+)?(?:open|launch|start)\\s+(.+)$").find(text)?.groupValues?.get(1)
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
            val send = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("sms_body", body)
            }
            return try {
                context.startActivity(send)
                CommandResult("Message draft ready", "Messaging opened. Choose $person, review the message, then send it.")
            } catch (_: Exception) {
                CommandResult("Couldn’t open messages", "No compatible messaging app was found.", false)
            }
        }
        return CommandResult("I heard you", "“$text” — this command is not supported yet. Try “open calculator” or “what is 5 plus 5”.", false)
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
