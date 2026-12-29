package dev.hearth.feature.home

/** Continue owns the newest project; Home previews four different projects before Library. */
internal fun homeRecentProjects(projects: List<HomeProject>): List<HomeProject> =
    projects.drop(1).take(4)
