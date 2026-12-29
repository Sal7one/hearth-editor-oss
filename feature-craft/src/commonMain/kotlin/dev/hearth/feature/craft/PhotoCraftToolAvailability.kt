package dev.hearth.feature.craft

/** Use PhotoCraft's current precondition; a disabled tool may still be opened to explain why. */
internal fun photoCraftParametersEnabled(
    toolEnabled: Boolean,
    busy: Boolean,
    placementPending: Boolean,
): Boolean = toolEnabled && !busy && !placementPending
