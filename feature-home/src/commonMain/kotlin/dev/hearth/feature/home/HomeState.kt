package dev.hearth.feature.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.*
import dev.hearth.core.model.*
import dev.hearth.core.ui.*

data class HomeProject(
    val id: String,
    val title: String,
    val kind: MediaProjectKind,
    val detail: String,
)

data class HomeState(
    val projects: List<HomeProject>,
    val language: AppLanguage = AppLanguage.EN,
    val query: String = "",
    val recoveryCount: Int = 0,
    val editableProjectsAvailable: Boolean = false,
)

sealed interface HomeAction {
    data object Photo : HomeAction

    /** Create a brand-new Photoshop-style blank PhotoCraft canvas with explicit W × H and fill. */
    data class CreateBlankCanvas(val spec: PhotoNewCanvasSpec) : HomeAction

    data object Video : HomeAction

    /** Open one local image/video using the platform file picker; cancellation is a no-op. */
    data object BrowseFiles : HomeAction

    /** Open a validated editable Hearth photo project as a new library project. */
    data object OpenEditableProject : HomeAction

    data object Link : HomeAction

    data object Recovery : HomeAction

    data object Settings : HomeAction

    data object Library : HomeAction

    data object Jobs : HomeAction

    data object Home : HomeAction

    data object Agents : HomeAction

    data object Templates : HomeAction

    data object Workflows : HomeAction

    data class Open(val id: String) : HomeAction

    data class Search(val query: String) : HomeAction
}
