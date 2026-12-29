package dev.hearth.editor.core

/** A structurally valid manifest for [project] (one payload per asset) and the entries it lists. */
internal fun photoManifestFor(
    project: EditorProject,
    revision: Long = 7,
): Pair<ProjectBundleManifest, Set<String>> {
    val hashes = listOf("a", "e", "f", "9").map { it.repeat(64) }
    val payloads =
        project.assets.indices.map {
            BundlePayload("assets/${hashes[it]}", 2348, hashes[it], "image/png")
        }
    val manifest =
        ProjectBundleManifest(
            format = ProjectBundleFormat.FORMAT,
            formatVersion = 1,
            minReaderVersion = 1,
            writer = BundleWriter("com.sal7one.heartheditor", "0.1.0"),
            project = BundleProject(project.id, revision, ProjectKind.PHOTO),
            document = BundleDocument(ProjectBundleFormat.DOCUMENT, 2, 512, "b".repeat(64)),
            requiredCapabilities = ProjectBundleCodec.requiredCapabilities(project),
            optionalCapabilities = emptyList(),
            payloads = payloads,
            assets =
                project.assets.mapIndexed { index, asset ->
                    BundleAsset(
                        asset.id,
                        asset.kind,
                        payloads[index].path,
                        if (index == 0) BundleMedia(600, 600) else BundleMedia(40, 30),
                    )
                },
            previews =
                listOf(
                    BundlePreview(
                        "thumbnail",
                        ProjectBundleFormat.THUMBNAIL,
                        900,
                        "c".repeat(64),
                        256,
                        256,
                    ),
                    BundlePreview(
                        "merged",
                        ProjectBundleFormat.MERGED,
                        2441,
                        "d".repeat(64),
                        488,
                        600,
                    ),
                ),
        )
    val entries =
        setOf(
            "mimetype",
            ProjectBundleFormat.MANIFEST,
            ProjectBundleFormat.DOCUMENT,
            ProjectBundleFormat.THUMBNAIL,
            ProjectBundleFormat.MERGED,
        ) + payloads.map { it.path }
    return manifest to entries
}
