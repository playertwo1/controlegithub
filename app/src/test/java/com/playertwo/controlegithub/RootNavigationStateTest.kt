package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootNavigationStateTest {
    private val activeSession =
        GitHubSession(
            GitHubUser("playertwo1", "https://github.com/playertwo1"),
            SessionCredentials("fixture-token"),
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
    fun rootBackDisablesHandlerForSignedInUserOnHomeWithoutOverlaysOrMarkdownStack() {
        assertEquals(
            RootBackAction.NONE,
            resolveRootBackAction(
                started = true,
                appearanceOpen = false,
                hasDemoSelection = false,
                page = 0,
                hasMarkdownRoutes = false,
                hasActiveSession = true,
            ),
        )
    }

    @Test
    fun rootBackReturnsToHomeTabFromSecondaryTabsWhenMarkdownStackIsEmpty() {
        listOf(1, 2, 3).forEach { tab ->
            assertEquals(
                RootBackAction.RETURN_TO_HOME_TAB,
                resolveRootBackAction(
                    started = true,
                    appearanceOpen = false,
                    hasDemoSelection = false,
                    page = tab,
                    hasMarkdownRoutes = false,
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
                    hasMarkdownRoutes = false,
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
                hasMarkdownRoutes = false,
                hasActiveSession = false,
            ),
        )
    }

    @Test
    fun rootBackPrioritizesAppearanceThenMarkdownStackThenDemoSelection() {
        assertEquals(
            RootBackAction.CLOSE_APPEARANCE,
            resolveRootBackAction(
                started = true,
                appearanceOpen = true,
                hasDemoSelection = true,
                page = 2,
                hasMarkdownRoutes = true,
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
                hasMarkdownRoutes = true,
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
                hasMarkdownRoutes = false,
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
                hasMarkdownRoutes = false,
                hasActiveSession = false,
            ),
        )
    }
}
