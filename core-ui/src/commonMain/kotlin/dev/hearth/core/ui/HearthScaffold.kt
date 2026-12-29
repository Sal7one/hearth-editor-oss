package dev.hearth.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Insets belong to the platform host; supply them through modifier to avoid double consumption. */
@Composable
fun HearthScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize().background(HearthColors.background)) {
        topBar()
        Column(Modifier.weight(1f).fillMaxWidth(), content = content)
        bottomBar()
    }
}
