package com.playertwo.controlegithub

import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.node.Document
import org.commonmark.node.Heading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubMarkdownTest {
    @Test fun parsesSupportedCommonMarkAndGfmTablesWithoutProducingHtml() {
        val document =
            parseGitHubMarkdown(
                """# Título
               |**ênfase** `código` e [issue](https://github.com/acme/mobile/issues/7)
               |
               || Nome | Valor |
               || --- | --- |
               || Unicode | ação |
               |
               |<script>literal</script>
                """.trimMargin(),
            )

        assertTrue(document is Document)
        val topLevel = document!!.children().toList()
        assertTrue(topLevel[0] is Heading)
        assertTrue(topLevel.any { it is TableBlock })
        assertTrue(topLevel.any { it is org.commonmark.node.HtmlBlock })
    }

    @Test fun oversizedInputFallsBackWithoutTruncatingOrThrowing() {
        val oversized = "á".repeat(MAX_GITHUB_MARKDOWN_CHARS + 1)

        assertNull(parseGitHubMarkdown(oversized))
        assertEquals(MAX_GITHUB_MARKDOWN_CHARS + 1, oversized.length)
    }

    @Test fun excessiveAstNodeCountFallsBackInsteadOfCreatingAnUnboundedComposeTree() {
        val manyBlocks =
            buildString {
                repeat(MAX_GITHUB_MARKDOWN_AST_NODES + 1) { append("block\n\n") }
            }
        assertTrue(manyBlocks.length < MAX_GITHUB_MARKDOWN_CHARS)

        assertNull(parseGitHubMarkdown(manyBlocks))
    }

    @Test fun markdownRouteReusesExistingDestinationInsteadOfGrowingCycles() {
        val first = GitHubMarkdownDestination.Repository("acme", "mobile")
        val second = GitHubMarkdownDestination.Repository("acme", "docs")
        val third = GitHubMarkdownDestination.Issue("acme", "mobile", 7)
        val stack = listOf(first, second, third)

        assertEquals(listOf(first, second), appendMarkdownRoute(stack, second))
        assertEquals(stack, appendMarkdownRoute(stack, third))
    }

    @Test fun markdownRouteDepthIsBounded() {
        val stack =
            (0 until MAX_GITHUB_MARKDOWN_ROUTE_DEPTH).map { index ->
                GitHubMarkdownDestination.Repository("acme", "repo-$index")
            }
        val next = GitHubMarkdownDestination.Repository("acme", "one-too-many")

        assertEquals(MAX_GITHUB_MARKDOWN_ROUTE_DEPTH, stack.size)
        assertNull(appendMarkdownRoute(stack, next))
    }

    @Test fun recognizedGithubUrlsMapOnlyToUnambiguousInAppRoutes() {
        assertEquals(
            GitHubMarkdownLinkTarget.InApp(GitHubMarkdownDestination.Repository("acme", "mobile")),
            classifyGitHubMarkdownLink("https://github.com/acme/mobile"),
        )
        assertEquals(
            GitHubMarkdownLinkTarget.InApp(GitHubMarkdownDestination.Issue("acme", "mobile", 7)),
            classifyGitHubMarkdownLink("https://github.com/acme/mobile/issues/7#issuecomment-99"),
        )
        assertEquals(
            GitHubMarkdownLinkTarget.InApp(GitHubMarkdownDestination.PullRequest("acme", "mobile", 12)),
            classifyGitHubMarkdownLink("https://github.com/acme/mobile/pull/12"),
        )
    }

    @Test fun malformedAndUnsafeLinksRemainInert() {
        listOf(
            "javascript:alert(1)",
            "http://github.com/acme/mobile",
            "file:///etc/passwd",
            "content://provider/item",
            "data:text/html,hello",
            "../relative.md",
            "https://github.com.evil.test/acme/mobile",
            "https://github.com@evil.test/acme/mobile",
            "https://github.com:444/acme/mobile",
            "https://github.com/acme/mobile/issues/nope",
            "https://github.com/acme/mobile/issues/0",
            "https://github.com/acme/mobile/issues/nope/extra",
            "https://github.com/acme/mobile/pull/0/files",
            "https://example.test/%zz",
        ).forEach { unsafe -> assertNull("Unexpected active link: $unsafe", classifyGitHubMarkdownLink(unsafe)) }

        assertFalse(classifyGitHubMarkdownLink("https://github.com.evil.test/acme/mobile") is GitHubMarkdownLinkTarget.InApp)
    }

    @Test fun externalHttpsIsReturnedForExplicitConfirmation() {
        assertEquals(
            GitHubMarkdownLinkTarget.External("https://example.test/docs?q=1", "example.test"),
            classifyGitHubMarkdownLink("https://example.test/docs?q=1"),
        )
        assertEquals(
            GitHubMarkdownLinkTarget.External("https://github.com/acme/mobile/issues", "github.com"),
            classifyGitHubMarkdownLink("https://github.com/acme/mobile/issues"),
        )
    }

    @Test fun relativeRepositoryImagesResolveAgainstTheDefaultBranchWithoutEscapingTheRepository() {
        val context = GitHubMarkdownRepositoryImages("storytold", "designcraft", "main")

        assertEquals(
            "https://raw.githubusercontent.com/storytold/designcraft/main/docs/images/page-cover.png",
            resolveGitHubMarkdownImage("docs/images/page-cover.png", context),
        )
        assertEquals(
            "https://raw.githubusercontent.com/storytold/designcraft/main/docs/images/page-2.png",
            resolveGitHubMarkdownImage("./docs/images/page-2.png", context),
        )
        assertNull(resolveGitHubMarkdownImage("../../other/repo/image.png", context))
        assertNull(resolveGitHubMarkdownImage("javascript:alert(1)", context))
        assertEquals(
            listOf("docs/images/page-cover.png" to "Capa"),
            githubHtmlImageSources("<img src=\"docs/images/page-cover.png\" alt=\"Capa\">"),
        )
    }

    @Test fun readmeCollectsRelativeHtmlAndAllowedHttpsWhenTheyBelongToTheRepository() {
        val repository = GitHubMarkdownRepositoryImages("acme", "Mobile", "feature/mobile")
        val document =
            parseGitHubMarkdown(
                """
                # Intro

                <img src="docs/images/page-cover.png" alt="README cover">

                ![logo](https://user-images.githubusercontent.com/logo.png)

                ![external image](https://example.test/external.png)

                ![broken](https://raw.githubusercontent.com/acme/Mobile/feature/mobile/missing.png)
                """.trimIndent(),
            )!!

        assertEquals(
            listOf(
                "https://raw.githubusercontent.com/acme/Mobile/feature/mobile/docs/images/page-cover.png" to "README cover",
                "https://user-images.githubusercontent.com/logo.png" to "logo",
                "https://raw.githubusercontent.com/acme/Mobile/feature/mobile/missing.png" to "broken",
            ),
            collectReadmeImages(document, repository).values.flatten(),
        )
        assertTrue(collectReadmeImages(document, null).isEmpty())
        assertTrue(collectReadmeImages(parseGitHubMarkdown("# Só texto")!!, repository).isEmpty())
    }

    @Test fun readmeKeepsEveryAllowedImageInsteadOfStoppingAtTwelve() {
        val repository = GitHubMarkdownRepositoryImages("acme", "app", "main")
        val markdown = (1..13).joinToString("\n") { "![n$it](https://user-images.githubusercontent.com/$it.png)" }
        val images = collectReadmeImages(parseGitHubMarkdown(markdown)!!, repository).values.flatten()

        assertEquals(13, images.size)
        assertEquals("https://user-images.githubusercontent.com/13.png" to "n13", images.last())
    }

    @Test fun relativeRepositoryImagesResolveAgainstBaseDirectoryAndRejectBranchRootEscape() {
        val rootContext = GitHubMarkdownRepositoryImages("acme", "app", "main")
        assertEquals(
            "https://raw.githubusercontent.com/acme/app/main/img.png",
            resolveGitHubMarkdownImage("img.png", rootContext),
        )
        assertEquals(
            "https://raw.githubusercontent.com/acme/app/main/img.png",
            resolveGitHubMarkdownImage("./img.png", rootContext),
        )
        assertNull(resolveGitHubMarkdownImage("../other-branch/secret.png", rootContext))
        assertNull(resolveGitHubMarkdownImage("./", rootContext))
        assertNull(resolveGitHubMarkdownImage(".", rootContext))

        val docsContext = GitHubMarkdownRepositoryImages("acme", "app", "main", "docs")
        assertEquals(
            "https://raw.githubusercontent.com/acme/app/main/docs/diagram.png",
            resolveGitHubMarkdownImage("diagram.png", docsContext),
        )
        assertEquals(
            "https://raw.githubusercontent.com/acme/app/main/docs/images/diagram.png",
            resolveGitHubMarkdownImage("./images/diagram.png", docsContext),
        )
        assertEquals(
            "https://raw.githubusercontent.com/acme/app/main/assets/logo.png",
            resolveGitHubMarkdownImage("../assets/logo.png", docsContext),
        )
        assertNull(resolveGitHubMarkdownImage("../../assets/logo.png", docsContext))
        assertNull(resolveGitHubMarkdownImage("%2e%2e/%2e%2e/assets/logo.png", docsContext))
        assertNull(resolveGitHubMarkdownImage("http://example.test/img.png", docsContext))
        assertNull(resolveGitHubMarkdownImage("images/bad\u0000.png", docsContext))

        val nestedBranchContext = GitHubMarkdownRepositoryImages("acme", "app", "feature/mobile", "docs/guides")
        assertEquals(
            "https://raw.githubusercontent.com/acme/app/feature/mobile/docs/guides/diagram.png",
            resolveGitHubMarkdownImage("./diagram.png", nestedBranchContext),
        )
        assertEquals(
            "https://raw.githubusercontent.com/acme/app/feature/mobile/docs/images/flow.png",
            resolveGitHubMarkdownImage("../images/flow.png", nestedBranchContext),
        )
        assertEquals(
            "https://raw.githubusercontent.com/acme/app/feature/mobile/assets/logo.png",
            resolveGitHubMarkdownImage("../../assets/logo.png", nestedBranchContext),
        )
        assertNull(resolveGitHubMarkdownImage("../../../other/logo.png", nestedBranchContext))

        assertNull(
            resolveGitHubMarkdownImage("img.png", GitHubMarkdownRepositoryImages("acme", "app", "main", "../secret")),
        )
        assertNull(
            resolveGitHubMarkdownImage("img.png", GitHubMarkdownRepositoryImages("acme", "app", "main", "docs/\u0007")),
        )
    }

    @Test fun readmeCollectsNestedRelativeImagesUsingBaseDirectory() {
        val repository = GitHubMarkdownRepositoryImages("acme", "app", "release/1", "docs")
        val document =
            parseGitHubMarkdown(
                """
                # Guia

                ![Diagrama](./images/diagram.png)

                <img src="../assets/logo.png" alt="Logo">

                ![Escapado](../../secret.png)
                """.trimIndent(),
            )!!

        assertEquals(
            listOf(
                "https://raw.githubusercontent.com/acme/app/release/1/docs/images/diagram.png" to "Diagrama",
                "https://raw.githubusercontent.com/acme/app/release/1/assets/logo.png" to "Logo",
            ),
            collectReadmeImages(document, repository).values.flatten(),
        )
    }
}

private fun org.commonmark.node.Node.children(): Sequence<org.commonmark.node.Node> =
    sequence {
        var child = firstChild
        while (child != null) {
            yield(child)
            child = child.next
        }
    }
