package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.time.Instant

class WorkListFiltersTest {
    @Test fun defaultFilterPreservesExistingUnfilteredPaths() {
        val empty = WorkListFilter()
        assertFalse(empty.hasActiveFilters)
        assertEquals(
            githubIssuesPath(GitHubIssueScope.ASSIGNED, GitHubIssueState.OPEN),
            githubIssuesPath(GitHubIssueScope.ASSIGNED, GitHubIssueState.OPEN, empty),
        )
        assertEquals(
            githubRepositoryIssuesPath("acme/Mobile", GitHubIssueState.OPEN),
            githubRepositoryIssuesPath("acme/Mobile", GitHubIssueState.OPEN, empty),
        )
        assertEquals(
            githubPullRequestsPath(GitHubPullRequestFilter.OPEN),
            githubPullRequestsPath(GitHubPullRequestFilter.OPEN, empty),
        )
        assertEquals(
            githubRepositoryPullRequestsPath("acme/Mobile", GitHubRepositoryPullRequestState.OPEN),
            githubRepositoryPullRequestsPath("acme/Mobile", GitHubRepositoryPullRequestState.OPEN, empty),
        )
    }

    @Test fun globalIssuesPathUsesRestForLabelAndSortAndSearchForKeywordOrAuthor() {
        val labelAndSort = WorkListFilter(label = "good first issue", sort = WorkItemSort.COMMENTS_DESC)
        assertFalse(githubIssuesUsesSearchEndpoint(labelAndSort))
        assertEquals(
            "/issues?filter=assigned&state=open&pulls=false" +
                "&labels=good+first+issue&sort=comments&direction=desc&per_page=50",
            githubIssuesPath(GitHubIssueScope.ASSIGNED, GitHubIssueState.OPEN, labelAndSort),
        )

        val keywordAndAuthor =
            WorkListFilter(
                query = "  login   timeout ",
                label = "bug",
                author = "@alice",
                sort = WorkItemSort.CREATED_ASC,
            )
        assertTrue(githubIssuesUsesSearchEndpoint(keywordAndAuthor))
        assertEquals(
            "/search/issues?q=is%3Aissue+assignee%3A%40me+state%3Aopen" +
                "+label%3Abug+author%3Aalice+login+timeout&sort=created&order=asc&per_page=50",
            githubIssuesPath(GitHubIssueScope.ASSIGNED, GitHubIssueState.OPEN, keywordAndAuthor),
        )

        val createdScopeWithoutAuthor = WorkListFilter(query = "crash")
        assertEquals(
            "/search/issues?q=is%3Aissue+author%3A%40me+crash&sort=updated&order=desc&per_page=50",
            githubIssuesPath(GitHubIssueScope.CREATED, GitHubIssueState.ALL, createdScopeWithoutAuthor),
        )
    }

    @Test fun createdScopePreservesAuthorMeAndIgnoresConflictingAuthorFilter() {
        val staleAuthorOnly = WorkListFilter(author = "@alice")
        assertFalse(githubIssuesUsesSearchEndpoint(staleAuthorOnly, GitHubIssueScope.CREATED))
        assertTrue(githubIssuesUsesSearchEndpoint(staleAuthorOnly, GitHubIssueScope.ASSIGNED))
        assertEquals(
            githubIssuesPath(GitHubIssueScope.CREATED, GitHubIssueState.OPEN),
            githubIssuesPath(GitHubIssueScope.CREATED, GitHubIssueState.OPEN, staleAuthorOnly),
        )
        assertFalse(staleAuthorOnly.forIssueScope(GitHubIssueScope.CREATED).hasActiveFilters)
        assertEquals(staleAuthorOnly, staleAuthorOnly.forIssueScope(GitHubIssueScope.ASSIGNED))

        val staleAuthorWithLabel =
            WorkListFilter(
                label = "bug",
                author = "@alice",
                sort = WorkItemSort.UPDATED_DESC,
            )
        assertFalse(githubIssuesUsesSearchEndpoint(staleAuthorWithLabel, GitHubIssueScope.CREATED))
        assertEquals(
            "/issues?filter=created&state=open&pulls=false" +
                "&labels=bug&sort=updated&direction=desc&per_page=50",
            githubIssuesPath(GitHubIssueScope.CREATED, GitHubIssueState.OPEN, staleAuthorWithLabel),
        )

        val staleAuthorWithQuery = WorkListFilter(author = "@alice", query = "crash")
        assertTrue(githubIssuesUsesSearchEndpoint(staleAuthorWithQuery, GitHubIssueScope.CREATED))
        val searchPath =
            githubIssuesPath(GitHubIssueScope.CREATED, GitHubIssueState.OPEN, staleAuthorWithQuery)
        assertEquals(
            "/search/issues?q=is%3Aissue+author%3A%40me+state%3Aopen+crash&sort=updated&order=desc&per_page=50",
            searchPath,
        )
        assertFalse(searchPath.contains("author%3Aalice"))
    }

    @Test fun createdScopeOfflineFallbackIgnoresStaleAuthorFilter() {
        val cache = FakeWorkListCacheStore()
        val offlineClient = GitHubHttpClient(URI.create("http://127.0.0.1:1/"))
        val cachedCreatedIssuesJson = """[
            {
                "number": 7,
                "title": "Crash ao abrir tela",
                "state": "open",
                "repository": { "full_name": "acme/Mobile" },
                "html_url": "https://github.com/acme/Mobile/issues/7",
                "user": { "login": "octocat" },
                "assignees": [],
                "labels": [{ "name": "bug" }],
                "updated_at": "2026-10-20T12:00:00Z"
            }
        ]"""
        cache.put(
            "octocat",
            githubIssuesPath(GitHubIssueScope.CREATED, GitHubIssueState.OPEN),
            cachedCreatedIssuesJson,
            200,
        )

        val result =
            GitHubIssuePager(
                client = offlineClient,
                accessToken = "token",
                scope = GitHubIssueScope.CREATED,
                state = GitHubIssueState.OPEN,
                cacheStore = cache,
                accountLogin = "octocat",
                workFilter = WorkListFilter(query = "crash", author = "@alice"),
            ).loadNext()

        assertTrue(result is GitHubPageResult.Loaded)
        val loaded = result as GitHubPageResult.Loaded
        assertTrue(loaded.isOfflineCache)
        assertEquals(listOf(7), loaded.items.map(GitHubIssue::number))
    }

    @Test fun repositoryIssuesPathUsesRestForLabelCreatorSortAndSearchForKeyword() {
        val restFilter =
            WorkListFilter(
                label = "good first issue",
                author = "@bob",
                sort = WorkItemSort.UPDATED_DESC,
            )
        assertFalse(githubRepositoryIssuesUsesSearchEndpoint(restFilter))
        assertEquals(
            "/repos/acme/Mobile/issues?state=open&labels=good+first+issue" +
                "&creator=bob&sort=updated&direction=desc&per_page=50",
            githubRepositoryIssuesPath("acme/Mobile", GitHubIssueState.OPEN, restFilter),
        )

        val searchFilter =
            WorkListFilter(
                query = "oauth token",
                label = "bug: critical",
                author = "@carol",
                sort = WorkItemSort.CREATED_DESC,
            )
        assertTrue(githubRepositoryIssuesUsesSearchEndpoint(searchFilter))
        assertEquals(
            "/search/issues?q=repo%3Aacme%2FMobile+is%3Aissue+state%3Aclosed" +
                "+label%3A%22bug%3A+critical%22+author%3Acarol+oauth+token&sort=created&order=desc&per_page=50",
            githubRepositoryIssuesPath("acme/Mobile", GitHubIssueState.CLOSED, searchFilter),
        )
    }

    @Test fun globalPullRequestsPathEncodesKeywordLabelAuthorAndSort() {
        val filter =
            WorkListFilter(
                query = "dark mode",
                label = "ui polish",
                author = "@dev-one",
                sort = WorkItemSort.COMMENTS_DESC,
            )
        assertEquals(
            "/search/issues?q=is%3Apr+involves%3A%40me+state%3Aopen" +
                "+label%3A%22ui+polish%22+author%3Adev-one+dark+mode&sort=comments&order=desc&per_page=50",
            githubPullRequestsPath(GitHubPullRequestFilter.OPEN, filter),
        )
    }

    @Test fun repositoryPullRequestsPathUsesRestForSortOnlyAndSearchForFilters() {
        val sortOnly = WorkListFilter(sort = WorkItemSort.COMMENTS_DESC)
        assertFalse(githubRepositoryPullRequestsUsesSearchEndpoint(sortOnly))
        assertEquals(
            "/repos/acme/Mobile/pulls?state=open&sort=popularity&direction=desc&per_page=50",
            githubRepositoryPullRequestsPath("acme/Mobile", GitHubRepositoryPullRequestState.OPEN, sortOnly),
        )

        val withFilters = WorkListFilter(query = "refactor", label = "cleanup", author = "alice")
        assertTrue(githubRepositoryPullRequestsUsesSearchEndpoint(withFilters))
        assertEquals(
            "/search/issues?q=repo%3Aacme%2FMobile+is%3Apr+state%3Aopen" +
                "+label%3Acleanup+author%3Aalice+refactor&sort=updated&order=desc&per_page=50",
            githubRepositoryPullRequestsPath("acme/Mobile", GitHubRepositoryPullRequestState.OPEN, withFilters),
        )
    }

    @Test fun sanitizersStripControlCharsAndQuotesSafely() {
        assertEquals("login flow", sanitizeSearchKeywords("  login\n\tflow\r "))
        assertEquals("octocat", sanitizeAuthorLogin("  @octocat\" \n "))
        assertEquals("label:\"good first issue\"", formatSearchLabelQualifier("  \"good first issue\"  "))
        assertEquals("label:bug", formatSearchLabelQualifier("bug"))
    }

    @Test fun parseGitHubIssueSearchExtractsRepositoryUrlAndSkipsPullRequests() {
        val json = """{
            "total_count": 2,
            "incomplete_results": false,
            "items": [
                {
                    "number": 42,
                    "title": "Erro no login",
                    "state": "open",
                    "repository_url": "https://api.github.com/repos/acme/Mobile",
                    "html_url": "https://github.com/acme/Mobile/issues/42",
                    "user": { "login": "alice" },
                    "assignees": [{ "login": "bob" }],
                    "labels": [{ "name": "bug" }],
                    "updated_at": "2026-10-20T12:00:00Z"
                },
                {
                    "number": 43,
                    "title": "PR que não deve aparecer",
                    "state": "open",
                    "repository_url": "https://api.github.com/repos/acme/Mobile",
                    "html_url": "https://github.com/acme/Mobile/pull/43",
                    "pull_request": { "url": "https://api.github.com/repos/acme/Mobile/pulls/43" },
                    "user": { "login": "carol" }
                }
            ]
        }"""

        val parsed = parseGitHubIssueSearch(json)
        assertEquals(1, parsed.size)
        assertEquals(42, parsed[0].number)
        assertEquals("acme/Mobile", parsed[0].repository)
        assertEquals("alice", parsed[0].author)
        assertEquals(listOf("bug"), parsed[0].labels)
    }

    @Test fun parseGitHubRepositoryPullRequestSearchClassifiesOpenClosedAndMerged() {
        val json = """{
            "total_count": 3,
            "incomplete_results": false,
            "items": [
                {
                    "number": 10,
                    "title": "PR aberto",
                    "state": "open",
                    "repository_url": "https://api.github.com/repos/acme/Mobile",
                    "html_url": "https://github.com/acme/Mobile/pull/10",
                    "pull_request": { "url": "https://api.github.com/repos/acme/Mobile/pulls/10", "merged_at": null },
                    "user": { "login": "alice" },
                    "labels": [{ "name": "feature" }]
                },
                {
                    "number": 11,
                    "title": "PR mesclado",
                    "state": "closed",
                    "repository_url": "https://api.github.com/repos/acme/Mobile",
                    "html_url": "https://github.com/acme/Mobile/pull/11",
                    "pull_request": {
                        "url": "https://api.github.com/repos/acme/Mobile/pulls/11",
                        "merged_at": "2026-10-22T15:00:00Z"
                    },
                    "user": { "login": "bob" },
                    "labels": []
                },
                {
                    "number": 12,
                    "title": "PR fechado",
                    "state": "closed",
                    "repository_url": "https://api.github.com/repos/acme/Mobile",
                    "html_url": "https://github.com/acme/Mobile/pull/12",
                    "pull_request": { "url": "https://api.github.com/repos/acme/Mobile/pulls/12", "merged_at": null },
                    "user": { "login": "carol" },
                    "labels": []
                }
            ]
        }"""

        val parsed = parseGitHubRepositoryPullRequestSearch(json, "acme/Mobile")
        assertEquals(3, parsed.size)
        assertEquals(GitHubPullRequestState.OPEN, parsed[0].state)
        assertEquals(GitHubPullRequestState.MERGED, parsed[1].state)
        assertEquals(GitHubPullRequestState.CLOSED, parsed[2].state)
    }

    @Test fun localFilteringMatchesKeywordLabelAuthorAndSort() {
        val issues =
            listOf(
                GitHubIssue(
                    number = 5,
                    title = "Falha no login OAuth",
                    state = GitHubIssueState.OPEN,
                    repository = "acme/Mobile",
                    author = "alice",
                    assignees = emptyList(),
                    labels = listOf("bug", "auth"),
                    updatedAt = Instant.parse("2026-10-10T10:00:00Z"),
                ),
                GitHubIssue(
                    number = 12,
                    title = "Melhorar tela de login",
                    state = GitHubIssueState.OPEN,
                    repository = "acme/Mobile",
                    author = "bob",
                    assignees = emptyList(),
                    labels = listOf("enhancement"),
                    updatedAt = Instant.parse("2026-10-20T10:00:00Z"),
                ),
            )

        val filtered =
            filterIssuesLocally(
                issues,
                WorkListFilter(query = "login", label = "BUG", author = "@Alice"),
            )
        assertEquals(listOf(5), filtered.map(GitHubIssue::number))

        val sortedNewest =
            filterIssuesLocally(issues, WorkListFilter(query = "login", sort = WorkItemSort.CREATED_DESC))
        assertEquals(listOf(12, 5), sortedNewest.map(GitHubIssue::number))

        val prs =
            listOf(
                GitHubPullRequest(
                    number = 3,
                    title = "Corrigir cache offline",
                    state = GitHubPullRequestState.OPEN,
                    repository = "acme/Mobile",
                    author = "alice",
                    labels = listOf("bug"),
                    updatedAt = Instant.parse("2026-10-15T10:00:00Z"),
                ),
                GitHubPullRequest(
                    number = 8,
                    title = "Atualizar tema",
                    state = GitHubPullRequestState.OPEN,
                    repository = "acme/Mobile",
                    author = "bob",
                    labels = listOf("ui"),
                    updatedAt = Instant.parse("2026-10-18T10:00:00Z"),
                ),
            )
        val filteredPrs = filterPullRequestsLocally(prs, WorkListFilter(query = "offline", author = "alice"))
        assertEquals(listOf(3), filteredPrs.map(GitHubPullRequest::number))
    }

    @Test fun issuePagerFallbacksToDefaultCacheAndFiltersLocallyWhenOffline() {
        val cache = FakeWorkListCacheStore()
        val offlineClient = GitHubHttpClient(URI.create("http://127.0.0.1:1/"))
        val cachedIssuesJson = """[
            {
                "number": 1,
                "title": "Bug no login",
                "state": "open",
                "repository": { "full_name": "acme/Mobile" },
                "html_url": "https://github.com/acme/Mobile/issues/1",
                "user": { "login": "alice" },
                "assignees": [],
                "labels": [{ "name": "bug" }],
                "updated_at": "2026-10-20T12:00:00Z"
            },
            {
                "number": 2,
                "title": "Refatorar ícones",
                "state": "open",
                "repository": { "full_name": "acme/Mobile" },
                "html_url": "https://github.com/acme/Mobile/issues/2",
                "user": { "login": "bob" },
                "assignees": [],
                "labels": [{ "name": "ui" }],
                "updated_at": "2026-10-21T12:00:00Z"
            }
        ]"""
        cache.put(
            "octocat",
            githubIssuesPath(GitHubIssueScope.ASSIGNED, GitHubIssueState.OPEN),
            cachedIssuesJson,
            200,
        )

        val issueResult =
            GitHubIssuePager(
                client = offlineClient,
                accessToken = "token",
                scope = GitHubIssueScope.ASSIGNED,
                state = GitHubIssueState.OPEN,
                cacheStore = cache,
                accountLogin = "octocat",
                workFilter = WorkListFilter(query = "login", label = "bug"),
            ).loadNext()

        assertTrue(issueResult is GitHubPageResult.Loaded)
        val loadedIssues = issueResult as GitHubPageResult.Loaded
        assertTrue(loadedIssues.isOfflineCache)
        assertEquals(listOf(1), loadedIssues.items.map(GitHubIssue::number))
    }

    @Test fun pullRequestPagerFallbacksToDefaultCacheAndFiltersLocallyWhenOffline() {
        val cache = FakeWorkListCacheStore()
        val offlineClient = GitHubHttpClient(URI.create("http://127.0.0.1:1/"))
        val cachedPrsJson = """{
            "total_count": 2,
            "incomplete_results": false,
            "items": [
                {
                    "number": 31,
                    "title": "Corrigir login biométrico",
                    "state": "open",
                    "repository_url": "https://api.github.com/repos/acme/Mobile",
                    "html_url": "https://github.com/acme/Mobile/pull/31",
                    "pull_request": { "url": "https://api.github.com/repos/acme/Mobile/pulls/31" },
                    "user": { "login": "alice" },
                    "labels": [{ "name": "bug" }]
                },
                {
                    "number": 32,
                    "title": "Ajustar README",
                    "state": "open",
                    "repository_url": "https://api.github.com/repos/acme/Mobile",
                    "html_url": "https://github.com/acme/Mobile/pull/32",
                    "pull_request": { "url": "https://api.github.com/repos/acme/Mobile/pulls/32" },
                    "user": { "login": "bob" },
                    "labels": [{ "name": "docs" }]
                }
            ]
        }"""
        cache.put("octocat", githubPullRequestsPath(GitHubPullRequestFilter.OPEN), cachedPrsJson, 200)

        val prResult =
            GitHubPullRequestPager(
                client = offlineClient,
                accessToken = "token",
                filter = GitHubPullRequestFilter.OPEN,
                cacheStore = cache,
                accountLogin = "octocat",
                workFilter = WorkListFilter(query = "biométrico", author = "alice"),
            ).loadNext()

        assertTrue(prResult is GitHubPullRequestPageResult.Loaded)
        val loadedPrs = prResult as GitHubPullRequestPageResult.Loaded
        assertTrue(loadedPrs.page.isOfflineCache)
        assertEquals(listOf(31), loadedPrs.page.items.map(GitHubPullRequest::number))
    }

    @Test fun workListFilterHasActiveCriteriaExcludesSortOnlyChanges() {
        assertFalse(WorkListFilter().hasActiveCriteria)
        assertFalse(WorkListFilter(query = "   ", label = " ", author = "@").hasActiveCriteria)
        assertFalse(WorkListFilter(sort = WorkItemSort.COMMENTS_DESC).hasActiveCriteria)
        assertTrue(WorkListFilter(sort = WorkItemSort.COMMENTS_DESC).hasActiveFilters)

        assertTrue(WorkListFilter(query = "login").hasActiveCriteria)
        assertTrue(WorkListFilter(label = "bug").hasActiveCriteria)
        assertTrue(WorkListFilter(author = "@alice").hasActiveCriteria)
    }

    @Test fun buildKanbanFilterSummaryAppendsActiveQueryLabelAndAuthor() {
        assertEquals(
            "Atribuídas a mim · Abertas",
            buildKanbanFilterSummary(
                GitHubIssueScope.ASSIGNED,
                GitHubIssueState.OPEN,
                WorkListFilter(),
            ),
        )
        assertEquals(
            "Atribuídas a mim · Abertas",
            buildKanbanFilterSummary(
                GitHubIssueScope.ASSIGNED,
                GitHubIssueState.OPEN,
                WorkListFilter(sort = WorkItemSort.CREATED_ASC),
            ),
        )
        assertEquals(
            "Criadas por mim · Todas · Busca: login timeout · Rótulo: bug · Autor: @alice",
            buildKanbanFilterSummary(
                GitHubIssueScope.CREATED,
                GitHubIssueState.ALL,
                WorkListFilter(query = "  login   timeout ", label = " bug ", author = "@alice"),
            ),
        )
    }

    @Test fun workListFilterSaverRoundTripsState() {
        val original =
            WorkListFilter(
                query = "login",
                label = "bug",
                author = "alice",
                sort = WorkItemSort.CREATED_DESC,
            )
        val saved =
            with(WorkListFilterSaver) {
                androidx.compose.runtime.saveable
                    .SaverScope { true }
                    .save(original)
            }
        val restored = WorkListFilterSaver.restore(saved!!)
        assertEquals(original, restored)
    }

    private class FakeWorkListCacheStore : GitHubCacheStore {
        private val entries = mutableMapOf<Pair<String, String>, CachedResponse>()

        override fun get(
            accountLogin: String,
            resourceKey: String,
        ): CachedResponse? = entries[accountLogin to resourceKey]

        override fun put(
            accountLogin: String,
            resourceKey: String,
            payload: String,
            statusCode: Int,
            ttlMillis: Long,
            etag: String?,
        ): Boolean {
            val now = System.currentTimeMillis()
            entries[accountLogin to resourceKey] =
                CachedResponse(accountLogin, resourceKey, payload, statusCode, now, now + ttlMillis, etag)
            return true
        }

        override fun updateTimestamp(
            accountLogin: String,
            resourceKey: String,
            revalidatedAtMillis: Long,
            ttlMillis: Long,
            etag: String?,
        ): Boolean {
            val existing = entries[accountLogin to resourceKey] ?: return false
            entries[accountLogin to resourceKey] =
                existing.copy(
                    createdAtMillis = revalidatedAtMillis,
                    expiresAtMillis = revalidatedAtMillis + ttlMillis,
                    etag = etag ?: existing.etag,
                )
            return true
        }

        override fun clear(accountLogin: String): Boolean {
            entries.keys.removeAll { it.first == accountLogin }
            return true
        }

        override fun clearAll(): Boolean {
            entries.clear()
            return true
        }
    }
}
