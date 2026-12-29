package com.sal7one.heartheditor

import dev.hearth.feature.craft.CraftWorkspaceState
import dev.hearth.feature.craft.craftVideoEffectRemoveValid
import dev.hearth.feature.craft.acceptsVideoEdit
import dev.hearth.feature.craft.curveEligible
import kotlinx.serialization.json.*

internal fun CraftWorkspaceState.chatCurveEligible() = acceptsVideoEdit() && curveEligible()

/** Keep placeholders for fixed effects so a visible row always binds to the correct native slot. */
internal fun CraftWorkspaceState.chatEffects(): JsonArray {
    val stack = videoEffectStackContext?.takeIf { acceptsVideoEdit() } ?: return JsonArray(emptyList())
    return buildJsonArray {
        stack.effects.forEachIndexed { index, row ->
            if (craftVideoEffectRemoveValid(stack, revision, clips, time, index)) {
                val kind = row.jsonObject.getValue("effect").jsonPrimitive.content
                addJsonObject {
                    put("kind", kind)
                    put("label", workshopEffectName(kind))
                }
            } else add(JsonNull)
        }
    }
}

internal fun workshopEffectName(kind: String): String = when (kind) {
    "rgb_split" -> "RGB split"
    "proc_amp" -> "ProcAmp"
    else -> kind.replace('_', ' ').replaceFirstChar { it.uppercase() }
}
