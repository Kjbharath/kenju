package com.example.kenju.util

import com.example.kenju.data.CachedMessage
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Locale

object ChatExportParser {

    private val patternA = Regex("""^\[?(\d{1,2}[/\-.]\d{1,2}[/\-.]\d{2,4}),?\s+(\d{1,2}:\d{2}(?::\d{2})?(?:\s?[A-Za-z]{2})?)\]?\s*-\s*([^:]+):\s*(.*)$""")
    private val patternB = Regex("""^\[(\d{1,2}[/\-.]\d{1,2}[/\-.]\d{2,4}),?\s+(\d{1,2}:\d{2}(?::\d{2})?(?:\s?[A-Za-z]{2})?)\]\s*([^:]+):\s*(.*)$""")

    fun parse(inputStream: InputStream, targetContact: String): List<CachedMessage> {
        val messages = mutableListOf<CachedMessage>()
        val reader = BufferedReader(InputStreamReader(inputStream))
        var currentMessage: CachedMessage? = null

        val dateFormats = listOf(
            SimpleDateFormat("dd/MM/yyyy hh:mm a", Locale.US),
            SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US),
            SimpleDateFormat("MM/dd/yy hh:mm a", Locale.US),
            SimpleDateFormat("MM/dd/yy HH:mm", Locale.US),
            SimpleDateFormat("dd/MM/yyyy, hh:mm a", Locale.US),
            SimpleDateFormat("dd/MM/yyyy, HH:mm", Locale.US),
            SimpleDateFormat("dd/MM/yyyy hh:mm:ss a", Locale.US),
            SimpleDateFormat("dd/MM/yyyy, hh:mm:ss a", Locale.US)
        )

        fun parseTimestamp(dateStr: String, timeStr: String): Long {
            val cleanTime = timeStr.replace(" ", " ").trim()
            val combined = "${dateStr.trim()} $cleanTime"
            for (format in dateFormats) {
                try {
                    val d = format.parse(combined)
                    if (d != null) return d.time
                } catch (_: Exception) {}
            }
            return System.currentTimeMillis()
        }

        reader.forEachLine { line ->
            val cleanLine = line.trim()
            if (cleanLine.isEmpty()) return@forEachLine

            var match = patternB.matchEntire(cleanLine)
            if (match == null) {
                match = patternA.matchEntire(cleanLine)
            }

            if (match != null) {
                currentMessage?.let { messages.add(it) }

                val dateStr = match.groupValues[1]
                val timeStr = match.groupValues[2]
                val senderRaw = match.groupValues[3].trim()
                val text = match.groupValues[4]

                val timestamp = parseTimestamp(dateStr, timeStr)
                val sender = if (senderRaw.equals(targetContact, ignoreCase = true)) {
                    targetContact
                } else {
                    "Me"
                }

                currentMessage = CachedMessage(
                    contactName = targetContact,
                    sender = sender,
                    messageText = text,
                    timestamp = timestamp
                )
            } else {
                currentMessage?.let {
                    currentMessage = it.copy(messageText = it.messageText + "\n" + cleanLine)
                }
            }
        }

        currentMessage?.let { messages.add(it) }
        return messages
    }
}
