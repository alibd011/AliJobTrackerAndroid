package com.ali.jobmate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Regression coverage for conservative circular eligibility parsing.
class JobEligibilityTest {
    @Test fun parsesEnglishMaximumAge() {
        assertEquals(30, JobEligibility.extractMaximumAge("Maximum age limit is 30 years"))
    }

    @Test fun parsesBanglaMaximumAge() {
        assertEquals(32, JobEligibility.extractMaximumAge("অনূর্ধ্ব ৩২ বছর"))
    }

    @Test fun unknownAgeLimitStaysUnknown() {
        assertNull(JobEligibility.extractMaximumAge("Applicants must be graduates"))
    }

    @Test fun detectsMinimumEducation() {
        assertEquals("Honours", JobEligibility.extractEducation("Minimum qualification: Bachelor degree")?.first)
    }
}
