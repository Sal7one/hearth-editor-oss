package com.sal7one.heartheditor

import dev.hearth.core.ai.models.LocalPreviewVerdict
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class LocalPreviewReport(
    val backend: CraftAssistantBackend,
    val verdict: LocalPreviewVerdict?,
    val triedVariant: Boolean = false,
    val changed: Boolean = false,
    val canRefine: Boolean = false,
)

/** Judge at most one alternative. Never substitute a weaker result just to avoid an abstention. */
internal suspend fun <Image, Variant : Any> reviewLocalRenders(
    original: Image,
    current: Image,
    backend: CraftAssistantBackend,
    requestedStrength: Boolean?,
    variant: (stronger: Boolean) -> Variant?,
    render: suspend (Variant) -> Image,
    compare: suspend (Image, Image) -> LocalPreviewVerdict,
): Pair<LocalPreviewReport, Variant?> {
    val context = currentCoroutineContext()
    suspend fun judge(first: Image, second: Image): LocalPreviewVerdict {
        context.ensureActive()
        val result = compare(first, second)
        context.ensureActive()
        return result
    }
    val initial = judge(original, current)
    val softer = variant(false)
    val stronger = variant(true)
    val report = LocalPreviewReport(backend, initial, canRefine = softer != null || stronger != null)
    // Auto stops once the first edit wins. A user may explicitly ask to compare another strength.
    val alternative = when (requestedStrength) {
        null -> when (initial) {
            LocalPreviewVerdict.AFTER -> null
            LocalPreviewVerdict.BEFORE -> softer
            LocalPreviewVerdict.UNCERTAIN -> stronger ?: softer
        }
        true -> stronger
        false -> softer
    } ?: return report to null
    context.ensureActive()
    val trial = render(alternative)
    val wins = judge(current, trial) == LocalPreviewVerdict.AFTER &&
        judge(original, trial) == LocalPreviewVerdict.AFTER
    return if (wins) report.copy(verdict = LocalPreviewVerdict.AFTER, triedVariant = true, changed = true) to alternative
    else report.copy(triedVariant = true) to null
}
