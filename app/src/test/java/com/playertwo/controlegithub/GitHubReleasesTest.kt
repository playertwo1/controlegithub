package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class GitHubReleasesTest {
    private val json = """[
      {"id":10,"tag_name":"v1.1.0","name":"","body":"Notas","draft":false,"prerelease":true,
       "author":{"login":"me"},"published_at":"2026-10-19T10:00:00Z","assets":[]},
      {"id":9,"tag_name":"v1.0.0","name":"Versão 1.0","body":null,"draft":false,"prerelease":false,
       "published_at":"2026-10-18T10:00:00Z","assets":[
         {"id":1,"name":"app-release.apk","size":5242880,"download_count":3,
          "content_type":"application/vnd.android.package-archive",
          "digest":"sha256:${"a".repeat(64)}",
          "browser_download_url":"https://github.com/me/app/releases/download/v1.0.0/app-release.apk"},
         {"id":2,"name":"SHA256SUMS.txt","size":90,"download_count":1,
          "browser_download_url":"https://evil.example/x"}]}
    ]"""

    @Test
    fun parsesReleasesAndAssets() {
        val releases = parseGitHubReleases(json)
        assertEquals(2, releases.size)
        assertEquals("v1.1.0", releases[0].title)
        assertEquals("Versão 1.0", releases[1].title)
        assertEquals(Instant.parse("2026-10-18T10:00:00Z"), releases[1].publishedAt)
        val (apk, sums) = releases[1].assets
        assertTrue(apk.isApk)
        assertEquals("a".repeat(64), apk.digestSha256)
        assertTrue(sums.isChecksum)
        assertEquals(1, releases[1].apkAssets.size)
        assertNull("URL fora do github.com é descartada", sums.browserDownloadUrl)
    }

    @Test
    fun latestIgnoresPrereleaseAndDraft() {
        assertEquals(9L, latestReleaseId(parseGitHubReleases(json)))
        assertNull(latestReleaseId(emptyList()))
    }

    @Test
    fun rejectsInvalidPayload() {
        assertThrows(Exception::class.java) { parseGitHubReleases("""[{"id":0,"tag_name":"v1"}]""") }
        assertThrows(Exception::class.java) { parseGitHubReleases("""[{"id":1}]""") }
    }

    @Test
    fun formatsSizes() {
        assertEquals("512 B", formatByteSize(512))
        assertEquals("5,0 MB", formatByteSize(5_242_880))
    }

    @Test
    fun encodesRepositoryPath() {
        val repo = GitHubRepository(1, "my app", "me/my app", "me", false, null, null, 0)
        assertEquals("/repos/me/my%20app/releases?per_page=30", GitHubReleasePager.firstPagePath(repo))
        assertEquals("/repos/me/my%20app/releases/42", GitHubReleasePager.singleReleasePath(repo, 42L))
    }

    @Test
    fun findCachedSingleReleaseReadsSingleOrFirstPageCacheWithoutNetwork() {
        val repo = GitHubRepository(1, "app", "me/app", "me", false, null, null, 0)
        val cache = InMemoryReleaseCacheStore()
        cache.put(
            "me",
            GitHubReleasePager.firstPagePath(repo),
            json,
        )

        val foundFromList = findCachedSingleRelease(cache, "me", repo, 9L)
        assertEquals("Versão 1.0", foundFromList?.title)
        assertNull(findCachedSingleRelease(cache, "me", repo, 999L))

        val singleJson = """{"id":999,"tag_name":"v0.9.0","name":"Antiga em cache","draft":false,"prerelease":false,"assets":[]}"""
        cache.put("me", GitHubReleasePager.singleReleasePath(repo, 999L), singleJson)
        assertEquals("Antiga em cache", findCachedSingleRelease(cache, "me", repo, 999L)?.title)
    }

    private class InMemoryReleaseCacheStore : GitHubCacheStore {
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
            entries[accountLogin to resourceKey] =
                CachedResponse(
                    accountLogin,
                    resourceKey,
                    payload,
                    statusCode,
                    1000L,
                    Long.MAX_VALUE,
                    etag,
                )
            return true
        }

        override fun updateTimestamp(
            accountLogin: String,
            resourceKey: String,
            revalidatedAtMillis: Long,
            ttlMillis: Long,
            etag: String?,
        ): Boolean = true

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
