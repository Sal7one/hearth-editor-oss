package com.sal7one.heartheditor

import android.content.Intent
import android.net.Uri
import dev.hearth.editor.core.ProjectBundleFormat
import dev.hearth.editor.core.ProjectKind

internal sealed interface IncomingMediaIntent {
    data class Accepted(val uri: Uri, val kind: ProjectKind) : IncomingMediaIntent

    data class EditableProject(val uri: Uri) : IncomingMediaIntent

    data class Rejected(val reason: String) : IncomingMediaIntent
}

/** Accept one granted content item. ProjectStore validates staged bytes before saving. */
internal fun parseIncomingMediaIntent(
    intent: Intent,
    resolveMime: (Uri) -> String? = { null },
): IncomingMediaIntent {
    if (intent.action !in setOf(Intent.ACTION_SEND, Intent.ACTION_VIEW))
        return IncomingMediaIntent.Rejected("Share one file at a time")
    val clip = intent.clipData
    if (clip != null && clip.itemCount > 1)
        return IncomingMediaIntent.Rejected("Share one file at a time")
    val stream =
        if (intent.action == Intent.ACTION_SEND)
            try {
                @Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            } catch (_: RuntimeException) {
                return IncomingMediaIntent.Rejected("The shared file is unavailable")
            }
        else null
    if (
        intent.action == Intent.ACTION_SEND &&
            intent.hasExtra(Intent.EXTRA_STREAM) &&
            stream == null
    )
        return IncomingMediaIntent.Rejected("The shared file is unavailable")
    val clipUri = clip?.getItemAt(0)?.uri
    val uri = if (intent.action == Intent.ACTION_VIEW) intent.data else stream ?: clipUri
    if (uri == null || stream != null && clipUri != null && stream != clipUri)
        return IncomingMediaIntent.Rejected("Share one file at a time")
    if (uri.scheme?.lowercase() != "content" || uri.authority.isNullOrBlank())
        return IncomingMediaIntent.Rejected("Share a file from a content provider")
    val providerMime = runCatching { resolveMime(uri) }.getOrNull()
    if (isEditableProjectMime(intent.type, providerMime))
        return IncomingMediaIntent.EditableProject(uri)
    if (isHearthMime(intent.type) || isHearthMime(providerMime))
        return IncomingMediaIntent.Rejected("The shared file type does not match a Hearth project")
    val kind = resolveLocalMediaKind(intent.type, providerMime)
    return if (kind == null)
        IncomingMediaIntent.Rejected("Only photo, video, and Hearth project shares are supported")
    else IncomingMediaIntent.Accepted(uri, kind)
}

/** Only Hearth's own MIME may claim a project intent; generic ZIPs are never intercepted. */
internal fun isEditableProjectMime(advertisedMime: String?, providerMime: String?): Boolean {
    val advertised = normalizedMime(advertisedMime)
    val provider = normalizedMime(providerMime)
    val hearth = ProjectBundleFormat.MIMETYPE
    val neutral = setOf(null, "", "*/*", "application/octet-stream", "application/zip", hearth)
    return (advertised == hearth || provider == hearth) &&
        advertised in neutral &&
        provider in neutral
}

private fun isHearthMime(value: String?) = normalizedMime(value) == ProjectBundleFormat.MIMETYPE

private fun normalizedMime(value: String?) = value?.substringBefore(';')?.trim()?.lowercase()

/** Generic senders may use octet-stream; conflicting concrete media types stay rejected. */
internal fun resolveLocalMediaKind(
    advertisedMime: String?,
    providerMime: String?,
): ProjectKind? {
    fun normalized(value: String?) = value?.substringBefore(';')?.trim()?.lowercase()
    fun kind(value: String?) =
        when {
            value?.startsWith("image/") == true -> ProjectKind.PHOTO
            value?.startsWith("video/") == true -> ProjectKind.VIDEO
            else -> null
        }
    val advertised = normalized(advertisedMime)
    val provider = normalized(providerMime)
    if (advertised == ProjectBundleFormat.MIMETYPE || provider == ProjectBundleFormat.MIMETYPE)
        return null
    val fromIntent = kind(advertised)
    val fromProvider = kind(provider)
    if (fromIntent != null && fromProvider != null && fromIntent != fromProvider) return null
    if (fromIntent != null) return fromIntent
    if (advertised !in setOf(null, "", "*/*", "application/octet-stream")) return null
    return fromProvider
}
