package com.ali.jobmate

import org.json.JSONObject
import java.util.Locale

/**
 * Isolated job-circular classification logic.
 * Kept outside MainActivity so category rules can be changed and tested independently.
 */
internal object JobCircularFilters {
    fun categoryOf(item: JSONObject): String {
        val source = item.optString("source").lowercase(Locale.ROOT)
        val text = (item.optString("title") + " " + item.optString("details") + " " + source)
            .lowercase(Locale.ROOT)
        return when {
            Regex("bank|ব্যাংক").containsMatchIn(text) -> "ব্যাংক"
            Regex("private|বেসরকারি|limited|ltd\\.?|company|কোম্পানি").containsMatchIn(text) -> "বেসরকারি"
            Regex("autonomous|স্বায়ত্তশাসিত|স্বায়ত্তশাসিত|বিশ্ববিদ্যালয়|বিশ্ববিদ্যালয়|বোর্ড|কর্তৃপক্ষ").containsMatchIn(text) -> "স্বায়ত্তশাসিত"
            Regex("semi.?government|আধা সরকারি|আধাসরকারি").containsMatchIn(text) -> "আধা সরকারি"
            else -> "সরকারি"
        }
    }

    fun normalizeCircularDate(rawDate: String): String {
        val banglaDigits = "০১২৩৪৫৬৭৮৯"
        val englishDigits = "0123456789"
        return buildString {
            rawDate.forEach { ch ->
                val index = banglaDigits.indexOf(ch)
                append(if (index >= 0) englishDigits[index] else ch)
            }
        }.trim()
    }

    fun parseCircularDate(rawDate: String): java.util.Date? {
        if (rawDate.isBlank()) return null
        var normalized = normalizeCircularDate(rawDate)
        val banglaMonths = linkedMapOf(
            "জানুয়ারি" to "January", "জানুয়ারি" to "January",
            "ফেব্রুয়ারি" to "February", "ফেব্রুয়ারি" to "February",
            "মার্চ" to "March", "এপ্রিল" to "April", "মে" to "May",
            "জুন" to "June", "জুলাই" to "July", "আগস্ট" to "August",
            "সেপ্টেম্বর" to "September", "অক্টোবর" to "October",
            "নভেম্বর" to "November", "ডিসেম্বর" to "December"
        )
        banglaMonths.forEach { (bn, en) -> normalized = normalized.replace(bn, en, ignoreCase = true) }
        val datePart = Regex("""(?i)(\d{1,4}[-/. ]\d{1,2}[-/. ]\d{2,4}|\d{1,2}[- ]+[A-Za-z]+[- ]+\d{4}|\d{1,2}\s+[A-Za-z]+\s+\d{4}|[A-Za-z]+\s+\d{1,2},?\s+\d{4})""")
            .find(normalized)?.value ?: return null
        val patterns = listOf(
            "dd-MM-yyyy", "d-M-yyyy", "dd/MM/yyyy", "d/M/yyyy",
            "yyyy-MM-dd", "yyyy/MM/dd", "dd.MM.yyyy", "d.M.yyyy",
            "d MMM yyyy", "dd MMM yyyy", "d-MMM-yyyy", "dd-MMM-yyyy", "d-MMMM-yyyy", "dd-MMMM-yyyy", "MMM d, yyyy", "MMMM d, yyyy",
            "d MMMM yyyy", "dd MMMM yyyy"
        )
        return patterns.firstNotNullOfOrNull { pattern ->
            try {
                java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply { isLenient = false }.parse(datePart)
            } catch (_: Exception) { null }
        }
    }

    fun isCircularVisible(item: JSONObject): Boolean {
        val deadline = item.optString("applyDeadline")
        if (!isApplicationDeadlineActive(deadline)) return false
        val start = parseCircularDate(item.optString("applyStartDate")) ?: return true
        val todayStart = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.time
        return !start.after(todayStart)
    }

    fun isApplicationDeadlineActive(rawDate: String): Boolean {
        val deadline = parseCircularDate(rawDate) ?: return false
        val todayStart = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.time
        return !deadline.before(todayStart)
    }

    fun isCircularRecent(rawDate: String): Boolean {
        val published = parseCircularDate(rawDate) ?: return false
        val today = java.util.Calendar.getInstance()
        val earliest = (today.clone() as java.util.Calendar).apply {
            add(java.util.Calendar.DAY_OF_YEAR, -30)
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.time
        return !published.before(earliest) && !published.after(today.time)
    }

}
