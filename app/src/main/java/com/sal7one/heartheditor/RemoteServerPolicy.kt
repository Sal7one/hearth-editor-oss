package com.sal7one.heartheditor

import java.net.HttpURLConnection
import java.net.URI

/** Both values must be the saved form of the base URL, including any tenant path. */
internal fun canReuseServerKey(savedUrl: String?, requestedUrl: String): Boolean =
    requestedUrl.isNotBlank() && savedUrl == requestedUrl

internal fun remoteServerBase(url: String): URI {
    val uri = runCatching { URI(url) }.getOrNull()
    require(
        uri != null && uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
            (uri.port == -1 || uri.port in 1..65535)
    ) { "Enter an HTTP or HTTPS server address without credentials, query or fragment." }
    return uri
}

/** A returned image link may be absolute. Keep requests on the selected server. */
internal fun resolveLayerGenUrl(baseUrl: String, relativeOrAbsolute: String): String {
    val base = remoteServerBase(baseUrl.trim().trimEnd('/') + "/")
    val resolved = runCatching { base.resolve(relativeOrAbsolute.replace(" ", "%20")) }.getOrNull()
    require(
        resolved != null && resolved.scheme.equals(base.scheme, ignoreCase = true) &&
            resolved.rawAuthority.equals(base.rawAuthority, ignoreCase = true) &&
            resolved.rawUserInfo == null && resolved.rawFragment == null
    ) { "LayerGen returned an invalid link or a link to another server." }
    return resolved.toString()
}

/** Never let a redirect re-route a token or uploaded pixels to another origin. */
internal fun openRemoteServerConnection(endpoint: String): HttpURLConnection {
    val uri = URI(endpoint)
    require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.rawUserInfo == null)
    return (uri.toURL().openConnection() as HttpURLConnection).apply { instanceFollowRedirects = false }
}
