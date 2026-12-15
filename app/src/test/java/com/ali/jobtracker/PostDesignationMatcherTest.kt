package com.ali.jobtracker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PostDesignationMatcherTest {
    @Test fun genericAssistantTeacherMatchesGenericNotice() {
        assertTrue(PostDesignationMatcher.matches("সহকারী শিক্ষক পদের লিখিত পরীক্ষার ফলাফল", "সহকারী শিক্ষক"))
    }
    @Test fun genericAssistantTeacherDoesNotMatchPreschoolNotice() {
        assertFalse(PostDesignationMatcher.matches("সহকারী শিক্ষক (প্রি-স্কুল) পদের লিখিত পরীক্ষার ফলাফল", "সহকারী শিক্ষক"))
        assertFalse(PostDesignationMatcher.matches("Assistant Teacher Pre-School Written Result", "সহকারী শিক্ষক"))
    }
    @Test fun preschoolPostDoesNotMatchGenericNotice() {
        assertFalse(PostDesignationMatcher.matches("সহকারী শিক্ষক পদের লিখিত পরীক্ষার ফলাফল", "সহকারী শিক্ষক (প্রি-স্কুল)"))
        assertTrue(PostDesignationMatcher.matches("সহকারী শিক্ষক (প্রি-স্কুল) পদের লিখিত পরীক্ষার ফলাফল", "সহকারী শিক্ষক (প্রি-স্কুল)"))
        assertTrue(PostDesignationMatcher.matches("Assistant Teacher Pre-School Written Result", "সহকারী শিক্ষক (প্রি-স্কুল)"))
    }
    @Test fun roleQualifiersPreventOverlappingMatches() {
        assertFalse(PostDesignationMatcher.matches("Senior Accountant written result", "Accountant"))
        assertFalse(PostDesignationMatcher.matches("সহকারী শিক্ষক (প্রাথমিক) পরীক্ষার সময়সূচি", "সহকারী শিক্ষক"))
        assertTrue(PostDesignationMatcher.matches("Accountant written result", "Accountant"))
    }
    @Test fun matchingIgnoresCaseAndPunctuationButKeepsWholePhrase() {
        assertTrue(PostDesignationMatcher.matches("ASSISTANT TEACHER - FINAL RESULT", "Assistant Teacher"))
        assertFalse(PostDesignationMatcher.matches("Assistant Teachers' Assistant", "Assistant Teacher"))
    }
}
