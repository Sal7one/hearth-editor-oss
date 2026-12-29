package dev.hearth.feature.intake

import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals

class IntakeLocalMediaChoicesTest {
    @Test
    fun photoStaysPhysicallyBeforeVideoAtNormalAndLargeText() {
        assertEquals(
            listOf(IntakeLocalMediaKind.PHOTO, IntakeLocalMediaKind.VIDEO),
            intakeLocalMediaPhysicalOrder,
        )
        assertEquals(IntakeLocalChoiceLayout.TWO_COLUMN, intakeLocalChoiceLayout(1f))
        assertEquals(IntakeLocalChoiceLayout.STACKED, intakeLocalChoiceLayout(1.5f))
        assertEquals(IntakeLocalChoiceLayout.STACKED, intakeLocalChoiceLayout(2f))
        assertEquals(
            IntakeLocalMediaDirections(LayoutDirection.Ltr, LayoutDirection.Ltr),
            intakeLocalMediaDirections(LayoutDirection.Ltr),
        )
        assertEquals(
            IntakeLocalMediaDirections(LayoutDirection.Ltr, LayoutDirection.Rtl),
            intakeLocalMediaDirections(LayoutDirection.Rtl),
        )
    }
}
