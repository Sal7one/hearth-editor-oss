package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftTraceEvent
import dev.hearth.core.automation.CraftTraceOrigin
import dev.hearth.core.automation.CraftTracePhase
import dev.hearth.core.automation.CraftTraceSequence
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/** Local semantic history for later automation; image/video pixels are never recorded. */
internal class CraftTraceRecorder(
    private val onFailure: (String) -> Unit,
    private val onProjectFailure: ((String, String) -> Unit)? = null,
) {
    /** Compatibility for the existing ViewModel constructor; neither argument owns trace I/O. */
    @Suppress("UNUSED_PARAMETER")
    constructor(scope: CoroutineScope, store: CraftProjectStore, onFailure: (String) -> Unit) : this(onFailure)

    private data class Attachment(val projectId: String, val writer: CraftProjectTraceWriter)
    private var attachment: Attachment? = null
    private var trustedCommands: Set<String> = emptySet()
    private var session = UUID.randomUUID().toString()
    private var sequence = 0L
    private var validator = CraftTraceSequence(session)

    /** Attach only the writer protected by this project's current ownership lease. */
    @Synchronized
    fun attach(projectId: String, writer: CraftProjectTraceWriter) {
        require(projectId.isNotBlank() && projectId.length <= 128)
        check(attachment == null) { "Detach the previous project trace writer first" }
        attachment = Attachment(projectId, writer)
        trustedCommands = emptySet()
    }

    /** A stale project or writer cannot detach a replacement session's writer. */
    @Synchronized
    fun detach(projectId: String, writer: CraftProjectTraceWriter): Boolean {
        val current = attachment ?: return false
        if (current.projectId != projectId || current.writer !== writer) return false
        attachment = null
        trustedCommands = emptySet()
        return true
    }

    @Synchronized
    fun catalogSession(projectId: String, writer: CraftProjectTraceWriter): String? {
        val current = attachment ?: return null
        return session.takeIf { current.projectId == projectId && current.writer === writer }
    }

    /** Caller captures [sessionId] before requesting the active pinned engine's command catalog. */
    @Synchronized
    fun setTrustedCommands(projectId: String, writer: CraftProjectTraceWriter, sessionId: String, ids: Collection<String>): Boolean {
        val current = attachment ?: return false
        if (current.projectId != projectId || current.writer !== writer || session != sessionId) return false
        trustedCommands = ids.asSequence().take(10_000)
            .filter { CraftTracePrivacy.command(it, setOf(it)) != null }.toSet()
        return true
    }

    @Synchronized
    fun start() {
        session = UUID.randomUUID().toString()
        sequence = 0
        validator = CraftTraceSequence(session)
        trustedCommands = emptySet()
    }

    @Synchronized
    fun record(
        project: CraftProject,
        revision: String,
        phase: CraftTracePhase,
        command: String? = null,
        details: JsonObject = buildJsonObject {},
        after: String? = null,
        origin: CraftTraceOrigin = CraftTraceOrigin.USER,
    ) {
        val current = attachment
        if (current == null || current.projectId != project.id) {
            report(project.id, "No active project writer is available for the local editing record")
            return
        }
        val safeCommand = CraftTracePrivacy.command(command, trustedCommands)
        val filtered = if (phase == CraftTracePhase.PANEL_SUGGESTION) CraftTracePrivacy.panelSuggestion(details)
            else CraftTracePrivacy.filter(details, trustedCommands)
        val safeDetails = if (command != null && safeCommand == null) buildJsonObject {
            filtered.forEach { (key, value) -> put(key, value) }
            put("redacted", kotlinx.serialization.json.JsonPrimitive(true))
        } else filtered
        val event =
            CraftTraceEvent(
                sessionId = session,
                sequence = sequence,
                timestampMs = System.currentTimeMillis(),
                backend = if (project.photo) "photo" else "video",
                engineBuild =
                    if (project.photo) BuildConfig.PHOTOCRAFT_REVISION
                    else BuildConfig.FILMCRAFT_REVISION,
                projectId = project.id,
                beforeRevision = revision,
                afterRevision = after,
                contextToken = "project:${project.id}",
                phase = phase,
                origin = origin,
                commandId = safeCommand,
                details = safeDetails,
            )
        runCatching { validator.accept(event) }
            .onSuccess { line ->
                sequence++
                if (!current.writer.offer(line))
                    report(project.id, "The local editing record could not keep up")
            }
            .onFailure { report(project.id, "The editing event could not be recorded") }
    }

    private fun report(projectId: String, message: String) {
        if (onProjectFailure != null) onProjectFailure.invoke(projectId, message) else onFailure(message)
    }
}
