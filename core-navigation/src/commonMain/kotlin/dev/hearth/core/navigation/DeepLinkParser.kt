package dev.hearth.core.navigation

/** Parses navigation only. It can never request a download, upload, export or edit. */
object DeepLinkParser {
    fun parse(raw: String): DeepLinkResult =
        runCatching {
                require(
                    raw.length in 1..4096 && raw.none { it.isISOControl() || it.isWhitespace() }
                ) {
                    "Invalid link length or characters"
                }
                require(raw.startsWith("hearth://") && '#' !in raw) { "Unsupported Hearth link" }
                val value = raw.removePrefix("hearth://")
                val path = value.substringBefore('?').split('/')
                require(
                    path.none {
                        it.isBlank() ||
                            it == "." ||
                            it == ".." ||
                            '%' in it ||
                            '@' in it ||
                            ':' in it
                    }
                ) {
                    "Invalid destination"
                }
                val query = if ('?' in value) parseQuery(value.substringAfter('?')) else emptyMap()
                val destination =
                    when (path.first()) {
                        "project" -> {
                            require(
                                path.size == 3 &&
                                    Regex(
                                            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
                                        )
                                        .matches(path[1])
                            ) {
                                "Invalid project ID"
                            }
                            require(query.keys.all { it == "panel" }) { "Unknown project argument" }
                            val screen =
                                when (path[2]) {
                                    "photo" ->
                                        when (query["panel"]) {
                                            null -> Screen.PHOTO
                                            "crop" -> Screen.PHOTO_CROP
                                            "layers" -> Screen.PHOTO_LAYERS
                                            "compare" -> Screen.PHOTO_COMPARE
                                            "export" -> Screen.PHOTO_EXPORT
                                            "video" -> Screen.PHOTO_TO_VIDEO
                                            else -> error("Unknown photo panel")
                                        }
                                    "video" ->
                                        when (query["panel"]) {
                                            null -> Screen.VIDEO
                                            "audio" -> Screen.AUDIO_SELECTED
                                            "overlay" -> Screen.OVERLAY_SELECTED
                                            "text" -> Screen.TEXT_SELECTED
                                            "add-media" -> Screen.ADD_MEDIA
                                            "clip-audio" -> Screen.VIDEO_CLIP_AUDIO
                                            "export" -> Screen.EXPORT
                                            else -> error("Unknown video panel")
                                        }
                                    else -> error("Unknown workspace")
                                }
                            Destination(screen, path[1])
                        }
                        "intake" -> {
                            require(path.size == 1 && query.keys == setOf("url")) {
                                "Intake requires one URL"
                            }
                            require(isWebUrl(query.getValue("url"))) {
                                "Expected an HTTP or HTTPS URL"
                            }
                            Destination(Screen.LINK_INTAKE)
                        }
                        else -> {
                            require(path.size == 1 && query.isEmpty()) {
                                "Unknown destination arguments"
                            }
                            Destination(
                                when (path.first()) {
                                    "home" -> Screen.HOME
                                    "agents" -> Screen.AGENTIC_STUDIO
                                    "library" -> Screen.LIBRARY
                                    "jobs" -> Screen.JOBS
                                    "settings" -> Screen.SETTINGS
                                    "templates" -> Screen.TEMPLATES
                                    "workflows" -> Screen.WORKFLOWS
                                    else -> error("Unknown destination")
                                }
                            )
                        }
                    }
                DeepLinkResult.Accepted(DeepLink(destination, query["url"]))
            }
            .getOrElse { DeepLinkResult.Rejected(it.message ?: "Invalid Hearth link") }

    fun sharedUrl(raw: String): DeepLinkResult =
        // A share sheet may add padding spaces, but trimming all whitespace would also turn
        // a control-delimited message into an apparently valid single URL.
        if (raw.length <= 4096 && isWebUrl(raw.trim(' ')))
            DeepLinkResult.Accepted(DeepLink(Destination(Screen.LINK_INTAKE), raw.trim(' ')))
        else DeepLinkResult.Rejected("Share one HTTP or HTTPS link")

    private fun isWebUrl(value: String): Boolean {
        if (value.length !in 1..4096 || value.any { it.isWhitespace() || it.isISOControl() })
            return false
        val rest =
            when {
                value.startsWith("https://", true) -> value.drop(8)
                value.startsWith("http://", true) -> value.drop(7)
                else -> return false
            }
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (
            authority.isBlank() ||
                '@' in authority ||
                '\\' in value ||
                '#' in value ||
                authority.count { it == ':' } > 1
        )
            return false
        val host = authority.substringBefore(':')
        if (
            host.length > 253 ||
                host.split('.').any {
                    !Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?").matches(it)
                }
        )
            return false
        if (':' in authority) {
            val port = authority.substringAfter(':')
            if (
                port.isEmpty() ||
                    port.any { it !in '0'..'9' } ||
                    port.toIntOrNull()?.let { it in 1..65535 } != true
            )
                return false
        }
        // Validate the bytes represented by escapes without normalizing or decoding the URL
        // handed to intake. In particular, an invalid UTF-8 escape must not become a replacement
        // character in a downstream parser while our navigation layer retains different bytes.
        val utf8 = ArrayList<Byte>(value.length)
        var offset = 0
        while (offset < value.length) {
            if (value[offset] == '%') {
                if (
                    offset + 2 >= value.length ||
                        !value.substring(offset + 1, offset + 3).all(::isHexDigit)
                )
                    return false
                val byte = value.substring(offset + 1, offset + 3).toInt(16)
                if (byte < 0x20 || byte == 0x7f) return false
                utf8 += byte.toByte()
                offset += 3
            } else {
                val character = value[offset]
                val end =
                    when {
                        character.code in 0xD800..0xDBFF -> {
                            if (
                                offset + 1 >= value.length ||
                                    value[offset + 1].code !in 0xDC00..0xDFFF
                            )
                                return false
                            offset + 2
                        }
                        character.code in 0xDC00..0xDFFF -> return false
                        else -> offset + 1
                    }
                value.substring(offset, end).encodeToByteArray().forEach { utf8 += it }
                offset = end
            }
        }
        val decoded =
            runCatching { utf8.toByteArray().decodeToString(throwOnInvalidSequence = true) }
                .getOrNull() ?: return false
        return decoded.none(Char::isISOControl)
    }

    private fun parseQuery(raw: String): Map<String, String> {
        require(raw.isNotEmpty()) { "Empty query" }
        val result = mutableMapOf<String, String>()
        raw.split('&').forEach { pair ->
            require(pair.count { it == '=' } == 1) { "Malformed argument" }
            val name = decode(pair.substringBefore('='))
            val value = decode(pair.substringAfter('='))
            require(name.isNotEmpty() && value.isNotEmpty() && name !in result) {
                "Empty or duplicate argument"
            }
            result[name] = value
        }
        return result
    }

    private fun decode(value: String): String {
        val bytes = mutableListOf<Byte>()
        var index = 0
        while (index < value.length) {
            val character = value[index]
            if (character == '%') {
                require(index + 2 < value.length) { "Incomplete escape" }
                val hex = value.substring(index + 1, index + 3)
                require(hex.all(::isHexDigit)) { "Invalid escape" }
                val byte = hex.toInt(16)
                bytes += byte.toByte()
                index += 3
            } else {
                require(character.code < 128 && character != '+') { "Encode special characters" }
                bytes += character.code.toByte()
                index++
            }
        }
        return bytes.toByteArray().decodeToString(throwOnInvalidSequence = true).also {
            require(it.none(Char::isISOControl)) { "Control character in argument" }
        }
    }

    private fun isHexDigit(value: Char) =
        value in '0'..'9' || value in 'a'..'f' || value in 'A'..'F'
}
