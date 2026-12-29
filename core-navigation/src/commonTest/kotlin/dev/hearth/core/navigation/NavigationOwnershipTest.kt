package dev.hearth.core.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class NavigationOwnershipTest {
    @Test
    fun notificationJobFocusChangesReplaceOnlyTheJobFrameAndPreserveItsOrigin() {
        val origin = Destination(Screen.VIDEO, "video-a", clipId = "clip-1")
        val first = Destination(Screen.JOBS, jobId = "export-a")
        val second = Destination(Screen.JOBS, jobId = "export-b")
        val state = NavigationState().root(Screen.LIBRARY).open(origin).open(first).open(second)

        assertEquals(
            listOf(Destination(Screen.HOME), Destination(Screen.LIBRARY), origin, second),
            state.stack,
        )
        assertEquals(origin, state.back().current)
        assertEquals(Screen.LIBRARY, state.back().back().current.screen)
        assertEquals(state, NavigationState.restore(state.encode()))
        assertEquals(state, state.open(second))
    }

    @Test
    fun aNewNotificationOverAnotherScreenReturnsToThatExactScreen() {
        val first = Destination(Screen.JOBS, jobId = "first")
        val second = Destination(Screen.JOBS, jobId = "second")
        val state =
            NavigationState()
                .open(Destination(Screen.PHOTO, "photo-a"))
                .open(first)
                .open(Destination(Screen.SETTINGS))
                .open(second)

        assertEquals(
            listOf(
                Destination(Screen.HOME),
                Destination(Screen.PHOTO, "photo-a"),
                first,
                Destination(Screen.SETTINGS),
                second,
            ),
            state.stack,
        )
        assertEquals(Destination(Screen.SETTINGS), state.back().current)
        assertEquals(state, NavigationState.restore(state.encode()))
    }

    @Test
    fun documentDestinationsCannotCarryJobIntakeOrWorkflowIdentity() {
        val panels =
            listOf(
                Screen.PHOTO,
                Screen.PHOTO_CROP,
                Screen.PHOTO_LAYERS,
                Screen.PHOTO_EXPORT,
                Screen.PHOTO_TO_VIDEO,
                Screen.VIDEO,
                Screen.AUDIO_SELECTED,
                Screen.OVERLAY_SELECTED,
                Screen.TEXT_SELECTED,
                Screen.ADD_MEDIA,
                Screen.VIDEO_CLIP_AUDIO,
                Screen.EXPORT,
            )
        for (panel in panels) {
            assertFailsWith<IllegalArgumentException> {
                Destination(panel, projectId = "a", jobId = "foreign-job")
            }
            assertFailsWith<IllegalArgumentException> {
                Destination(panel, projectId = "a", intakeId = "foreign-intake")
            }
            assertFailsWith<IllegalArgumentException> {
                Destination(panel, projectId = "a", workflowId = "foreign-workflow")
            }
        }
        assertEquals(
            NavigationState(),
            NavigationState.restore(
                """{"stack":[{"screen":"HOME"},{"screen":"PHOTO","projectId":"a","jobId":"foreign-job"}]}"""
            ),
        )
    }

    @Test
    fun intakeAndFocusedJobsRetainOnlyTheirOwnRecordIdentity() {
        assertEquals(
            Destination(Screen.LINK_INTAKE, intakeId = "intake-a"),
            NavigationState().open(Destination(Screen.LINK_INTAKE, intakeId = "intake-a")).current,
        )
        assertEquals(
            Destination(Screen.JOBS, jobId = "job-a"),
            NavigationState().open(Destination(Screen.JOBS, jobId = "job-a")).current,
        )
        for (foreign in
            listOf(
                { Destination(Screen.LINK_INTAKE, projectId = "photo-a") },
                { Destination(Screen.LINK_INTAKE, jobId = "job-a") },
                { Destination(Screen.LINK_INTAKE, workflowId = "workflow-a") },
            )) {
            assertFailsWith<IllegalArgumentException> { foreign() }
        }
    }

    @Test
    fun sharedAndNestedUrlsRejectMalformedUtf8WithoutChangingValidSignedBytes() {
        val malformed =
            listOf(
                "https://host/path%C0%AF",
                "https://host/path%ED%A0%80",
                "https://host/path%F4%90%80%80",
                "https://host/path%80",
                "https://host/path%C2%85",
            )
        for (url in malformed) {
            assertIs<DeepLinkResult.Rejected>(DeepLinkParser.sharedUrl(url), url)
            val encoded =
                url.encodeToByteArray().joinToString("") { byte ->
                    val unsigned = byte.toInt() and 0xff
                    if (unsigned in 0x30..0x39 || unsigned in 0x41..0x5a || unsigned in 0x61..0x7a)
                        unsigned.toChar().toString()
                    else "%" + unsigned.toString(16).uppercase().padStart(2, '0')
                }
            assertIs<DeepLinkResult.Rejected>(DeepLinkParser.parse("hearth://intake?url=$encoded"))
        }
        val signed = "https://host/path?token=a%2Bb%2Fz%3D&name=%D8%B3"
        assertEquals(
            signed,
            assertIs<DeepLinkResult.Accepted>(DeepLinkParser.sharedUrl(signed)).link.intakeUrl,
        )
    }
}
