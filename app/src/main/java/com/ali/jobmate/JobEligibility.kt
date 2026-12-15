package com.ali.jobmate

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

// Conservative circular parsing: uncertain source data remains UNKNOWN.
internal object JobEligibility {
    enum class Result { ELIGIBLE, INELIGIBLE, UNKNOWN }

    fun check(item: JSONObject, profile: JSONObject, generalLimit: Int = 30, quotaLimit: Int = 32, hasQuota: Boolean = false): Result {
        val dob = JobCircularFilters.parseCircularDate(profile.optString("dob")) ?: return Result.UNKNOWN
        val body = (item.optString("title") + " " + item.optString("details")).lowercase(Locale.ROOT)
        val ageLimit = extractMaximumAge(body)
            ?: generalLimit.takeIf { JobCircularFilters.categoryOf(item) == "সরকারি" }
            ?: return Result.UNKNOWN
        val cutoff = JobCircularFilters.parseCircularDate(item.optString("ageCalculationDate"))
            ?: JobCircularFilters.parseCircularDate(item.optString("applyDeadline"))
            ?: return Result.UNKNOWN
        val age = AgeCalculator.calculate(dob, cutoff) ?: return Result.UNKNOWN
        val applicableLimit = if (hasQuota) maxOf(ageLimit, quotaLimit) else ageLimit
        if (AgeCalculator.isWithinAgeLimit(age, null, applicableLimit) == false) return Result.INELIGIBLE
        val education = extractEducation(body) ?: return Result.UNKNOWN
        val records = profile.optJSONArray("education") ?: JSONArray()
        return when (AgeCalculator.meetsMinimumEducation(records, education.first, education.second)) {
            true -> Result.ELIGIBLE
            false -> Result.INELIGIBLE
            null -> Result.UNKNOWN
        }
    }

    fun extractMaximumAge(text: String): Int? {
        val normalized = JobCircularFilters.normalizeCircularDate(text)
        val patterns = listOf(
            Regex("""(?:maximum age|age limit|not exceed|up to|under|অনূর্ধ্ব|বয়সসীমা|বয়সসীমা|সর্বোচ্চ বয়স|সর্বোচ্চ বয়স)[^0-9০-৯]{0,24}([0-9০-৯]{1,2})""", RegexOption.IGNORE_CASE),
            Regex("""([0-9০-৯]{1,2})\s*(?:years? old|বছর বয়স|বছর বয়স)""", RegexOption.IGNORE_CASE)
        )
        return patterns.firstNotNullOfOrNull { it.find(normalized)?.groupValues?.get(1)?.let { v -> JobCircularFilters.normalizeCircularDate(v).toIntOrNull() } }
    }

    fun extractEducation(text: String): Pair<String, String>? = when {
        Regex("""\b(master'?s?|স্নাতকোত্তর)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Masters" to ""
        Regex("""\b(honou?rs?|bachelor|graduate|স্নাতক)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Honours" to ""
        Regex("""\b(hsc|higher secondary|উচ্চ মাধ্যমিক)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "HSC" to ""
        Regex("""\b(ssc|secondary|মাধ্যমিক)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "SSC" to ""
        else -> null
    }
}
