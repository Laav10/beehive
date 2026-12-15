package dev.beehive

import java.time.LocalDate
import java.time.Month

data class TextSignal(val label: String, val values: List<String>)

/** Small, explainable rules over OCR output. OCR is supplied by ML Kit. */
object TextInsights {
    private data class DateHit(val date: LocalDate, val start: Int)

    private val isoDate = Regex("""\b20\d{2}[-/](?:0?[1-9]|1[0-2])[-/](?:0?[1-9]|[12]\d|3[01])\b""")
    private val dayFirstDate = Regex("""\b(?:0?[1-9]|[12]\d|3[01])[-/](?:0?[1-9]|1[0-2])[-/]20\d{2}\b""")
    private val namedDate = Regex(
        """\b(?:0?[1-9]|[12]\d|3[01])\s+(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s*,?\s*20\d{2}\b""",
        RegexOption.IGNORE_CASE)
    private val months = Month.entries.associateBy { it.name.take(3).lowercase() }
    private val email = Regex("""[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}""", RegexOption.IGNORE_CASE)
    private val money = Regex("""(?:₹|\b(?:INR|Rs\.?|USD|AED)\b|\$)\s*\d[\d,]*(?:\.\d{1,2})?""",
        RegexOption.IGNORE_CASE)
    private val booking = Regex(
        """\b(?:PNR|booking reference|ticket number)\s*[:#-]?\s*([A-Z0-9]{5,12})\b""",
        RegexOption.IGNORE_CASE)
    private val eventWords = listOf("valid until", "expires", "expiry", "event", "departure",
        "travel", "boarding", "check-in", "appointment")

    private fun dates(text: String): List<DateHit> {
        val hits = ArrayList<DateHit>()
        for (match in isoDate.findAll(text)) {
            val parts = match.value.split('-', '/')
            val date = runCatching { LocalDate.of(parts[0].toInt(), parts[1].toInt(), parts[2].toInt()) }
                .getOrNull()
            if (date != null) hits += DateHit(date, match.range.first)
        }
        for (match in dayFirstDate.findAll(text)) {
            val parts = match.value.split('-', '/')
            val date = runCatching { LocalDate.of(parts[2].toInt(), parts[1].toInt(), parts[0].toInt()) }
                .getOrNull()
            if (date != null) hits += DateHit(date, match.range.first)
        }
        for (match in namedDate.findAll(text)) {
            val parts = match.value.replace(',', ' ').split(Regex("\\s+")).filter { it.isNotEmpty() }
            val month = months[parts[1].take(3).lowercase()]
            val date = if (month == null) null else
                runCatching { LocalDate.of(parts[2].toInt(), month, parts[0].toInt()) }.getOrNull()
            if (date != null) hits += DateHit(date, match.range.first)
        }
        return hits.sortedBy { it.start }
    }

    fun pastEventHint(text: String, today: LocalDate = LocalDate.now()): String? {
        for (hit in dates(text)) {
            val context = text.substring(maxOf(0, hit.start - 45), hit.start).lowercase()
            if (hit.date.isBefore(today) && eventWords.any(context::contains))
                return "Past date: ${hit.date}"
        }
        return null
    }

    fun extract(text: String): List<TextSignal> {
        if (text.isBlank()) return emptyList()
        val results = ArrayList<TextSignal>()
        fun add(label: String, values: List<String>) {
            val unique = values.distinct().take(4)
            if (unique.isNotEmpty()) results += TextSignal(label, unique)
        }
        add("Dates", dates(text).map { it.date.toString() })
        add("Amounts", money.findAll(text).map { it.value.trim() }.toList())
        add("Booking references", booking.findAll(text).map { it.groupValues[1] }.toList())
        add("Email addresses", email.findAll(text).map { it.value }.toList())
        return results
    }
}
