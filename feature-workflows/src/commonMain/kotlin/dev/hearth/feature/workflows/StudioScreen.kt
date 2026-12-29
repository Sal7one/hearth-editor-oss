package dev.hearth.feature.workflows

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthScaffold
import dev.hearth.core.ui.HearthTopBar
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthTag

@Composable
internal fun StudioScreen(
    title: String,
    heading: String,
    description: String,
    tag: String,
    language: AppLanguage,
    onBack: () -> Unit,
    modifier: Modifier,
    content: LazyListScope.() -> Unit,
) {
    val strings = StudioStrings(language)
    CompositionLocalProvider(
        LocalLayoutDirection provides
            if (language == AppLanguage.AR) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        HearthScaffold(
            modifier.safeDrawingPadding(),
            topBar = {
                HearthTopBar(title, onBack = onBack, backLabel = strings.back)
            },
        ) {
            LazyColumn(
                Modifier.fillMaxSize().imePadding().hearthTag(tag),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item("heading") {
                    Text(
                        heading,
                        style = HearthType.title,
                        color = HearthColors.textPrimary,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                item("description") {
                    Text(description, style = HearthType.body, color = HearthColors.textSecondary)
                }
                content()
            }
        }
    }
}
