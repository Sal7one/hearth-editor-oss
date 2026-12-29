package dev.hearth.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.ui.HearthButton
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

/** Presentation/SaveableStateHolder coverage, not Android activity or media execution evidence. */
class LibraryInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun selectedFilterRemainsFullyVisibleAt200PercentInAllAppLanguages() {
        val language = mutableStateOf(AppLanguage.EN)
        var selections = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f, 2f),
                    LocalLayoutDirection provides
                        if (language.value == AppLanguage.AR) LayoutDirection.Rtl
                        else LayoutDirection.Ltr,
                ) {
                    Box(Modifier.width(240.dp)) {
                        LibraryFilterBar(
                            LibraryFilter.VIDEOS,
                            HomeCopy.forLanguage(language.value),
                        ) {
                            selections++
                        }
                    }
                }
            }
        }

        AppLanguage.entries.forEach { appLanguage ->
            compose.runOnIdle { language.value = appLanguage }
            val group = compose.onNodeWithTag("library.filters").getUnclippedBoundsInRoot()
            LibraryFilter.entries.forEach { filter ->
                val node = compose.onNodeWithTag("library.filter.${filter.name.lowercase()}")
                node
                    .assertIsDisplayed()
                    .assert(
                        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
                    )
                val bounds = node.getUnclippedBoundsInRoot()
                assertTrue(
                    bounds.left >= group.left && bounds.right <= group.right,
                    "$appLanguage $filter extends beyond the filter group's width: $bounds / $group",
                )
                assertTrue(bounds.top >= group.top && bounds.bottom <= group.bottom)
            }
            compose.onNodeWithTag("library.filter.videos").assertIsSelected()
            compose.onNodeWithTag("library.filter.photos").assertIsNotSelected()
        }
        compose.runOnIdle { assertEquals(0, selections) }
    }

    @Test
    fun projectReturnRestoresFilterQueryAndScrollWithoutOpeningAnotherProject() {
        val route = mutableStateOf("library")
        val opened = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                val savedRoutes = rememberSaveableStateHolder()
                Box(Modifier.width(420.dp).height(720.dp)) {
                    if (route.value == "library") {
                        savedRoutes.SaveableStateProvider("library") {
                            var query by rememberSaveable { mutableStateOf("") }
                            LibraryScreen(
                                HomeState(projects, query = query),
                                { action ->
                                    when (action) {
                                        is HomeAction.Search -> query = action.query
                                        is HomeAction.Open -> {
                                            opened += action.id
                                            route.value = "project"
                                        }
                                        else -> Unit
                                    }
                                },
                                thumbnail = { _, modifier -> Box(modifier) },
                            )
                        }
                    } else {
                        HearthButton("Return to library", { route.value = "library" })
                    }
                }
            }
        }

        compose.onNodeWithTag("library.filter.photos").performClick()
        compose.onNodeWithTag("library.search").performTextInput("Market")
        val target = "project.open.photo-18"
        compose.onNodeWithTag("library.content").performScrollToNode(hasTestTag(target))
        val before = compose.onNodeWithTag(target).getUnclippedBoundsInRoot()
        compose.onNodeWithTag(target).assertIsDisplayed().performClick()
        compose.onNodeWithText("Return to library").performClick()
        compose.onNodeWithTag(target).assertIsDisplayed()
        assertEquals(before, compose.onNodeWithTag(target).getUnclippedBoundsInRoot())
        compose.runOnIdle { assertEquals(listOf("photo-18"), opened) }

        compose.onNodeWithTag("library.content").performScrollToIndex(0)
        compose
            .onNodeWithTag("library.search")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.EditableText,
                    AnnotatedString("Market"),
                )
            )
        compose.onNodeWithTag("library.filter.photos").assertIsSelected()
        compose.onNodeWithTag("library.filter.all").assertIsNotSelected()
        compose.onNodeWithTag("library.result_count").assertTextEquals("20 projects")
    }

    @Test
    fun emptyResultClearResetsOnlyTheFilterAndSearch() {
        val searches = mutableListOf<String>()
        val opened = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                var query by remember { mutableStateOf("") }
                Box(Modifier.width(420.dp).height(720.dp)) {
                    LibraryScreen(
                        HomeState(projects, query = query),
                        { action ->
                            when (action) {
                                is HomeAction.Search -> {
                                    query = action.query
                                    searches += action.query
                                }
                                is HomeAction.Open -> opened += action.id
                                else -> Unit
                            }
                        },
                        thumbnail = { _, modifier -> Box(modifier) },
                    )
                }
            }
        }

        compose.onNodeWithTag("library.filter.videos").performClick()
        compose.onNodeWithTag("library.search").performTextInput("Absent filename")
        compose
            .onNodeWithTag("library.content")
            .performScrollToNode(hasTestTag("library.clear_filters"))
        compose.onNodeWithTag("library.clear_filters").performClick()
        compose.onNodeWithTag("library.content").performScrollToIndex(0)
        compose.onNodeWithTag("library.filter.all").assertIsSelected()
        compose
            .onNodeWithTag("library.search")
            .assert(
                SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(""))
            )
        compose.onNodeWithTag("library.result_count").assertTextEquals("40 projects")
        compose.runOnIdle {
            assertEquals("", searches.last())
            assertEquals(emptyList(), opened)
        }
    }

    @Test
    fun editableProjectActionIsDistinctFromGenericFileBrowsingAndCapabilityGated() {
        val available = mutableStateOf(true)
        val actions = mutableListOf<HomeAction>()
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(420.dp).height(720.dp)) {
                    LibraryScreen(
                        HomeState(emptyList(), editableProjectsAvailable = available.value),
                        actions::add,
                        thumbnail = { _, modifier -> Box(modifier) },
                    )
                }
            }
        }
        compose
            .onNodeWithTag("library.content")
            .performScrollToNode(hasTestTag("library.open_editable_project"))
        compose.onNodeWithTag("library.open_editable_project").performClick()
        compose
            .onNodeWithTag("library.content")
            .performScrollToNode(hasTestTag("library.browse_files"))
        compose.onNodeWithTag("library.browse_files").performClick()
        compose.runOnIdle {
            assertEquals(
                listOf(HomeAction.OpenEditableProject, HomeAction.BrowseFiles),
                actions,
            )
            available.value = false
        }
        compose.onNodeWithTag("library.open_editable_project").assertDoesNotExist()
        compose.onNodeWithTag("library.browse_files").assertExists()
    }

    private val projects =
        (0 until 20).flatMap { index ->
            listOf(
                HomeProject(
                    "photo-$index",
                    "Market photo $index",
                    MediaProjectKind.PHOTO,
                    "1 edit · saved",
                ),
                HomeProject(
                    "video-$index",
                    "Market video $index",
                    MediaProjectKind.VIDEO,
                    "0:10 · saved",
                ),
            )
        }
}
