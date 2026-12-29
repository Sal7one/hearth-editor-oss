package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class WorkshopShortcutTest {
    // A local editor can supply this without an account, model, or selection-specific tool menu.
    private fun editor(photo: Boolean = false, customize: JsonObjectBuilder.() -> Unit = {}) =
        buildJsonObject {
            putJsonObject("_tools") { put("handoffTarget", "session-7-revision-4") }
            put("nativeReady", true)
            put("busy", false)
            put("previewBusy", false)
            put("pendingReview", false)
            put("hasDraft", false)
            if (!photo) {
                put("playing", false)
                put("durationSeconds", 3724.0)
            }
            customize()
        }

    @Test fun onlyExplicitLocalVerbsAreIntercepted() {
        for (text in listOf("/play", " /Seek 0:05 ", "/EXPORT   720P", "/seek invalid")) {
            assertTrue(WorkshopShortcut.recognizes(text), text)
        }
        for (text in listOf("", "please /play", "/player", "/exported", "/demo", "/brag")) {
            assertFalse(WorkshopShortcut.recognizes(text), text)
            assertNull(WorkshopShortcut.offer(text, false, editor()), text)
        }
    }

    @Test fun playbackAcceptsSecondsAndClockTimesWithoutAProvider() {
        val context = editor()
        val tools = WorkshopToolRegistry(false, context)
        for ((text, seconds, play) in listOf(
            Triple("/play", 0.0, true),
            Triple(" /SeEk   67.5 ", 67.5, false),
            Triple("/play 01:02.25", 62.25, true),
            Triple("/seek 1:02:03.5", 3723.5, false),
        )) {
            val card = assertIs<WorkshopCard.Playback>(WorkshopShortcut.offer(text, false, context))
            assertEquals("session-7-revision-4", card.target)
            assertEquals(seconds, card.seconds)
            assertEquals(play, card.play)
            assertEquals(tools.offer("review_playback", buildJsonObject {
                put("seconds", seconds)
                put("play", play)
            }), card)
        }
    }

    @Test fun malformedAndOutOfRangeTimesNeverOfferPlayback() {
        val context = editor()
        for (time in listOf(
            "-1", "+2", "NaN", "Infinity", "1e2", ".5", "3.", "2s", "1.2:03", "01:02.5:03",
            "1:", ":23", "1::2", "1:2:3:4", "1:60", "0:60:00", "1:02:60.1", "00: 03",
            "1:02:04", "3724", "3724.01", "0 /export", "9".repeat(320),
        )) {
            assertNull(WorkshopShortcut.offer("/seek $time", false, context), time)
        }
    }

    @Test fun exportAliasesOfferTheSameReviewAsMcpWithoutProviderConfiguration() {
        val photos = mapOf("" to "png", "JPEG" to "jpg", "jpg" to "jpg", "PSD" to "psd", "webp" to "webp")
        val videos = mapOf(
            "" to "original", "MP4" to "original", "720P" to "share", "1080p" to "full_hd",
            "compact" to "compact", "master" to "master", "gif" to "gif", "audio" to "audio",
            "hevc" to "format_hevc", "FLAC" to "format_flac", "format_aiff" to "format_aiff",
        )
        for ((photo, formats) in listOf(true to photos, false to videos)) {
            val context = editor(photo)
            val tools = WorkshopToolRegistry(photo, context)
            for ((input, expected) in formats) {
                val card = assertIs<WorkshopCard.Export>(WorkshopShortcut.offer("/export $input", photo, context))
                assertEquals(expected, card.format)
                assertEquals(photo, card.photo)
                assertEquals("session-7-revision-4", card.target)
                assertEquals(tools.offer("prepare_export", buildJsonObject { put("format", expected) }), card)
            }
        }
    }

    @Test fun wrongEditorUnknownFormatsAndPathsAreRefused() {
        for (text in listOf("/play", "/seek 1", "/export 1080p", "/export mp4", "/export png /tmp/out")) {
            assertNull(WorkshopShortcut.offer(text, true, editor(photo = true)), text)
        }
        for (text in listOf("/export jpeg", "/export pcraft", "/export mov", "/export mp4 /tmp/out")) {
            assertNull(WorkshopShortcut.offer(text, false, editor()), text)
        }
    }

    @Test fun commandsCannotBypassSessionReadinessOrAnOutstandingDraft() {
        for (context in listOf(
            editor { putJsonObject("_tools") {} },
            editor { putJsonObject("_tools") { put("handoffTarget", "") } },
            editor { put("nativeReady", false) },
            editor { put("busy", true) },
            editor { put("previewBusy", true) },
            editor { put("pendingReview", true) },
            editor { put("hasDraft", true) },
            editor { put("playing", true) },
        )) {
            for (text in listOf("/play", "/seek 1", "/export 720p")) {
                assertNull(WorkshopShortcut.offer(text, false, context), text)
            }
        }
        val draft = editor(photo = true) { put("hasDraft", true) }
        assertNull(WorkshopShortcut.offer("/export jpg", true, draft))
    }

    @Test fun offlinePromptsNeverInterceptConfiguredProviders() {
        for (text in listOf("Play from the start", "Export as PNG", "Move effect 2 to 1", "Apply Neon glitch")) {
            assertTrue(WorkshopShortcut.natural(text), text)
            assertFalse(WorkshopShortcut.recognizes(text), text)
        }
        for (text in listOf("Do not play it", "Don't export", "I want to learn about effects", "/play", "/edit red")) {
            assertFalse(WorkshopShortcut.natural(text), text)
        }
        assertFalse(WorkshopShortcut.naturalEdit("Play from start"))
        assertTrue(WorkshopShortcut.naturalEdit("Speed up gradually and play it"))
    }

    @Test fun offlineTransportAndDeliveryUseExactMcpCards() {
        for ((text, legacy) in mapOf(
            "Play" to "/play",
            "Could you please play it from the beginning?" to "/play",
            "Play from 1 second." to "/play 1",
            "Seek to 2.25s" to "/seek 2.25",
            "Jump to 01:02.5" to "/seek 62.5",
            "Export as MP4" to "/export mp4",
            "Export in 1080p" to "/export 1080p",
            "Export it as a 720p MP4" to "/export 720p",
            "Please save this as HEVC!" to "/export hevc",
        )) {
            val expected = assertNotNull(WorkshopShortcut.offer(legacy, false, editor()))
            assertEquals(expected, WorkshopShortcut.offer(text, false, editor()), text)
        }
        for (format in listOf("PNG", "JPEG")) {
            val expected = assertNotNull(WorkshopShortcut.offer("/export $format", true, editor(true)))
            assertEquals(expected, WorkshopShortcut.offer("Export as $format", true, editor(true)))
        }
        for (text in listOf("Play from 3724", "Go", "Export to /tmp", "Play from 1:61", "Seek to -2",
            "Play this and export it", "Play from 1 and do nothing else", "Save as PSD")) {
            assertNull(WorkshopShortcut.offer(text, false, editor()), text)
        }
    }

    private fun live(photo: Boolean = false, duplicate: Boolean = false) = editor(photo) {
        putJsonObject("_tools") {
            put("target", "selected-picture")
            put("handoffTarget", "session-7-revision-4")
            put("curveEligible", true)
            putJsonArray("effects") {
                add(JsonNull)
                addJsonObject { put("kind", "edge_glow"); put("label", "Edge glow") }
                addJsonObject { put("kind", "rgb_split"); put("label", "RGB split") }
                addJsonObject { put("kind", "posterize"); put("label", if (duplicate) "RGB split" else "Posterize") }
            }
            putJsonArray("choices") {
                addJsonObject {
                    put("id", "preset.1")
                    put("label", if (photo) "Black and white" else "Neon glitch · Edge glow + RGB split")
                    put("group", "stacks")
                    put("family", "stack")
                }
            }
        }
    }

    @Test fun plainEnglishEditsAndDeliveryAreValidatedAsAUnit() {
        val video = live()
        val photo = live(photo = true)
        val prompt = "Apply Neon glitch and export at 720p"
        val cards = WorkshopShortcut.offers(prompt, false, video)
        assertEquals(listOf(
            WorkshopShortcut.offer("/edit Neon glitch", false, video),
            WorkshopShortcut.offer("/export 720p", false, video),
        ), cards)
        assertIs<WorkshopCard.Native>(cards.first())
        assertIs<WorkshopCard.Export>(cards.last())
        assertNull(WorkshopShortcut.offer(prompt, false, video))
        assertEquals(2, WorkshopShortcut.offers("Apply Black and white, then export as JPEG", true, photo).size)
        for (text in listOf("Apply Neon then play", "Apply Neon glitch and export as JPEG",
            "Apply Neon glitch and play from 3724s", "Apply Neon glitch, then play and export it")) {
            assertTrue(WorkshopShortcut.offers(text, false, video).isEmpty(), text)
        }
    }

    @Test fun englishRampsUseLiveEligibilityAndKeepTheRequestedPlayback() {
        val video = live()
        val prompts = mapOf(
            "Speed up gradually" to "slow_fast",
            "Add a continuous speed ramp" to "slow_fast",
            "Apply a fast-to-slow ramp" to "fast_slow",
            "Add a pulse ramp" to "pulse",
            "Add a slow-to-fast-to-slow ramp" to "pulse",
            "Add a fast to slow to fast ramp" to "dip",
            "Add a dip speed ramp" to "dip",
        )
        for ((text, curve) in prompts) {
            val card = assertIs<WorkshopCard.TimelineOp>(WorkshopShortcut.offer(text, false, video))
            assertEquals(curve, card.curve)
            assertEquals(75, card.strength)
            assertNull(WorkshopShortcut.offer(text, false, editor()))
            assertNull(WorkshopShortcut.offer(text, true, live(photo = true)))
        }
        val chain = WorkshopShortcut.offers("Add a continuous slow-to-fast speed ramp at 35% strength and play it", false, video)
        assertEquals(35, assertIs<WorkshopCard.TimelineOp>(chain.first()).strength)
        assertEquals(WorkshopShortcut.offer("/play", false, video), chain.last())
        for (strength in listOf("-80", "0", "96", "120")) {
            assertNull(WorkshopShortcut.offer("Add a slow to fast ramp at $strength%", false, video))
        }
    }

    @Test fun reorderUsesVisiblePositionsAndRejectsAmbiguity() {
        val video = live()
        for (text in listOf("Move effect 2 to 1", "Move effect 2 to position 1", "Move the second effect up",
            "Put RGB split above Edge glow", "Move RGB split to the top")) {
            val card = assertIs<WorkshopCard.TimelineOp>(WorkshopShortcut.offer(text, false, video))
            assertEquals(2, card.from)
            assertEquals(1, card.to)
            assertEquals("rgb_split", card.fromEffect)
        }
        val card = assertIs<WorkshopCard.TimelineOp>(
            WorkshopShortcut.offer("Move Edge glow before Posterize", false, video))
        assertEquals(1, card.from)
        assertEquals(2, card.to)
        for (text in listOf("Move effect 1 up", "Move effect 4 to the top", "Move effect 2 to 2",
            "Move Edge glow before RGB split", "Move RGB split to the bottom and delete it")) {
            assertNull(WorkshopShortcut.offer(text, false, video), text)
        }
        assertNull(WorkshopShortcut.offer("Move RGB split to the top", false, live(duplicate = true)))
    }
}
