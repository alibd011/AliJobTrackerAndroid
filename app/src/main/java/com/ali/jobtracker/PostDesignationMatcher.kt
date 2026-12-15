package com.ali.jobtracker

import java.util.Locale

internal object PostDesignationMatcher {
    private val roleModifiersBefore = setOf(
        "senior", "junior", "chief", "deputy", "additional", "assistant",
        "associate", "principal", "head", "lead", "sub", "trainee",
        "primary", "secondary", "preschool", "preprimary", "pre",
        "প্রধান", "জ্যেষ্ঠ", "সিনিয়র", "সিনিয়র", "জুনিয়র", "জুনিয়র",
        "প্রাথমিক", "মাধ্যমিক", "প্রি", "প্রাক", "উপ", "অতিরিক্ত", "সহকারী"
    )
    private val roleModifiersAfter = setOf(
        "senior", "junior", "grade", "level", "primary", "secondary",
        "preschool", "pre", "preprimary", "cum", "computer", "typist",
        "accounts", "cash", "store", "field", "project", "trainee",
        "temporary", "contract", "প্রাথমিক", "মাধ্যমিক", "উচ্চ", "প্রি",
        "প্রাক", "বিশেষ", "কাম", "কম্পিউটার", "মুদ্রাক্ষরিক", "হিসাব",
        "ক্যাশ", "স্টোর", "প্রকল্প", "চুক্তিভিত্তিক", "অস্থায়ী", "অস্থায়ী"
    )
    private val preschoolTerms = listOf(
        "প্রি স্কুল", "প্রি প্রাইমারি", "প্রাক প্রাথমিক",
        "preschool", "pre school", "pre primary", "pre-primary"
    )

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun matches(text: String, post: String): Boolean {
        val normalized = normalize(text)
        val normalizedPost = normalize(post)
        if (normalized.isBlank() || normalizedPost.isBlank()) return false

        val isGenericAssistantTeacher =
            normalizedPost == normalize("সহকারী শিক্ষক") ||
            normalizedPost == normalize("assistant teacher")
        val terms = mutableListOf(normalizedPost)
        if (isGenericAssistantTeacher) {
            terms.add("assistant teacher")
            terms.add("assistant teachers")
            // Guard immediately following role qualifiers explicitly. This
            // prevents generic Assistant Teacher from inheriting a specialized
            // primary/secondary/preschool designation.
            val basePhrases = listOf("সহকারী শিক্ষক", "assistant teacher")
            for (base in basePhrases) {
                val index = normalized.indexOf(base)
                if (index >= 0) {
                    val following = normalized.substring(index + base.length).trim().substringBefore(' ')
                    if (following in roleModifiersAfter) return false
                }
            }
        } else if (normalizedPost.contains(normalize("সহকারী শিক্ষক")) &&
            preschoolTerms.any { normalizedPost.contains(normalize(it)) }) {
            // Permit the same specialized designation when the official notice
            // is published in English, without broadening it to generic teacher notices.
            terms.add("assistant teacher pre school")
            terms.add("assistant teacher preschool")
            terms.add("assistant teacher pre primary")
            terms.add("assistant teacher preprimary")
        }

        fun exactRolePhrase(term: String): Boolean {
            var index = normalized.indexOf(term)
            while (index >= 0) {
                val end = index + term.length
                val leftBoundary = index == 0 || normalized[index - 1] == ' '
                val rightBoundary = end == normalized.length || normalized[end] == ' '
                if (leftBoundary && rightBoundary) {
                    val preceding = normalized.substring(0, index).trim().substringAfterLast(' ')
                    val following = normalized.substring(end).trim().substringBefore(' ')
                    if (preceding !in roleModifiersBefore && following !in roleModifiersAfter) return true
                }
                index = normalized.indexOf(term, index + 1)
            }
            return false
        }

        if (terms.none { exactRolePhrase(it) }) return false
        if (isGenericAssistantTeacher && preschoolTerms.any { normalized.contains(normalize(it)) }) return false
        return true
    }
}
