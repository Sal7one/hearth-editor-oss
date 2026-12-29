package dev.hearth.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class AppLanguage(val code: String) {
    EN("en"),
    AR("ar"),
    ZH("zh"),
}
