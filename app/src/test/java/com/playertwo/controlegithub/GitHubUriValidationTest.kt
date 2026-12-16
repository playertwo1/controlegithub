package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubUriValidationTest {
    @Test
    fun acceptsValidGitHubWebUrlWithCaseInsensitiveHostAndPath() {
        val uri =
            parseTrustedGitHubHttpsUri(
                rawUrl = "https://GitHub.COM/Playertwo1/ControleGitHub/issues/42",
                expectedHost = "github.com",
                expectedPath = "/playertwo1/controlegithub/issues/42",
            )

        assertNotNull(uri)
        assertEquals("https", uri!!.scheme)
        assertEquals("/Playertwo1/ControleGitHub/issues/42", uri.path)
    }

    @Test
    fun acceptsValidGitHubApiUrlWithoutExpectedPath() {
        val uri =
            parseTrustedGitHubHttpsUri(
                rawUrl = "https://API.GITHUB.COM/repos/playertwo1/controlegithub/issues/7",
                expectedHost = "api.github.com",
            )

        assertNotNull(uri)
        assertEquals("/repos/playertwo1/controlegithub/issues/7", uri!!.path)
    }

    @Test
    fun rejectsInvalidSchemeHostPortUserInfoQueryFragmentAndPath() {
        val expectedPath = "/acme/mobile/pull/12"
        val invalidUrls =
            listOf(
                null,
                "",
                "not a valid uri ://",
                "http://github.com/acme/mobile/pull/12",
                "ftp://github.com/acme/mobile/pull/12",
                "https://github.com.evil.test/acme/mobile/pull/12",
                "https://api.github.com/acme/mobile/pull/12",
                "https://github.com:443/acme/mobile/pull/12",
                "https://github.com:8443/acme/mobile/pull/12",
                "https://user@github.com/acme/mobile/pull/12",
                "https://user:pass@github.com/acme/mobile/pull/12",
                "https://github.com/acme/mobile/pull/12?tab=files",
                "https://github.com/acme/mobile/pull/12#discussion_r1",
                "https://github.com/acme/mobile/issues/12",
                "https://github.com/acme/mobile/pull/13",
            )

        invalidUrls.forEach { url ->
            assertNull(
                "Expected URL to be rejected: $url",
                parseTrustedGitHubHttpsUri(
                    rawUrl = url,
                    expectedHost = "github.com",
                    expectedPath = expectedPath,
                ),
            )
        }
    }

    @Test
    fun rejectsInvalidGitHubApiUrls() {
        val invalidUrls =
            listOf(
                null,
                "http://api.github.com/repos/acme/mobile/issues/1",
                "https://github.com/repos/acme/mobile/issues/1",
                "https://api.github.com:443/repos/acme/mobile/issues/1",
                "https://token@api.github.com/repos/acme/mobile/issues/1",
                "https://api.github.com/repos/acme/mobile/issues/1?per_page=10",
                "https://api.github.com/repos/acme/mobile/issues/1#top",
            )

        invalidUrls.forEach { url ->
            assertNull(
                "Expected API URL to be rejected: $url",
                parseTrustedGitHubHttpsUri(
                    rawUrl = url,
                    expectedHost = "api.github.com",
                ),
            )
        }
    }
}
