package dev.hearth.core.navigation

import kotlinx.serialization.Serializable

@Serializable data class DeepLink(val destination: Destination, val intakeUrl: String? = null)

sealed interface DeepLinkResult {
    data class Accepted(val link: DeepLink) : DeepLinkResult

    data class Rejected(val reason: String) : DeepLinkResult
}
