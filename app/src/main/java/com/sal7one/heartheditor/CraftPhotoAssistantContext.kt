package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftBackend
import dev.hearth.core.automation.CraftCapability
import dev.hearth.core.automation.CraftCatalog
import dev.hearth.core.automation.CraftPhotoAgent
import dev.hearth.core.automation.CraftPhotoAgentInspection
import dev.hearth.craft.CraftCommand
import java.security.MessageDigest
import java.util.Collections

/** An app-side binding to one observed native session; it is not an editable document. */
internal data class CraftPhotoAssistantContext(
    val catalog: CraftCatalog,
    /** Hash of exact inspection bytes; never contains a user path or media content. */
    val inspectionDigest: String,
)

internal sealed interface CraftPhotoContextCapture {
    data class Ready(val context: CraftPhotoAssistantContext) : CraftPhotoContextCapture

    data class Blocked(val reason: String) : CraftPhotoContextCapture
}

/**
 * Adapts native discovery to the already existing automation contract. The caller must hold a
 * session-wide operation gate while it inspects, reads commands, rechecks and performs each
 * preview/apply. A before/after read detects changes; it cannot prevent an ABA race by itself.
 */
internal object CraftPhotoAssistantContextAdapter {
    fun capture(
        engineBuild: String,
        projectId: String,
        sessionId: String,
        inspectionBefore: String,
        commands: List<CraftCommand>,
        inspectionAfter: String,
    ): CraftPhotoContextCapture {
        if (inspectionBefore != inspectionAfter)
            return CraftPhotoContextCapture.Blocked(
                "The photo changed while preparing the assistant. Try again."
            )
        val inspected = CraftPhotoAgent.inspect(inspectionAfter)
        if (inspected is CraftPhotoAgentInspection.Blocked)
            return CraftPhotoContextCapture.Blocked(inspected.reason)
        val native = (inspected as CraftPhotoAgentInspection.Ready).context
        return runCatching {
                require(commands.size <= 4096) { "The native command catalog is too large" }
                val capabilities =
                    commands
                        .sortedBy { it.id }
                        .map { command ->
                            require(command.menu.all { it.length <= 256 })
                            val disabledReason = command.disabledReason
                            require(
                                disabledReason == null || disabledReason.length <= 1024
                            )
                            CraftCapability(
                                id = command.id,
                                label = command.label,
                                menu = Collections.unmodifiableList(command.menu.toList()),
                                parameters = command.parameters,
                                enabled = command.enabled,
                                disabledReason = disabledReason,
                                journal = command.journal,
                                previewable = command.previewable,
                            )
                        }
                val catalog =
                    CraftCatalog(
                            backend = CraftBackend.PHOTO,
                            engineBuild = engineBuild,
                            projectId = projectId,
                            sessionId = sessionId,
                            revision = native.revision,
                            contextToken = native.contextToken,
                            capabilities = Collections.unmodifiableList(capabilities),
                        )
                        .validate()
                val digest =
                    MessageDigest.getInstance("SHA-256")
                        .digest(inspectionAfter.toByteArray(Charsets.UTF_8))
                        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                CraftPhotoContextCapture.Ready(CraftPhotoAssistantContext(catalog, digest))
            }
            .getOrElse {
                CraftPhotoContextCapture.Blocked(
                    "The native session or capability catalog is invalid."
                )
            }
    }

    /** Call with a newly captured context immediately before both preview and reviewed Apply. */
    fun requireCurrent(expected: CraftPhotoAssistantContext, current: CraftPhotoAssistantContext) {
        val before = expected.catalog.validate()
        val now = current.catalog.validate()
        require(
            before.backend == CraftBackend.PHOTO &&
                now.backend == CraftBackend.PHOTO &&
                before.engineBuild == now.engineBuild &&
                before.projectId == now.projectId &&
                before.sessionId == now.sessionId &&
                before.revision == now.revision &&
                before.contextToken == now.contextToken &&
                expected.inspectionDigest == current.inspectionDigest &&
                before.capabilities == now.capabilities
        ) {
            "The photo, selection, session or available tools changed; review again."
        }
    }
}
