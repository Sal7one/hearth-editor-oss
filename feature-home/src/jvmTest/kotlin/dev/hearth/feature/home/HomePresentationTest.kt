package dev.hearth.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.MediaProjectKind
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

class HomePresentationTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun continueProjectIsNotRepeatedInTheBoundedRecentPreview() {
        assertEquals(
            listOf("two", "three", "four", "five"),
            homeRecentProjects(projects).map { it.id },
        )
        assertEquals(emptyList(), homeRecentProjects(projects.take(1)))

        val actions = mutableListOf<HomeAction>()
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(390.dp).height(760.dp)) {
                    HomeScreen(
                        HomeState(projects.take(2)),
                        actions::add,
                        thumbnail = { _, modifier -> Box(modifier) },
                    )
                }
            }
        }
        compose.onNodeWithTag("home.continue").assertHasClickAction()
        compose.onNodeWithTag("project.open.one").assertDoesNotExist()
        compose.onNodeWithTag("home.content").performScrollToNode(hasTestTag("home.all_projects"))
        compose.onNodeWithTag("home.all_projects").assertHasClickAction()
        val allProjectsBounds =
            compose.onNodeWithTag("home.all_projects").getUnclippedBoundsInRoot()
        assertTrue(allProjectsBounds.bottom - allProjectsBounds.top >= 48.dp)
        compose.onNodeWithTag("home.content").performScrollToNode(hasTestTag("project.open.two"))
        compose.onNodeWithTag("project.open.two").assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals(listOf<HomeAction>(HomeAction.Open("two")), actions) }
    }

    @Test
    fun thumbnailDescriptionDoesNotRepeatTheProjectsSpokenCardLabel() {
        val copy = HomeCopy.forLanguage(AppLanguage.EN)
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(390.dp)) {
                    ContinueProjectCard(projects[0], copy, {}, thumbnail = ::namedThumbnail)
                    RecentProjectCard(projects[1], copy, {}, thumbnail = ::namedThumbnail)
                }
            }
        }

        compose.onNodeWithTag("home.continue").assertHasClickAction()
        compose.onNodeWithTag("project.open.two").assertHasClickAction()
        compose
            .onNodeWithTag("home.continue")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        compose
            .onNodeWithTag("project.open.two")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        compose.onAllNodes(hasContentDescription("Thumbnail for one")).assertCountEquals(0)
        compose.onAllNodes(hasContentDescription("Thumbnail for two")).assertCountEquals(0)
    }

    @Test
    fun wordmarkAndHeaderActionsRemainSeparateAtNormalAndLargeText() {
        val scale = androidx.compose.runtime.mutableStateOf(1f)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f, scale.value)) {
                    Box(Modifier.width(390.dp)) {
                        HomeHeader(HomeCopy.forLanguage(AppLanguage.EN), {}, onSearch = {})
                    }
                }
            }
        }

        val wordmark = compose.onNodeWithTag("home.wordmark").getUnclippedBoundsInRoot()
        val search = compose.onNodeWithTag("home.search").getUnclippedBoundsInRoot()
        assertTrue(wordmark.right <= search.left)
        compose.onNodeWithTag("home.search").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithTag("home.settings").assertIsDisplayed().assertHasClickAction()

        compose.runOnIdle { scale.value = 2f }
        val stackedWordmark = compose.onNodeWithTag("home.wordmark").getUnclippedBoundsInRoot()
        val stackedSearch = compose.onNodeWithTag("home.search").getUnclippedBoundsInRoot()
        assertTrue(stackedWordmark.bottom <= stackedSearch.top)
        compose.onNodeWithTag("home.search").assertIsDisplayed()
        compose.onNodeWithTag("home.settings").assertIsDisplayed()
    }

    @androidx.compose.runtime.Composable
    private fun namedThumbnail(id: String, modifier: Modifier) {
        Box(modifier.semantics { contentDescription = "Thumbnail for $id" })
    }

    private val projects =
        listOf("one", "two", "three", "four", "five", "six").map { id ->
            HomeProject(id, "Project $id", MediaProjectKind.PHOTO, "1 edit · saved")
        }
}
