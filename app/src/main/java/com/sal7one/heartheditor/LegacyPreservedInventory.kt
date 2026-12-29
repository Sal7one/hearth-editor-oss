package com.sal7one.heartheditor

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

internal enum class LegacyAssetObservation { MIRROR_REFERENCED, UNCERTAIN, UNREADABLE }

internal data class LegacyPreservedAsset(val name: String, val observation: LegacyAssetObservation)
internal data class LegacyPreservedProject(
    val directory: String,
    val mirrorReadable: Boolean,
    val assets: List<LegacyPreservedAsset>,
    val assetsIncomplete: Boolean,
)
internal data class LegacyPreservedInventory(
    val projects: List<LegacyPreservedProject>,
    val incomplete: Boolean,
)

/**
 * Read-only, bounded observation of immediate asset-directory children. No entry is classified as
 * safe to delete: checkpoints, journals, undo/redo, external writers and interrupted operations may
 * reference media absent from the mirror. A nested directory or symlink is reported unreadable and
 * is never traversed. Results are point-in-time and assume private parent directories.
 */
internal object LegacyPreservedInventoryReader {
    private const val MAX_PROJECTS = 100
    private const val MAX_ASSETS = 100

    fun inspect(library: File): LegacyPreservedInventory {
        val root = library.toPath()
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) return LegacyPreservedInventory(emptyList(), true)
        val projects = mutableListOf<LegacyPreservedProject>()
        var incomplete = false
        try {
            Files.newDirectoryStream(root).use { stream ->
                for (path in stream) {
                    if (projects.size >= MAX_PROJECTS) { incomplete = true; break }
                    val name = path.fileName.toString()
                    if (!Files.isDirectory(path, NOFOLLOW_LINKS)) {
                        projects += LegacyPreservedProject(name, false, emptyList(), true)
                        continue
                    }
                    val mirror = LegacyCraftSurveyor.inspect(library, name) as? LegacyCraftSurvey.Observed
                    val found = mutableListOf<LegacyPreservedAsset>()
                    var assetsIncomplete = false
                    val assets = path.resolve("assets")
                    if (!Files.isDirectory(assets, NOFOLLOW_LINKS)) {
                        assetsIncomplete = true
                    } else try {
                        Files.newDirectoryStream(assets).use { entries ->
                            for (entry in entries) {
                                if (found.size >= MAX_ASSETS) { assetsIncomplete = true; break }
                                val fileName = entry.fileName.toString()
                                val state = when {
                                    !Files.isRegularFile(entry, NOFOLLOW_LINKS) || !Files.isReadable(entry) -> LegacyAssetObservation.UNREADABLE
                                    mirror == null -> LegacyAssetObservation.UNCERTAIN
                                    "assets/$fileName" in mirror.mirrorAssetPaths -> LegacyAssetObservation.MIRROR_REFERENCED
                                    else -> LegacyAssetObservation.UNCERTAIN
                                }
                                found += LegacyPreservedAsset(fileName, state)
                            }
                        }
                    } catch (_: Exception) { assetsIncomplete = true }
                    projects += LegacyPreservedProject(name, mirror != null, found.toList(), assetsIncomplete)
                }
            }
        } catch (_: Exception) { incomplete = true }
        return LegacyPreservedInventory(projects.toList(), incomplete)
    }
}
