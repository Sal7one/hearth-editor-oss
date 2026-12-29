package com.sal7one.heartheditor

import dev.hearth.editor.core.LegacyCompanionPresence
import dev.hearth.editor.core.LegacyCraftCompatibilityReport
import dev.hearth.editor.core.ProjectCodec
import dev.hearth.editor.core.legacyCraftCompatibility
import dev.hearth.editor.core.LegacyOriginalPhotoCopyEligibility
import dev.hearth.editor.core.legacyOriginalPhotoCopyEligibility
import java.io.File
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

internal enum class LegacyCraftSurveyIssue {
    INVALID_PROJECT_ID, SOURCE_UNAVAILABLE_OR_UNSAFE, MIRROR_TOO_LARGE,
    MIRROR_CHANGED_DURING_READ, MIRROR_UNSUPPORTED_OR_UNREADABLE,
}

internal sealed interface LegacyCraftSurvey {
    /** The hash and summary apply only to these observed mirror bytes, not a reconciled journal. */
    data class Observed(val projectId: String, val title: String, val mirrorSha256: String,
        val report: LegacyCraftCompatibilityReport,
        val originalPhotoCopy: LegacyOriginalPhotoCopyEligibility,
        val mirrorAssetPaths: Set<String>) : LegacyCraftSurvey
    data class Unavailable(val issue: LegacyCraftSurveyIssue) : LegacyCraftSurvey
}

/**
 * Read-only observation. Never calls ProjectStore.open/scan (which reconcile legacy files), never
 * creates a destination, and never follows a final symlink. An app-owned library is assumed; the
 * checks do not freeze parent directories or file contents against concurrent mutation. A future
 * migration must establish ownership and revalidate its source before copying anything.
 */
internal object LegacyCraftSurveyor {
    private const val MAX_MIRROR_BYTES = 2 * 1024 * 1024
    private val idPattern = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")

    fun inspect(library: File, id: String): LegacyCraftSurvey {
        if (!idPattern.matches(id)) return LegacyCraftSurvey.Unavailable(LegacyCraftSurveyIssue.INVALID_PROJECT_ID)
        val folder = File(library, id)
        if (!Files.isDirectory(library.toPath(), LinkOption.NOFOLLOW_LINKS) ||
            !Files.isDirectory(folder.toPath(), LinkOption.NOFOLLOW_LINKS))
            return LegacyCraftSurvey.Unavailable(LegacyCraftSurveyIssue.SOURCE_UNAVAILABLE_OR_UNSAFE)
        val mirror = File(folder, "project.json").toPath()
        return try {
            val before = Files.readAttributes(mirror, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (!before.isRegularFile) return LegacyCraftSurvey.Unavailable(LegacyCraftSurveyIssue.SOURCE_UNAVAILABLE_OR_UNSAFE)
            if (before.size() > MAX_MIRROR_BYTES) return LegacyCraftSurvey.Unavailable(LegacyCraftSurveyIssue.MIRROR_TOO_LARGE)
            val bytes = Files.newInputStream(mirror, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    if (out.size().toLong() + n > MAX_MIRROR_BYTES)
                        return LegacyCraftSurvey.Unavailable(LegacyCraftSurveyIssue.MIRROR_TOO_LARGE)
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
            val after = Files.readAttributes(mirror, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (!after.isRegularFile || before.fileKey() != after.fileKey() || before.size() != after.size() ||
                before.lastModifiedTime() != after.lastModifiedTime() || bytes.size.toLong() != after.size())
                return LegacyCraftSurvey.Unavailable(LegacyCraftSurveyIssue.MIRROR_CHANGED_DURING_READ)
            val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            val project = ProjectCodec.decode(text)
            if (project.id != id) return LegacyCraftSurvey.Unavailable(LegacyCraftSurveyIssue.MIRROR_UNSUPPORTED_OR_UNREADABLE)
            val report = legacyCraftCompatibility(project,
                presence(folder, "document.checkpoint.json", "document.checkpoint.json.bak", "document.checkpoint.json.new"),
                presence(folder, "document.journal"), presence(folder, "project.json.bak", "project.json.new"))
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            LegacyCraftSurvey.Observed(project.id, project.title, hash, report,
                legacyOriginalPhotoCopyEligibility(project, report.checkpoint, report.journal, report.interruptedMirror),
                project.assets.map { it.relativePath }.toSet())
        } catch (_: Exception) {
            LegacyCraftSurvey.Unavailable(LegacyCraftSurveyIssue.MIRROR_UNSUPPORTED_OR_UNREADABLE)
        } catch (_: StackOverflowError) {
            LegacyCraftSurvey.Unavailable(LegacyCraftSurveyIssue.MIRROR_UNSUPPORTED_OR_UNREADABLE)
        }
    }

    private fun presence(folder: File, vararg names: String): LegacyCompanionPresence {
        var unknown = false
        names.forEach { name ->
            val path = File(folder, name).toPath()
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return LegacyCompanionPresence.PRESENT
            if (!Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) unknown = true
        }
        return if (unknown) LegacyCompanionPresence.UNKNOWN else LegacyCompanionPresence.ABSENT
    }
}
