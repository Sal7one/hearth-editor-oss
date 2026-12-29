package dev.hearth.core.automation

import kotlinx.serialization.json.*

/** On-device requests use the same MCP validation and cards as a provider. */
object WorkshopShortcut {
    private val verbs = setOf("/play", "/seek", "/export", "/edit")

    fun recognizes(text: String): Boolean = text.trim().substringBefore(' ').lowercase() in verbs

    fun isEdit(text: String) = text.trim().substringBefore(' ').equals("/edit", ignoreCase = true)

    // Select only unambiguous, currently offered choices. The MCP tool checks families,
    // text constraints and standalone timing changes again before producing a local card.
    private fun edit(terms: List<String>, tools: WorkshopToolRegistry): WorkshopCard? {
        if (terms.size !in 1..4) return null
        val requests = terms.map { term ->
            val name = term.substringBefore('=').trim()
            if (name.length !in 1..80) return null
            val result = tools.call("list_presets", buildJsonObject { put("query", name) })
            val choices = result["choices"] as? JsonArray ?: return null
            if ("next_offset" in result) return null
            val item = choices.map { it.jsonObject }.singleOrNull {
                it["id"]?.jsonPrimitive?.content.equals(name, ignoreCase = true) ||
                    it["label"]?.jsonPrimitive?.content.equals(name, ignoreCase = true) ||
                    it["label"]?.jsonPrimitive?.content?.substringBefore(" · ").equals(name, ignoreCase = true)
            } ?: return null
            buildJsonObject {
                put("id", item.getValue("id"))
                if ('=' in term) put("text", term.substringAfter('=').trim())
            }
        }
        return tools.offer("preview_native", buildJsonObject {
            put("choices", JsonArray(requests))
            put("title", "Review edits")
        })
    }

    // Keep the legacy local commands explicit. Plain English is a fallback for users
    // without a provider. Never steal a configured model's turn based on keywords.
    private val spaces = Regex("\\s+")
    private val polite = Regex("^(?:(?:can|could|would) you )?(?:please )?")
    private val thenDelivery = Regex(",? (?:and then|then|and) (?=play|replay|seek|jump|export|save)")
    private val play = Regex(
        "(play|replay|seek|jump|go)(?: (?:back )?(?:it|this|the (?:video|timeline|clip)))?" +
            "(?: (?:from |at |to )?(?:the )?(start|beginning|[0-9:.]+)(?: ?(?:s|sec|seconds?))?)?"
    )
    private val export = Regex(
        "(?:prepare (?:an )?export|export|save)(?: (?:it|this|the (?:photo|video|image|project)))?" +
            "(?: (?:at |as |in |to |for )?(?:an? )?([a-z0-9_-]+|full hd)(?: mp4)?)?"
    )
    private val editVerb = Regex("^(?:apply|add|use|preview)(?: (?:a|an|the))? ")
    private val ramp = Regex(
        "(?:continuous |smooth )?(?:(slow to fast(?: to slow)?|fast to slow(?: to fast)?|pulse|dip) )?(?:speed )?ramp" +
            "(?: (?:at |with )?([0-9]{1,3}) ?(?:%|percent)(?: strength)?)?"
    )
    private val move = Regex("(?:move|put|reorder) (.{1,80}?) (to|before|after|above|below) (.{1,80})")
    private val direction = Regex("move (.{1,80}) (up|down)")

    private enum class Kind { PLAY, SEEK, EXPORT, NATIVE, RAMP, MOVE }
    private data class Intent(val kind: Kind, val value: String, val strength: Int = 75) {
        val edit get() = kind == Kind.NATIVE || kind == Kind.RAMP || kind == Kind.MOVE
    }

    private fun parse(text: String): Intent? {
        play.matchEntire(text)?.let {
            val (verb, whenTo) = it.destructured
            val playing = verb == "play" || verb == "replay"
            if (whenTo.isEmpty() && !playing) return null
            val time = if (whenTo == "start" || whenTo == "beginning") "0" else whenTo
            return Intent(if (playing) Kind.PLAY else Kind.SEEK, time)
        }
        export.matchEntire(text)?.let {
            val format = it.groupValues[1]
            return Intent(Kind.EXPORT, if (format == "full hd") "1080p" else format)
        }
        val item = text.replaceFirst(editVerb, "")
        val curve = when (item) {
            "speed up gradually", "gradually speed up" -> "slow_fast"
            "slow down gradually", "gradually slow down" -> "fast_slow"
            else -> null
        }
        if (curve != null) return Intent(Kind.RAMP, curve)
        ramp.matchEntire(item.replace('-', ' '))?.let {
            val (shape, strength) = it.destructured
            val preset = when (shape) {
                "fast to slow" -> "fast_slow"
                "slow to fast to slow", "pulse" -> "pulse"
                "fast to slow to fast", "dip" -> "dip"
                else -> "slow_fast"
            }
            return Intent(Kind.RAMP, preset, strength.toIntOrNull() ?: 75)
        }
        if (move.matches(text) || direction.matches(text)) return Intent(Kind.MOVE, text)
        if (item != text && item.isNotEmpty() && item.none { it in "/|=" }) return Intent(Kind.NATIVE, item)
        return null
    }

    private fun intents(text: String): List<Intent> {
        if (text.length !in 1..WorkshopCards.MAX_PROMPT) return emptyList()
        val command = text.trim().lowercase().trimEnd('.', '?', '!').replace(spaces, " ")
            .replaceFirst(polite, "").removeSuffix(" please")
        val parts = command.split(thenDelivery, limit = 3)
        val first = parse(parts.first()) ?: return emptyList()
        if (parts.size == 1) return listOf(first)
        if (!first.edit || parts.size != 2) return emptyList()
        val last = parse(parts.last())?.takeUnless { it.edit } ?: return emptyList()
        return listOf(first, last)
    }

    /** Only a routing hint. The live MCP tools must accept the entire request. */
    fun natural(text: String) = intents(text).isNotEmpty()
    fun naturalEdit(text: String) = intents(text).firstOrNull()?.edit == true

    // Positions in chat are one-based. Resolve names only when unique in the current
    // stack. The registry binds the actual native identities to this document revision.
    private fun reorder(text: String, tools: WorkshopToolRegistry): WorkshopCard? {
        val effects = tools.call("inspect_project", buildJsonObject {})["effects"] as? JsonArray ?: return null
        fun position(ref: String): Int? {
            val label = ref.removePrefix("the ").removePrefix("position ").removePrefix("effect ")
                .removeSuffix(" effect").removePrefix("#")
            return when (label) {
                "first", "top" -> 1
                "second" -> 2
                "third" -> 3
                "last", "bottom" -> effects.size
                else -> label.toIntOrNull() ?: effects.indices.singleOrNull {
                    effects[it].jsonObject["label"]?.jsonPrimitive?.content.equals(label, ignoreCase = true)
                }?.plus(1)
            }
        }
        val matches = move.matchEntire(text) ?: direction.matchEntire(text) ?: return null
        val from = position(matches.groupValues[1]) ?: return null
        if (from !in 1..effects.size) return null
        val operation = matches.groupValues[2]
        val to = when (operation) {
            "up" -> from - 1
            "down" -> from + 1
            else -> {
                val dest = position(matches.groupValues[3]) ?: return null
                if (dest !in 1..effects.size || from == dest) return null
                when (operation) {
                    "before", "above" -> if (from < dest) dest - 1 else dest
                    "after", "below" -> if (from > dest) dest + 1 else dest
                    else -> dest
                }
            }
        }
        return tools.offer("reorder_effect", buildJsonObject {
            put("from", from)
            put("to", to)
        })
    }

    /** All-or-nothing. An invalid second request must never leave a partial edit. */
    fun offers(text: String, photo: Boolean, context: JsonObject): List<WorkshopCard> {
        val tools = WorkshopToolRegistry(photo, context)
        if (recognizes(text)) {
            if (isEdit(text)) return listOfNotNull(edit(text.trim().substringAfter(' ', "").split('|'), tools))
            val command = text.trim().lowercase()
            val kind = when (command.substringBefore(' ')) {
                "/play" -> Kind.PLAY
                "/seek" -> Kind.SEEK
                else -> Kind.EXPORT
            }
            return listOfNotNull(delivery(Intent(kind, command.substringAfter(' ', "").trim()), photo, tools))
        }
        return intents(text).map { intent ->
            when (intent.kind) {
                Kind.RAMP -> tools.offer("continuous_speed_ramp", buildJsonObject {
                    put("curve", intent.value)
                    put("strength", intent.strength)
                })
                Kind.MOVE -> reorder(intent.value, tools)
                Kind.NATIVE -> {
                    // Match names such as “Black and white” before considering multiple edits.
                    edit(listOf(intent.value), tools) ?: intent.value.split(" and ", limit = 5)
                        .takeIf { it.size in 2..4 }
                        ?.let { terms -> edit(terms.map { it.replaceFirst(editVerb, "") }, tools) }
                }
                else -> delivery(intent, photo, tools)
            } ?: return emptyList()
        }
    }

    fun offer(text: String, photo: Boolean, context: JsonObject) = offers(text, photo, context).singleOrNull()

    private fun delivery(intent: Intent, photo: Boolean, tools: WorkshopToolRegistry): WorkshopCard? {
        val value = intent.value
        if (intent.kind == Kind.EXPORT) {
            val format = if (photo) {
                when (value) {
                    "" -> "png"
                    "jpeg" -> "jpg"
                    else -> value
                }
            } else when (value) {
                "", "mp4" -> "original"
                "720p" -> "share"
                "1080p" -> "full_hd"
                in workshopExportOptions(false) -> value
                else -> "format_$value"
            }
            return tools.offer("prepare_export", buildJsonObject { put("format", format) })
        }
        if (photo) return null
        val time = value.ifEmpty { "0" }.split(':')
        if (time.size !in 1..3) return null
        var seconds = 0.0
        for ((i, field) in time.withIndex()) {
            if (i != time.lastIndex && field.any { it !in '0'..'9' }) return null
            if (!field.matches(Regex("[0-9]+(?:[.][0-9]+)?"))) return null
            val part = field.toDoubleOrNull() ?: return null
            if (!part.isFinite() || (i > 0 && part >= 60)) return null
            seconds = seconds * 60 + part
        }
        if (!seconds.isFinite()) return null
        return tools.offer("review_playback", buildJsonObject {
            put("seconds", seconds)
            put("play", intent.kind == Kind.PLAY)
        })
    }
}
