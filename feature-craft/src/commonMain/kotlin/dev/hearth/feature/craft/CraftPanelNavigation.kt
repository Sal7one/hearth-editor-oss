package dev.hearth.feature.craft

/** The panels already reachable from the editor bar and its Export button. */
fun craftAvailablePanels(photo: Boolean): List<CraftPanel> =
    if (photo) listOf(CraftPanel.ADJUST, CraftPanel.CROP, CraftPanel.PAINT, CraftPanel.SELECT,
        CraftPanel.LAYERS, CraftPanel.TEXT, CraftPanel.TOOLS, CraftPanel.EXPORT)
    else listOf(CraftPanel.TIMELINE, CraftPanel.AUDIO, CraftPanel.TEXT, CraftPanel.ADJUST,
        CraftPanel.TOOLS, CraftPanel.EXPORT)

data class CraftPanelNavigationOption(val id: String, val panel: CraftPanel, val description: String)

/** A UI-only offer, tied to a specific project, session, revision and current panel. */
class CraftPanelNavigationOffer private constructor(
    private val projectId: String,
    private val sessionId: String,
    private val revision: String,
    private val photo: Boolean,
    private val origin: CraftPanel,
    private val offered: List<CraftPanelNavigationOption>,
) {
    val options: List<CraftPanelNavigationOption> get() = offered.toList()

    fun resolve(id: String, session: String, state: CraftWorkspaceState): CraftPanel? {
        if (session != sessionId || state.projectId != projectId || state.revision != revision ||
            state.photo != photo || state.panel != origin || !navigationReady(state)) return null
        val option = offered.singleOrNull { it.id == id } ?: return null
        return option.panel.takeIf { it in craftAvailablePanels(state.photo) && it != state.panel }
    }

    companion object {
        fun create(state: CraftWorkspaceState, sessionId: String): CraftPanelNavigationOffer? {
            if (state.projectId.isBlank() || sessionId.isBlank() || state.revision.toULongOrNull() == null ||
                state.panel !in craftAvailablePanels(state.photo) || !navigationReady(state)) return null
            val options = craftAvailablePanels(state.photo).filter { it != state.panel }.map { panel ->
                CraftPanelNavigationOption("panel.${panel.name.lowercase()}", panel, when (panel) {
                    CraftPanel.ADJUST -> "Open adjustment tools"
                    CraftPanel.CROP -> "Open crop and geometry tools"
                    CraftPanel.PAINT -> "Open paint tools"
                    CraftPanel.SELECT -> "Open selection tools"
                    CraftPanel.LAYERS -> "Open the photo layers panel"
                    CraftPanel.TIMELINE -> "Open the video timeline"
                    CraftPanel.AUDIO -> "Open video audio tools"
                    CraftPanel.TEXT -> "Open text and caption tools"
                    CraftPanel.TOOLS -> "Open all editor tools"
                    CraftPanel.EXPORT -> "Open export options without exporting"
                })
            }
            return CraftPanelNavigationOffer(state.projectId, sessionId, state.revision, state.photo, state.panel, options)
        }
    }
}

private fun navigationReady(state: CraftWorkspaceState): Boolean =
    !state.busy && !state.previewBusy && state.draftCount == 0 && state.stagedTools.isEmpty() &&
        !state.playing && (state.photo || state.timelineSeekReady)
