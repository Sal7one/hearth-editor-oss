package com.sal7one.heartheditor

import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LegacyStageReviewTest {
    private val id = "11111111-1111-1111-1111-111111111111"
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    @Test fun verifiesOnlyTheCopiedBytesAndPreservesEveryFile() = runBlocking {
        val root = Files.createTempDirectory("legacy-stage-review").toFile()
        try {
            val stage = root.resolve("original-photo-123").apply { mkdir() }
            val data = "original".toByteArray()
            val source = stage.resolve("source").apply { writeBytes(data) }
            stage.resolve("pending.json").writeText("""{"version":1,"kind":"original_photo_copy_only","sourceProject":"$id","sourceMirrorSha256":"${"a".repeat(64)}"}""")
            stage.resolve("ready.json").writeText("""{"version":1,"kind":"original_photo_copy_only","sha256":"${hash(data)}","bytes":${data.size}}""")
            val before = stage.listFiles()!!.associate { it.name to it.readBytes().toList() }
            assertTrue(LegacyStageReviewer.review(root, stage.name) is LegacyStageReview.Consistent)
            assertEquals(before, stage.listFiles()!!.associate { it.name to it.readBytes().toList() })
            source.writeText("changed!")
            assertEquals(LegacyStageReview.IncompleteOrUnsafe, LegacyStageReviewer.review(root, stage.name))
            assertEquals("changed!", source.readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun refusesTraversalAndSymlinkWithoutFollowingIt() = runBlocking {
        val root = Files.createTempDirectory("legacy-stage-review-links").toFile()
        try {
            val outside = Files.createTempDirectory("legacy-stage-outside").toFile()
            try {
                Files.createSymbolicLink(root.resolve("original-photo-link").toPath(), outside.toPath())
                assertEquals(LegacyStageReview.IncompleteOrUnsafe, LegacyStageReviewer.review(root, "../outside"))
                assertEquals(LegacyStageReview.IncompleteOrUnsafe, LegacyStageReviewer.review(root, "original-photo-link"))
                assertTrue(outside.exists())
            } finally { outside.deleteRecursively() }
        } finally { root.deleteRecursively() }
    }
}
