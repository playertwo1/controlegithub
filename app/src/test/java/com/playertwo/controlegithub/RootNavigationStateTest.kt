package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootNavigationStateTest {
    private val activeSession =
        GitHubSession(
            GitHubUser("playertwo1", "https://github.com/playertwo1"),
            SessionCredentials("fixture-token"),
        )

    private val sampleRepo =
        GitHubRepository(
            id = 1L,
            name = "controlegithub",
            fullName = "playertwo1/controlegithub",
            owner = "playertwo1",
            isPrivate = false,
            description = "Client",
            language = "Kotlin",
            stars = 5,
        )

    @Test
    fun shouldAutoEnterDashboardOnlyWhenSessionIsActiveAndNotRestoring() {
        assertTrue(shouldAutoEnterDashboard(activeSession, sessionRestoring = false))
        assertFalse(shouldAutoEnterDashboard(activeSession, sessionRestoring = true))
        assertFalse(shouldAutoEnterDashboard(null, sessionRestoring = false))
        assertFalse(shouldAutoEnterDashboard(null, sessionRestoring = true))
    }

    @Test
    fun shouldResetToWelcomeOnlyWhenActiveSessionTransitionsToNullOutsideRestore() {
        assertTrue(
            shouldResetToWelcomeOnSessionChange(
                hadActiveSession = true,
                session = null,
                sessionRestoring = false,
            ),
        )
        assertFalse(
            shouldResetToWelcomeOnSessionChange(
                hadActiveSession = true,
                session = null,
                sessionRestoring = true,
            ),
        )
        assertFalse(
            shouldResetToWelcomeOnSessionChange(
                hadActiveSession = false,
                session = null,
                sessionRestoring = false,
            ),
        )
        assertFalse(
            shouldResetToWelcomeOnSessionChange(
                hadActiveSession = true,
                session = activeSession,
                sessionRestoring = false,
            ),
        )
    }

    @Test
    fun rootBackDisablesHandlerForSignedInUserOnHomeWithoutOverlaysOrRouteStack() {
        assertEquals(
            RootBackAction.NONE,
            resolveRootBackAction(
                started = true,
                appearanceOpen = false,
                hasDemoSelection = false,
                page = 0,
                hasRoutes = false,
                hasActiveSession = true,
            ),
        )
    }

    @Test
    fun rootBackReturnsToHomeTabFromSecondaryTabsWhenRouteStackIsEmpty() {
        listOf(1, 2, 3).forEach { tab ->
            assertEquals(
                RootBackAction.RETURN_TO_HOME_TAB,
                resolveRootBackAction(
                    started = true,
                    appearanceOpen = false,
                    hasDemoSelection = false,
                    page = tab,
                    hasRoutes = false,
                    hasActiveSession = true,
                ),
            )
            assertEquals(
                RootBackAction.RETURN_TO_HOME_TAB,
                resolveRootBackAction(
                    started = true,
                    appearanceOpen = false,
                    hasDemoSelection = false,
                    page = tab,
                    hasRoutes = false,
                    hasActiveSession = false,
                ),
            )
        }
    }

    @Test
    fun rootBackExitsDemoModeToWelcomeFromHomeTab() {
        assertEquals(
            RootBackAction.EXIT_DEMO_TO_WELCOME,
            resolveRootBackAction(
                started = true,
                appearanceOpen = false,
                hasDemoSelection = false,
                page = 0,
                hasRoutes = false,
                hasActiveSession = false,
            ),
        )
    }

    @Test
    fun rootBackPrioritizesAppearanceThenRouteStackThenDemoSelection() {
        assertEquals(
            RootBackAction.CLOSE_APPEARANCE,
            resolveRootBackAction(
                started = true,
                appearanceOpen = true,
                hasDemoSelection = true,
                page = 2,
                hasRoutes = true,
                hasActiveSession = true,
            ),
        )
        assertEquals(
            RootBackAction.NONE,
            resolveRootBackAction(
                started = true,
                appearanceOpen = false,
                hasDemoSelection = false,
                page = 2,
                hasRoutes = true,
                hasActiveSession = true,
            ),
        )
        assertEquals(
            RootBackAction.CLEAR_DEMO_SELECTION,
            resolveRootBackAction(
                started = true,
                appearanceOpen = false,
                hasDemoSelection = true,
                page = 0,
                hasRoutes = false,
                hasActiveSession = false,
            ),
        )
        assertEquals(
            RootBackAction.NONE,
            resolveRootBackAction(
                started = false,
                appearanceOpen = false,
                hasDemoSelection = false,
                page = 0,
                hasRoutes = false,
                hasActiveSession = false,
            ),
        )
    }

    @Test
    fun floatingBottomBarHidesWhenRouteStackNonEmptyOrOverlayActive() {
        assertTrue(
            shouldShowFloatingBottomBar(
                started = true,
                appearanceOpen = false,
                hasRoutes = false,
                keyboardOpen = false,
            ),
        )
        assertFalse(
            shouldShowFloatingBottomBar(
                started = true,
                appearanceOpen = false,
                hasRoutes = true,
                keyboardOpen = false,
            ),
        )
        assertFalse(
            shouldShowFloatingBottomBar(
                started = true,
                appearanceOpen = true,
                hasRoutes = false,
                keyboardOpen = false,
            ),
        )
        assertFalse(
            shouldShowFloatingBottomBar(
                started = false,
                appearanceOpen = false,
                hasRoutes = false,
                keyboardOpen = false,
            ),
        )
        assertFalse(
            shouldShowFloatingBottomBar(
                started = true,
                appearanceOpen = false,
                hasRoutes = false,
                keyboardOpen = true,
            ),
        )
    }

    @Test
    fun routeStackPushPopAndReplaceTopBehaveDeterministically() {
        val repoRoute = AppRoute.RepositoryDetail(sampleRepo)
        val workRoute = AppRoute.RepositoryWork(sampleRepo)
        val createIssueRoute = AppRoute.RepositoryCreateIssue(sampleRepo.fullName)

        val pushed = pushAppRoute(pushAppRoute(emptyList(), repoRoute), workRoute)
        assertEquals(listOf(repoRoute, workRoute), pushed)

        val replaced = replaceTopAppRoute(pushed, createIssueRoute)
        assertEquals(listOf(repoRoute, createIssueRoute), replaced)

        val popped = popAppRoute(replaced)
        assertEquals(listOf(repoRoute), popped)
        assertEquals(emptyList<AppRoute>(), popAppRoute(popped))
        assertEquals(emptyList<AppRoute>(), popAppRoute(emptyList()))
    }

    @Test
    fun appendMarkdownAppRouteEnforcesDepthLimitAndReusesExistingDestination() {
        var stack = emptyList<AppRoute>()
        repeat(MAX_GITHUB_MARKDOWN_ROUTE_DEPTH) { index ->
            val updated =
                appendMarkdownAppRoute(
                    stack,
                    GitHubMarkdownDestination.Repository("owner", "repo-$index"),
                )
            assertTrue("Expected append to succeed at depth $index", updated != null)
            stack = updated!!
        }
        assertEquals(MAX_GITHUB_MARKDOWN_ROUTE_DEPTH, stack.size)
        assertNull(
            appendMarkdownAppRoute(
                stack,
                GitHubMarkdownDestination.Repository("owner", "overflow"),
            ),
        )
        val reused =
            appendMarkdownAppRoute(
                stack,
                GitHubMarkdownDestination.Repository("owner", "repo-2"),
            )
        assertEquals(3, reused?.size)
    }

    @Test
    fun sessionChangeClearsRoutesOnLoginChangeTokenChangeOrLogout() {
        assertFalse(
            shouldClearRoutesOnSessionChange(
                previousLogin = "alice",
                previousToken = "token-1",
                currentLogin = "alice",
                currentToken = "token-1",
            ),
        )
        assertTrue(
            shouldClearRoutesOnSessionChange(
                previousLogin = "alice",
                previousToken = "token-1",
                currentLogin = "bob",
                currentToken = "token-1",
            ),
        )
        assertTrue(
            shouldClearRoutesOnSessionChange(
                previousLogin = "alice",
                previousToken = "token-1",
                currentLogin = "alice",
                currentToken = "token-2",
            ),
        )
        assertTrue(
            shouldClearRoutesOnSessionChange(
                previousLogin = "alice",
                previousToken = "token-1",
                currentLogin = null,
                currentToken = null,
            ),
        )
    }
}
