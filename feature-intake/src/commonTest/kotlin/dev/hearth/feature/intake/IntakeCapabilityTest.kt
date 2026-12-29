package dev.hearth.feature.intake

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IntakeCapabilityTest {
    private val resolved =
        LinkIntakeState(
            url = "https://example.org/watch?id=1",
            providerAvailable = true,
            media = IntakeMedia("Fixture"),
            resolvedUrl = "https://example.org/watch?id=1",
            formats = listOf(IntakeFormat("combined", "MP4", "H.264 + AAC")),
            selectedFormatId = "combined",
        )

    @Test
    fun unavailableProviderCannotResolveOrDownloadRetainedMetadata() {
        val state = resolved.copy(providerAvailable = false)
        assertFalse(state.canResolve)
        assertFalse(state.canDownload)
        assertTrue(resolved.canDownload)
    }

    @Test
    fun changingMediaModeRequiresAMatchingFormat() {
        assertFalse(resolved.copy(mode = IntakeMode.AUDIO).canDownload)
        assertFalse(resolved.copy(selectedFormatId = "stale").canDownload)
    }

    @Test
    fun unresolvedFailedAndBusyInputsCannotStartAJob() {
        assertFalse(resolved.copy(media = null).canDownload)
        assertFalse(resolved.copy(error = "Provider failure").canDownload)
        assertFalse(resolved.copy(resolving = true).canDownload)
        assertFalse(resolved.copy(url = "").canDownload)
    }

    @Test
    fun changingUrlHidesStaleProviderMetadataAndPreventsDownload() {
        val edited = resolved.copy(url = "https://example.org/watch?id=2")
        assertFalse(edited.hasCurrentMetadata)
        assertFalse(edited.canDownload)
        assertTrue(edited.canResolve)
        assertFalse(resolved.copy(resolvedUrl = null).canDownload)
    }

    @Test
    fun resolverOnlyAcceptsCompleteWebInput() {
        listOf(
                "file:///tmp/video.mp4",
                "https://",
                "https://bad host/video",
                "https://exam\nple.org",
            )
            .forEach {
                assertFalse(resolved.copy(url = it).canResolve, it)
            }
        assertTrue(resolved.copy(url = "https://example.org/watch").canResolve)
    }
}
