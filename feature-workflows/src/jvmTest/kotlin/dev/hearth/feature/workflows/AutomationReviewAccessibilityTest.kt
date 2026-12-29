package dev.hearth.feature.workflows

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AnalysisKind
import dev.hearth.core.model.AutomationProposal
import dev.hearth.core.model.ProposalDecision
import dev.hearth.core.model.WorkflowDefinition
import dev.hearth.core.model.WorkflowStep
import dev.hearth.core.ui.LocalHearthReducedMotion
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

class AutomationReviewAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun largeTextKeepsReviewDecisionReachableWithoutRecordingOnKeep() {
        val proposal =
            AutomationProposal(
                id = "proposal-one",
                projectId = "project-one",
                baseRevisionId = "revision-one",
                workflow =
                    WorkflowDefinition(
                        id = "workflow-one",
                        name = "A long saved plan ".repeat(35),
                        steps =
                            listOf(
                                WorkflowStep.Analyze(
                                    "step-one",
                                    AnalysisKind.TYPED_DECISIONS,
                                    "laya",
                                )
                            ),
                    ),
                createdAtEpochMs = 0,
            )
        val actions = mutableListOf<StudioAction>()
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f, 2f),
                    LocalHearthReducedMotion provides true,
                ) {
                    Box(Modifier.width(390.dp).height(700.dp)) {
                        AutomationReviewScreen(listOf(proposal), { actions += it })
                    }
                }
            }
        }

        compose.onNodeWithText("Approve plan").performScrollTo().performClick()
        compose.onNodeWithText("Record approval").assertIsDisplayed()
        compose.onNodeWithText("Keep").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(actions.isEmpty()) }

        compose.onNodeWithText("Approve plan").performScrollTo().performClick()
        compose.onNodeWithText("Record approval").assertIsDisplayed().performClick()
        compose.runOnIdle {
            val expected: StudioAction = StudioAction.Review(proposal.id, ProposalDecision.ACCEPT)
            assertEquals(1, actions.size)
            assertEquals(expected, actions.single())
        }
    }
}
