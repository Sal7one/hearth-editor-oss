package com.sal7one.heartheditor

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CraftSvgExportTest {
    @get:Rule val temp = TemporaryFolder()
    private val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="32" height="32"><title>رسم 🖊</title><circle cx="16" cy="16" r="8"/></svg>"""

    @Test
    fun reviewedVectorWinsOverPreviousSmartLayerAndBlankReviewFallsBackToActiveLayer() {
        assertEquals(svg, craftCurrentSvg(svg, "<svg/>"))
        assertEquals(svg, craftCurrentSvg(" ", svg))
        assertThrows(IllegalStateException::class.java) { craftCurrentSvg(null, "") }
    }

    @Test
    fun pickerUsesCleanUnicodeNamesAndDistinctMimeTypesForRasterAndVector() {
        assertEquals("image/svg+xml", craftMime(craftExtension("svg")))
        assertEquals("image/png", craftMime(craftExtension("svg_png")))
        assertEquals("رسم.svg", craftExportName("رسم.SVG.svg", "svg"))
        assertEquals("Hearth export.svg", craftExportName("../.svg", "svg"))
        assertEquals("a b c.png", craftExportName("a/b\\c.svg", "png"))
        val long = craftExportName("图".repeat(66) + "🖊".repeat(99), "svg")
        assertEquals("图".repeat(66) + ".svg", long)
    }

    @Test
    fun shortOrWrongFormatStageIsNotPublished() {
        val size = svg.toByteArray().size.toLong()
        val report = buildJsonObject { put("format", "svg"); put("bytes", size) }
        checkCraftSvgExport("svg", size, report)
        assertThrows(IllegalStateException::class.java) { checkCraftSvgExport("svg", size - 1, report) }
        assertThrows(IllegalStateException::class.java) { checkCraftSvgExport("png", size, report) }
        assertThrows(IllegalStateException::class.java) { checkCraftSvgExport("svg", size, null) }
    }

    @Test
    fun partiallySavedSvgCanBeRetriedAfterReopeningAndPreservesUtf8() {
        val id = UUID.randomUUID().toString()
        val exports = temp.newFolder(id, "exports")
        val staged = File(exports, "${UUID.randomUUID()}.svg").apply { writeText(svg) }
        val record = CraftPublicationRecord(id, staged.name, craftMime("svg"), "رسم.svg", CraftPublicationPhase.READY)
        fun journal() = CraftPublicationJournal(exports) { file, bytes -> file.writeBytes(bytes) }
        journal().prepare(record)
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                journal().publishExport(record, staged, { CraftExportDestination(ByteArrayOutputStream()) { 2L } })
            }
        }
        assertEquals(svg, staged.readText())
        val interrupted = journal().inspect() as CraftPublicationRecovery.Copying
        journal().retryUncertain(interrupted.record)
        val retry = journal().inspect() as CraftPublicationRecovery.Ready
        assertEquals(record, retry.record)
        val saved = ByteArrayOutputStream()
        runBlocking {
            journal().publishExport(retry.record, retry.stagedFile, { CraftExportDestination(saved) { saved.size().toLong() } })
        }
        assertArrayEquals(svg.toByteArray(), saved.toByteArray())
        assertFalse(staged.exists())
        assertEquals(CraftPublicationRecovery.None, journal().inspect())
    }

    @Test
    fun overlayIndexFailureKeepsAllPreviousFilesUntilNewEntryCommits() = runBlocking {
        val dir = temp.newFolder("overlays")
        val store = CraftSvgOverlayStore(dir)
        val oldest = store.save("Logo", svg, 1)
        repeat(31) { store.save("More $it", svg, 1) }
        val before = dir.list()!!.toSet()
        val failing = CraftSvgOverlayStore(dir) { target, bytes ->
            if (target.name == "index.json") throw IOException("disk full")
            target.writeBytes(bytes)
        }
        assertThrows(IOException::class.java) { runBlocking { failing.save("Lost", svg, 1) } }
        assertEquals(before, dir.list()!!.toSet())
        assertEquals("Logo" to svg, CraftSvgOverlayStore(dir).readSvg(oldest.id))
        val latest = store.save("Latest", svg, 1)
        assertEquals(32, CraftSvgOverlayStore(dir).list().size)
        assertEquals("Latest" to svg, CraftSvgOverlayStore(dir).readSvg(latest.id))
        assertFalse(File(oldest.path).exists())
    }
}
