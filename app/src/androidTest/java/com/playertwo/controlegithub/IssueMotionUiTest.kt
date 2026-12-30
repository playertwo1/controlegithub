package com.playertwo.controlegithub

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private fun issue(number: Int) =
    GitHubIssue(
        repository = "conta-exemplo/app",
        number = number,
        title = "Issue $number",
        state = GitHubIssueState.OPEN,
        author = "conta-exemplo",
        assignees = emptyList(),
        labels = emptyList(),
        updatedAt = null,
    )

private fun ComposeContentTestRule.top(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

private class Board(
    private val compose: ComposeContentTestRule,
) {
    private var isMoved by mutableStateOf(false)

    fun show() =
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                Row {
                    val target = listOf(issue(3))
                    val columns =
                        if (isMoved) {
                            listOf(listOf(issue(2)), listOf(issue(1)) + target)
                        } else {
                            listOf(listOf(issue(1), issue(2)), target)
                        }
                    columns.forEachIndexed { index, issues ->
                        KanbanColumnCard(
                            column = KanbanColumn.entries[index],
                            issues = issues,
                            showEmptyState = true,
                            onOpenIssue = {},
                            onMoveIssue = {},
                            modifier = Modifier.width(180.dp).height(500.dp),
                        )
                    }
                }
            }
        }

    fun move() = compose.runOnIdle { isMoved = true }
}

class IssueMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(1f))

    @Test
    fun targetColumnOpensSpaceForTheMovedCard() {
        val board = Board(compose)
        board.show()
        compose.waitForIdle()
        val before = compose.top("kanban_card_3")
        val second = compose.top("kanban_card_2")
        compose.mainClock.autoAdvance = false
        board.move()
        repeat(6) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithTag("kanban_card_1").assertExists()
        val opening = compose.top("kanban_card_3")
        val closing = compose.top("kanban_card_2")
        compose.mainClock.advanceTimeBy(1_500)
        val open = compose.top("kanban_card_3")
        assertTrue("$opening entre $before e $open", opening > before && opening < open)
        assertTrue("$closing entre $second e $before", closing < second && closing > before)
        assertEquals(before, compose.top("kanban_card_1"), 1f)
        assertEquals("a coluna de origem fecha o espaço", before, compose.top("kanban_card_2"), 1f)
    }

    @Test
    fun onlyTheSentCommentOpensItsOwnSpace() {
        var isSent by mutableStateOf(false)
        compose.setContent {
            Column {
                ArrivingItem(isNew = false) { Text("Antigo", Modifier.height(50.dp).testTag("old")) }
                if (isSent) {
                    ArrivingItem(isNew = true) { Text("Novo", Modifier.fillMaxWidth().height(80.dp).testTag("new")) }
                }
                Text("Campo", Modifier.testTag("field"))
            }
        }
        compose.waitForIdle()
        val before = compose.top("field")
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { isSent = true }
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        val opening = compose.top("field")
        compose.mainClock.advanceTimeBy(1_000)
        val open = compose.top("field")
        assertTrue("$opening entre $before e $open", opening > before && opening < open)
        compose.onNodeWithTag("new").assertExists()
    }

    @Test
    fun fullColumnAtTheTopShowsTheCardThatArrivesBeforeTheFirst() {
        var issues by mutableStateOf((2..12).map(::issue))
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                KanbanColumnCard(
                    column = KanbanColumn.entries[1],
                    issues = issues,
                    showEmptyState = true,
                    onOpenIssue = {},
                    onMoveIssue = {},
                    modifier = Modifier.width(180.dp).height(320.dp),
                    movedIssue = issue(1).identity,
                )
            }
        }
        compose.waitForIdle()
        val first = compose.top("kanban_card_2")
        compose.onNodeWithTag("kanban_card_12").assertDoesNotExist()
        compose.runOnIdle { issues = listOf(issue(1)) + issues }
        compose.waitForIdle()
        compose.onNodeWithTag("kanban_card_1").assertIsDisplayed()
        assertEquals(first, compose.top("kanban_card_1"), 1f)
    }

    @Test
    fun newReactionCountGrowsIntoPlaceAndTheOldOneIsNotRead() {
        var count by mutableIntStateOf(1)
        compose.setContent {
            Box(Modifier.background(Color.White).testTag("reaction")) {
                PoppingContent(count) {
                    val color = if (it == 1) Color.White else Color.Red
                    Box(Modifier.size(60.dp).background(color)) { Text("$it", color = Color.Transparent) }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false

        fun reddish(): Int {
            val pixels = compose.onNodeWithTag("reaction").captureToImage().toPixelMap()
            return (0 until pixels.width).sumOf { x ->
                (0 until pixels.height).count { y -> pixels[x, y].let { it.red - it.green > 0.05f } }
            }
        }
        compose.runOnIdle { count = 2 }
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithText("2").assertExists()
        compose.onNodeWithText("1").assertDoesNotExist()
        val growing = reddish()
        compose.mainClock.advanceTimeBy(1_500)
        val settled = reddish()
        assertTrue("$growing de $settled", growing in 1 until settled)
    }
}

class IssueWithoutMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(0f))

    @Test
    fun movedCardGoesStraightToItsPlace() {
        val board = Board(compose)
        board.show()
        compose.waitForIdle()
        val before = compose.top("kanban_card_3")
        compose.mainClock.autoAdvance = false
        board.move()
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        val moved = compose.top("kanban_card_3")
        assertTrue(moved > before)
        assertEquals(before, compose.top("kanban_card_1"), 1f)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(moved, compose.top("kanban_card_3"), 0f)
    }
}
