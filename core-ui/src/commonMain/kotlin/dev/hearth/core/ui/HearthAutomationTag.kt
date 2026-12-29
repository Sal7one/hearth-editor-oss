package dev.hearth.core.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

private val hearthTagPattern = Regex("[a-z][a-z0-9_.-]{0,127}")
private val hearthTagInvalidChars = Regex("[^a-z0-9_.-]+")

internal fun isHearthAutomationTag(id: String): Boolean = hearthTagPattern.matches(id)

/**
 * Builds a guaranteed-valid automation tag from a dynamic or native engine label/ID.
 * Preserves exact lowercase selectors when already valid; otherwise sanitizes or hashes safely.
 */
fun hearthSafeTag(prefix: String, raw: String): String {
    val direct = "$prefix.${raw.lowercase()}"
    if (isHearthAutomationTag(direct)) return direct
    val cleaned = raw.lowercase().replace(hearthTagInvalidChars, "_").trim('_')
    val candidate = if (cleaned.isNotEmpty()) "$prefix.$cleaned" else ""
    if (candidate.isNotEmpty() && isHearthAutomationTag(candidate)) return candidate
    return "$prefix.id.${raw.hashCode().toUInt().toString(16)}"
}

/** Stable, locale-independent selectors shared by Compose tests and optional QA adapters. */
fun Modifier.hearthTag(id: String): Modifier {
    require(isHearthAutomationTag(id))
    return testTag(id)
}
