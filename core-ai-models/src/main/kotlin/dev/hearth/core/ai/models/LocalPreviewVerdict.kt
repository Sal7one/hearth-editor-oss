package dev.hearth.core.ai.models

/** Which of two renders better matches the request. A preference never authorizes a change. */
enum class LocalPreviewVerdict { BEFORE, AFTER, UNCERTAIN }
