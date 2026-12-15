package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorBannerAndHelpersTest {
    @Test
    fun rateLimitRetryHintUsesConsistentPortugueseCopy() {
        assertEquals(
            "Tente novamente após 14:30.",
            formatRateLimitRetryHint("14:30"),
        )
    }
}
