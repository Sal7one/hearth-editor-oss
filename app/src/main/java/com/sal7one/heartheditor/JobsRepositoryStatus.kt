package com.sal7one.heartheditor

import dev.hearth.core.model.AppLanguage

/** A missing database is not an empty job history. Only an actual open failure enables retry. */
internal data class JobsRepositoryStatus(
    val loading: Boolean,
    val error: String?,
    val canRetryLoad: Boolean,
)

internal fun jobsRepositoryStatus(
    repositoryAvailable: Boolean,
    repositoryOpenError: String?,
    language: AppLanguage,
): JobsRepositoryStatus =
    when {
        repositoryAvailable -> JobsRepositoryStatus(false, null, false)
        repositoryOpenError == null -> JobsRepositoryStatus(true, null, false)
        else -> {
            val heading =
                when (language) {
                    AppLanguage.EN -> "Jobs could not load because the library did not open."
                    AppLanguage.AR -> "تعذّر تحميل المهام لأن المكتبة لم تُفتح."
                    AppLanguage.ZH -> "媒体库未能打开，无法加载任务。"
                }
            JobsRepositoryStatus(
                false,
                repositoryOpenError.trim().takeIf { it.isNotEmpty() }?.let { "$heading\n$it" }
                    ?: heading,
                true,
            )
        }
    }
