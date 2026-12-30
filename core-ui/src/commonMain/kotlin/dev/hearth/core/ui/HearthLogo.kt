package dev.hearth.core.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

// See TRADEMARKS.md for use of the Hearth Editor logo as a trademark.
private val hearthLogo by lazy {
    ImageVector.Builder("Hearth", 30.dp, 30.dp, 24f, 24f)
        .apply {
            listOf(
                    "M2.5 22V11.5a9.5 9.5 0 0 1 9.5-9.5v20Z" to HearthColors.photo,
                    "M21.5 22V11.5A9.5 9.5 0 0 0 12 2v20Z" to HearthColors.video,
                    "M7 22v-7.5a5 5 0 0 1 10 0V22Z" to HearthColors.background,
                    "M12 21.2c-1.9 0-2.8-1.4-2.4-3 .4-1.5 1.9-2.1 2.4-4 1.2 1.1 2.8 2.5 2.4 4.4-.3 1.6-1.1 2.6-2.4 2.6Z" to
                        HearthColors.ember,
                )
                .forEach { (path, color) ->
                    addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(color))
                }
        }
        .build()
}

@Composable
fun HearthLogo(modifier: Modifier = Modifier, label: String? = null) {
    Image(hearthLogo, label, modifier.size(30.dp))
}
