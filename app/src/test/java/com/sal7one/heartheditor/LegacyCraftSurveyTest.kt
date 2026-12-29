package com.sal7one.heartheditor

import dev.hearth.editor.core.*
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class LegacyCraftSurveyTest {
    private val id = "11111111-1111-1111-1111-111111111111"
    private fun observed(result: LegacyCraftSurvey): LegacyCraftSurvey.Observed {
        assertTrue(result is LegacyCraftSurvey.Observed)
        return result as LegacyCraftSurvey.Observed
    }
    private fun unavailable(result: LegacyCraftSurvey): LegacyCraftSurvey.Unavailable {
        assertTrue(result is LegacyCraftSurvey.Unavailable)
        return result as LegacyCraftSurvey.Unavailable
    }

    @Test fun observesMirrorAndUnreplayedJournalWithoutChangingAnyFiles() {
        val root = Files.createTempDirectory("legacy-survey").toFile()
        try {
            val folder = root.resolve(id).apply { mkdir() }
            val project = EditorProject(id = id, title = "Legacy", kind = ProjectKind.PHOTO,
                photoEdits = listOf(PhotoEdit(PhotoEditKind.GRAYSCALE)))
            val mirror = folder.resolve("project.json").apply { writeText(ProjectCodec.encode(project)) }
            val journal = folder.resolve("document.journal").apply { writeBytes(byteArrayOf(3, 2, 1)) }
            val pending = folder.resolve("project.json.new").apply { writeText("partial") }
            val before = folder.listFiles()!!.associate { it.name to it.readBytes().toList() }
            val result = observed(LegacyCraftSurveyor.inspect(root, id))
            assertEquals(64, result.mirrorSha256.length)
            assertEquals(LegacyCompanionPresence.PRESENT, result.report.journal)
            assertEquals(LegacyCompanionPresence.PRESENT, result.report.interruptedMirror)
            assertTrue(LegacyCraftBlocker.CHECKPOINT_OR_JOURNAL_NOT_RECONCILED in result.report.blockers)
            assertEquals(before, folder.listFiles()!!.associate { it.name to it.readBytes().toList() })
            assertTrue(mirror.exists() && journal.exists() && pending.exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun refusesSymlinkedOrUnsupportedMirrorsWithoutRepair() {
        val root = Files.createTempDirectory("legacy-survey-unsafe").toFile()
        try {
            val folder = root.resolve(id).apply { mkdir() }
            val target = root.resolve("outside").apply { writeText("keep") }
            val mirror = folder.resolve("project.json")
            Files.createSymbolicLink(mirror.toPath(), target.toPath())
            unavailable(LegacyCraftSurveyor.inspect(root, id))
            assertEquals("keep", target.readText())
            Files.delete(mirror.toPath())
            mirror.writeText("{\"schemaVersion\":999}")
            val before = mirror.readBytes()
            unavailable(LegacyCraftSurveyor.inspect(root, id))
            assertArrayEquals(before, mirror.readBytes())
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsOversizeAndWrongIdentityWithoutOpeningAssets() {
        val root = Files.createTempDirectory("legacy-survey-size").toFile()
        try {
            val folder = root.resolve(id).apply { mkdir() }
            val mirror = folder.resolve("project.json")
            mirror.writeBytes(ByteArray(2 * 1024 * 1024 + 1))
            assertEquals(LegacyCraftSurveyIssue.MIRROR_TOO_LARGE,
                unavailable(LegacyCraftSurveyor.inspect(root, id)).issue)
            mirror.writeText(ProjectCodec.encode(EditorProject(id = "other", title = "x", kind = ProjectKind.PHOTO)))
            unavailable(LegacyCraftSurveyor.inspect(root, id))
        } finally { root.deleteRecursively() }
    }
}
