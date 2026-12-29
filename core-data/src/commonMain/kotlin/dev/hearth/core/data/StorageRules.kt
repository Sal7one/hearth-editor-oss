package dev.hearth.core.data

internal const val CRAFT_RECIPES = "craft_recipes"

internal val collections =
    setOf(
        "projects",
        "preferences",
        "jobs",
        "job_events",
        "presets",
        "templates",
        "workflows",
        "proposals",
        CRAFT_RECIPES,
    )

internal fun fail(code: DataErrorCode, message: String): Nothing =
    throw DataException(DataError(code, message))
