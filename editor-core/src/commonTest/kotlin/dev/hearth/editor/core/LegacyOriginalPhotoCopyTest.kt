package dev.hearth.editor.core

import kotlin.test.*

class LegacyOriginalPhotoCopyTest {
    private val photo = EditorProject(id = "p", title = "Photo", kind = ProjectKind.PHOTO,
        assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "Photo")))
    private fun check(project: EditorProject = photo, journal: LegacyCompanionPresence = LegacyCompanionPresence.ABSENT) =
        legacyOriginalPhotoCopyEligibility(project, LegacyCompanionPresence.ABSENT, journal, LegacyCompanionPresence.ABSENT)

    @Test fun onlyAnUneditedSinglePhotoCanBeConsideredForOriginalCopy() {
        val eligible = assertIs<LegacyOriginalPhotoCopyEligibility.Eligible>(check())
        assertEquals("assets/original", eligible.relativePath)
        assertIs<LegacyOriginalPhotoCopyEligibility.Blocked>(check(photo.copy(photoEdits = listOf(PhotoEdit(PhotoEditKind.GRAYSCALE)))))
        assertIs<LegacyOriginalPhotoCopyEligibility.Blocked>(check(photo.copy(redoEdits = listOf(PhotoEdit(PhotoEditKind.FLIP_VERTICAL)))))
        assertIs<LegacyOriginalPhotoCopyEligibility.Blocked>(check(journal = LegacyCompanionPresence.UNKNOWN))
        assertIs<LegacyOriginalPhotoCopyEligibility.Blocked>(check(photo.copy(assets = emptyList())))
        assertIs<LegacyOriginalPhotoCopyEligibility.Blocked>(check(photo.copy(assets = listOf(photo.assets.single().copy(relativePath = "outside")))))
    }
}
