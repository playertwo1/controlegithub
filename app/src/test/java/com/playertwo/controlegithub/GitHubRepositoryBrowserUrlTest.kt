package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubRepositoryBrowserUrlTest {
    @Test fun opensTheExactRepositoryOnGitHub() {
        assertEquals("https://github.com/acme-dev/My_Project.kt", githubRepositoryBrowserUrl("acme-dev/My_Project.kt"))
        assertEquals("https://github.com/acme/.github", githubRepositoryBrowserUrl("acme/.github"))
    }

    @Test fun rejectsAnythingOtherThanOwnerAndRepository() {
        listOf(
            "",
            "acme",
            "acme/project/issues",
            "acme/.",
            "acme/..",
            "acme///project",
            "acme/project?token=123",
            "acme/project#readme",
            "acme/%2e%2e",
            "https://example.com/acme/project",
            "acme/project\n",
        ).forEach { assertNull(it, githubRepositoryBrowserUrl(it)) }
    }
}
