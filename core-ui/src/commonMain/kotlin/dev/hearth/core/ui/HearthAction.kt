package dev.hearth.core.ui

import androidx.compose.ui.focus.FocusRequester

data class HearthAction(
    val id: String,
    val label: String,
    val icon: HearthIconName,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val emphasized: Boolean = false,
    val focusRequester: FocusRequester? = null,
)
