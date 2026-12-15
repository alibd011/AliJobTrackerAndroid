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
}
