package com.ali.jobtracker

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
}
