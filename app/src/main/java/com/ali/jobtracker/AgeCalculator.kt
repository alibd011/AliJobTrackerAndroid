package com.ali.jobtracker

import java.util.Calendar
import java.util.Date

internal object AgeCalculator {
    data class Age(val years: Int, val months: Int, val days: Int)

    fun calculate(dateOfBirth: Date, referenceDate: Date): Age? {
        val birth = Calendar.getInstance().apply {
            time = dateOfBirth
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val reference = Calendar.getInstance().apply {
            time = referenceDate
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (reference.before(birth)) return null

        var years = reference.get(Calendar.YEAR) - birth.get(Calendar.YEAR)
        var months = reference.get(Calendar.MONTH) - birth.get(Calendar.MONTH)
        var days = reference.get(Calendar.DAY_OF_MONTH) - birth.get(Calendar.DAY_OF_MONTH)

        if (days < 0) {
            months--
            val previousMonth = (reference.clone() as Calendar).apply {
                add(Calendar.MONTH, -1)
            }
            days += previousMonth.getActualMaximum(Calendar.DAY_OF_MONTH)
        }
        if (months < 0) {
            years--
            months += 12
        }
        return Age(years, months, days)
    }

    fun isWithinAgeLimit(age: Age, minimum: Int?, maximum: Int?): Boolean? {
        if (minimum == null && maximum == null) return null
        if (minimum != null && age.years < minimum) return false
        if (maximum != null && (age.years > maximum ||
                (age.years == maximum && (age.months > 0 || age.days > 0)))) return false
        return true
    }

    fun meetsMinimumEducation(
        records: org.json.JSONArray,
        requiredDegree: String,
        requiredSubject: String
    ): Boolean? {
        val required = degreeRank(requiredDegree)
        if (requiredDegree.isBlank() || required == null) return null
        val subjectNeedle = requiredSubject.trim().lowercase()
        var foundAnyEducation = false
        for (i in 0 until records.length()) {
            val item = records.optJSONObject(i) ?: continue
            val rank = degreeRank(item.optString("degree")) ?: continue
            foundAnyEducation = true
            if (rank < required) continue
            if (subjectNeedle.isBlank()) return true
            val savedSubject = item.optString("subject").trim().lowercase()
            if (savedSubject.isNotBlank() &&
                (savedSubject.contains(subjectNeedle) || subjectNeedle.contains(savedSubject))) return true
        }
        return if (foundAnyEducation) false else null
    }

    private fun degreeRank(value: String): Int? {
        val text = value.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
        return when {
            text.contains("masters") || text.contains("master") || text.contains("স্নাতকোত্তর") -> 5
            text.contains("honours") || text.contains("honors") || text.contains("bachelor") ||
                text.contains("graduation") || text.contains("স্নাতক") -> 4
            text.contains("hsc") || text.contains("উচ্চমাধ্যমিক") -> 3
            text.contains("ssc") || text.contains("মাধ্যমিক") -> 2
            text.contains("jsc") -> 1
            else -> null
        }
    }
}
