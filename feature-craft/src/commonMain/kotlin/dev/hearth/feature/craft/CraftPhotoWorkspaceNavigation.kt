package dev.hearth.feature.craft

/** Presentation groups only: the native panel and command IDs remain authoritative. */
internal enum class CraftPhotoWorkspace {
    COLOR,
    GEOMETRY,
    CREATE,
    LAYERS,
    MORE,
}

internal val craftPhotoCreatePanels = listOf(CraftPanel.PAINT, CraftPanel.SELECT, CraftPanel.TEXT)

internal fun craftPhotoWorkspaceFor(panel: CraftPanel): CraftPhotoWorkspace? =
    when (panel) {
        CraftPanel.ADJUST -> CraftPhotoWorkspace.COLOR
        CraftPanel.CROP -> CraftPhotoWorkspace.GEOMETRY
        CraftPanel.PAINT, CraftPanel.SELECT, CraftPanel.TEXT -> CraftPhotoWorkspace.CREATE
        CraftPanel.LAYERS -> CraftPhotoWorkspace.LAYERS
        CraftPanel.TOOLS -> CraftPhotoWorkspace.MORE
        // Export remains in the header; video panels do not belong to a photo workspace.
        CraftPanel.EXPORT, CraftPanel.TIMELINE, CraftPanel.AUDIO -> null
    }

internal fun craftPhotoWorkspaceTarget(
    workspace: CraftPhotoWorkspace,
    lastCreatePanel: CraftPanel,
): CraftPanel =
    when (workspace) {
        CraftPhotoWorkspace.COLOR -> CraftPanel.ADJUST
        CraftPhotoWorkspace.GEOMETRY -> CraftPanel.CROP
        CraftPhotoWorkspace.CREATE -> lastCreatePanel.takeIf { it in craftPhotoCreatePanels } ?: CraftPanel.PAINT
        CraftPhotoWorkspace.LAYERS -> CraftPanel.LAYERS
        CraftPhotoWorkspace.MORE -> CraftPanel.TOOLS
    }

internal fun CraftWorkspaceState.photoWorkspaceName(workspace: CraftPhotoWorkspace): String =
    when (workspace) {
        CraftPhotoWorkspace.COLOR -> text("Color", "الألوان", "色彩")
        CraftPhotoWorkspace.GEOMETRY -> text("Geometry", "الهندسة", "几何")
        CraftPhotoWorkspace.CREATE -> text("Create", "إنشاء", "创作")
        CraftPhotoWorkspace.LAYERS -> text("Layers", "الطبقات", "图层")
        CraftPhotoWorkspace.MORE -> text("More", "المزيد", "更多")
    }
