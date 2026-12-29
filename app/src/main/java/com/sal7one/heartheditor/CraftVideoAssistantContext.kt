package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftBackend
import dev.hearth.core.automation.CraftCapability
import dev.hearth.core.automation.CraftCatalog
import dev.hearth.core.automation.CraftVideoAgent
import dev.hearth.core.automation.CraftVideoAgentInspection
import dev.hearth.craft.CraftCommand
import java.security.MessageDigest
import java.util.Collections

/** Bound to one observed project, native session, selection and exact inspected document. */
internal data class CraftVideoAssistantContext(
    val catalog: CraftCatalog,
    val inspectionDigest: String,
)

internal sealed interface CraftVideoContextCapture {
    data class Ready(val context: CraftVideoAssistantContext) : CraftVideoContextCapture
    data class Blocked(val reason: String) : CraftVideoContextCapture
}

/**
 * Read both inspections and the registry under the same editor-wide operation gate used for all
 * native state changes. A before/after comparison alone cannot prevent an ABA race.
 */
internal object CraftVideoAssistantContextAdapter {
    fun capture(
        engineBuild: String,
        projectId: String,
        sessionId: String,
        inspectionBefore: String,
        commands: List<CraftCommand>,
        inspectionAfter: String,
    ): CraftVideoContextCapture {
        if (inspectionBefore != inspectionAfter)
            return CraftVideoContextCapture.Blocked("The video changed while preparing the assistant. Try again.")
        val inspected = CraftVideoAgent.inspect(inspectionAfter)
        if (inspected is CraftVideoAgentInspection.Blocked)
            return CraftVideoContextCapture.Blocked(inspected.reason)
        val native = (inspected as CraftVideoAgentInspection.Ready).context
        return runCatching {
            require(commands.size <= 4096)
            val capabilities = commands.sortedBy { it.id }.map { command ->
                require(command.menu.all { it.length <= 256 })
                val disabledReason = command.disabledReason
                require(disabledReason == null || disabledReason.length <= 1024)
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
            val catalog = CraftCatalog(
                backend = CraftBackend.VIDEO,
                engineBuild = engineBuild,
                projectId = projectId,
                sessionId = sessionId,
                revision = native.revision,
                contextToken = native.contextToken,
                capabilities = Collections.unmodifiableList(capabilities),
            ).validate()
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(inspectionAfter.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            CraftVideoContextCapture.Ready(CraftVideoAssistantContext(catalog, digest))
        }.getOrElse {
            CraftVideoContextCapture.Blocked("The native session or capability catalog is invalid.")
        }
    }

    fun requireCurrent(expected: CraftVideoAssistantContext, current: CraftVideoAssistantContext) {
        val before = expected.catalog.validate()
        val now = current.catalog.validate()
        require(before.backend == CraftBackend.VIDEO && now.backend == CraftBackend.VIDEO &&
            before.engineBuild == now.engineBuild && before.projectId == now.projectId &&
            before.sessionId == now.sessionId && before.revision == now.revision &&
            before.contextToken == now.contextToken && expected.inspectionDigest == current.inspectionDigest &&
            before.capabilities == now.capabilities) {
            "The video, selection, session or available tools changed; review again."
        }
    }
}
