package dev.hearth.core.automation

import dev.hearth.core.model.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
enum class WorkshopProvider(val label: String) {
    LOCAL("On device"),
    DEEPSEEK("DeepSeek"),
    OPENROUTER("OpenRouter");

    val isCloud: Boolean
        get() = this != LOCAL
}

@Serializable
enum class WorkshopAuthor {
    USER,
    HEARTH,
    LOCAL_MODEL,
    DEEPSEEK,
    OPENROUTER,
}

@Serializable
enum class WorkshopCrop(val wireId: String) {
    KEEP("none"),
    SQUARE("square"),
    LEFT("left"),
    RIGHT("right"),
    TOP("top"),
    BOTTOM("bottom"),
}

@Serializable
enum class WorkshopLook(val wireId: String, val film: CraftFilmLook? = null) {
    BLACK_WHITE("black_white"),
    INVERT("invert"),
    TEAL_ORANGE(CraftFilmLook.TEAL_ORANGE),
    WARM_FILM(CraftFilmLook.WARM_FILM),
    COOL_BLUE(CraftFilmLook.COOL_BLUE),
    BLEACH_BYPASS(CraftFilmLook.BLEACH_BYPASS),
    FADED_MATTE(CraftFilmLook.FADED_MATTE),
    MONOCHROME(CraftFilmLook.MONOCHROME),
    GOLDEN_HOUR(CraftFilmLook.GOLDEN_HOUR),
    NIGHT(CraftFilmLook.NIGHT);

    constructor(film: CraftFilmLook) : this(film.wireId, film)

    fun acceptsIntensity(intensity: Int) = if (film == null) intensity == 100 else intensity in 1..200
}

@Serializable data class WorkshopChoice(val label: String, val reply: String)

/** The renderer owns the controls and the actions attached to each template. */
@Serializable
sealed interface WorkshopCard {
    val title: String

    @Serializable
    @SerialName("photo_recipe")
    data class Photo(override val title: String, val monochrome: Boolean, val crop: WorkshopCrop) :
        WorkshopCard

    @Serializable
    @SerialName("timeline_recipe")
    data class Timeline(
        override val title: String,
        val look: WorkshopLook,
        val from: Double,
        val to: Double,
        val intensity: Int = 100,
    ) : WorkshopCard

    @Serializable
    @SerialName("choice_menu")
    data class Choices(
        override val title: String,
        val options: List<WorkshopChoice>,
        val starterIds: List<String> = emptyList(),
    ) : WorkshopCard

    @Serializable
    @SerialName("launch_story")
    data class Launch(override val title: String, val story: BragStory? = null) : WorkshopCard

    @Serializable
    @SerialName("edit_request")
    data class Request(override val title: String, val instruction: String) : WorkshopCard

    @Serializable
    @SerialName("native_preview")
    data class Native(
        override val title: String,
        val photo: Boolean,
        val target: String,
        val choices: List<WorkshopNativeChoice>,
    ) : WorkshopCard

    /** Native indices and effect kinds are bound locally to the reviewed selection. */
    @Serializable
    @SerialName("timeline_operation")
    data class TimelineOp(
        override val title: String,
        val target: String,
        val kind: String,
        val curve: String? = null,
        val strength: Int? = null,
        val from: Int? = null,
        val to: Int? = null,
        val fromEffect: String? = null,
        val toEffect: String? = null,
    ) : WorkshopCard {
        fun matches(context: JsonObject): Boolean =
            WorkshopCards.accepts(this, false) && WorkshopTimelineOps.from(false, context)?.matches(this) == true

        /** Call only after checking the current selection. Document IDs never come from a provider. */
        fun operation(clip: Long, sequence: Long): JsonObject {
            require(clip > 0 && sequence > 0 && WorkshopCards.accepts(this, false))
            return buildJsonObject {
                put("kind", kind)
                put("clip", clip)
                put("sequence", sequence)
                if (kind == "retime") {
                    put("curve", curve)
                    put("strength", strength)
                } else {
                    put("from", from)
                    put("to", to)
                    put("fromEffect", fromEffect)
                    put("toEffect", toEffect)
                }
            }
        }
    }

    @Serializable
    @SerialName("review_playback")
    data class Playback(
        override val title: String,
        val target: String,
        val seconds: Double,
        val play: Boolean,
    ) : WorkshopCard

    @Serializable
    @SerialName("prepare_export")
    data class Export(
        override val title: String,
        val target: String,
        val photo: Boolean,
        val format: String,
    ) : WorkshopCard

    @Serializable
    @SerialName("edit_workflow")
    data class Workflow(
        override val title: String,
        val photo: Boolean,
        val recipe: CraftEditRecipe? = null,
    ) : WorkshopCard
}

/** A tap returns the rendered card ID and declared inputs. It carries no engine command. */
sealed interface WorkshopAction {
    data class Photo(val monochrome: Boolean, val crop: WorkshopCrop) : WorkshopAction

    data class Timeline(
        val look: WorkshopLook,
        val from: Double,
        val to: Double,
        val intensity: Int = 100,
    ) : WorkshopAction

    data class Reply(val option: Int) : WorkshopAction

    data class Starter(val title: String, val recipe: CraftEditRecipe) : WorkshopAction

    data class Launch(val story: BragStory, val auto: Boolean) : WorkshopAction

    data class Request(val instruction: String) : WorkshopAction

    data object Native : WorkshopAction

    data object TimelineOp : WorkshopAction

    data object Playback : WorkshopAction

    data object Export : WorkshopAction

    data class Workflow(val recipe: CraftEditRecipe, val confirmVector: Boolean = false) : WorkshopAction
}

@Serializable data class WorkshopAppliedStep(val label: String, val enabled: Boolean)

@Serializable
data class WorkshopAppliedEdit(
    val atEpochMs: Long,
    val steps: List<WorkshopAppliedStep>,
    val recipe: CraftEditRecipe? = null,
    val cardMessageId: Long? = null,
    val cardIndex: Int? = null,
) {
    init {
        require(atEpochMs >= 0 && steps.size in 1..32 && steps.any { it.enabled })
        require(steps.all { it.label.isNotBlank() && it.label.length <= 256 })
        require(
            (cardMessageId == null && cardIndex == null) ||
                (cardMessageId != null &&
                    cardMessageId > 0 &&
                    cardIndex != null &&
                    cardIndex in 0..1)
        )
    }
}

@Serializable
data class WorkshopMessage(
    val id: Long,
    val author: WorkshopAuthor,
    val text: String,
    val provider: WorkshopProvider? = null,
    val cards: List<WorkshopCard> = emptyList(),
    val modelName: String? = null,
    val workflows: List<WorkshopCard.Workflow> = emptyList(),
    val applied: WorkshopAppliedEdit? = null,
) {
    val interactiveCards: List<WorkshopCard>
        get() = cards + workflows
}

@Serializable
data class WorkshopTranscript(
    val version: Int = 1,
    val messages: List<WorkshopMessage> = emptyList(),
)

data class WorkshopReply(val text: String, val cards: List<WorkshopCard>)

object WorkshopCards {
    const val TOOL = "show_ui"
    const val MAX_MESSAGES = 80
    const val MAX_PROMPT = 4096
    const val MAX_REPLY = 12_000
    private const val MAX_CARD_BYTES = 16_384
    private const val MAX_TITLE = 100
    private const val MAX_SECONDS = 86_400.0

    fun readReply(message: JsonObject, photo: Boolean): WorkshopReply? {
        val text = (message["content"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.take(MAX_REPLY)?.ifBlank { null }
        val cards = ArrayList<WorkshopCard>(2)
        val fallbacks = ArrayList<String>(2)
        val calls = message["tool_calls"] as? JsonArray ?: JsonArray(emptyList())
        calls.take(2).forEach { call ->
            val function = (call as? JsonObject)?.get("function") as? JsonObject ?: return@forEach
            if (function.string("name", 40) != TOOL) return@forEach
            val raw =
                (function["arguments"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: return@forEach
            if (raw.length > MAX_CARD_BYTES || raw.encodeToByteArray().size > MAX_CARD_BYTES)
                return@forEach
            val args =
                runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                    ?: return@forEach
            val card = readCard(args, photo)
            if (card != null) cards += card else args.string("fallback", 512)?.let(fallbacks::add)
        }
        val words =
            listOfNotNull(text, fallbacks.joinToString("\n\n").takeIf(String::isNotBlank))
                .joinToString("\n\n")
        if (words.isBlank() && cards.isEmpty()) return null
        val fullWorkflow =
            cards.filterIsInstance<WorkshopCard.Workflow>().maxByOrNull {
                it.recipe?.steps?.size ?: 0
            }
        return WorkshopReply(words.take(MAX_REPLY), fullWorkflow?.let(::listOf) ?: cards)
    }

    fun accepts(card: WorkshopCard, photo: Boolean): Boolean =
        when (card) {
            is WorkshopCard.Launch -> !photo && card.story?.valid() != false
            is WorkshopCard.Photo -> photo
            is WorkshopCard.Timeline ->
                !photo && validRange(card.from, card.to) && card.look.acceptsIntensity(card.intensity)
            is WorkshopCard.Choices ->
                if (card.starterIds.isNotEmpty()) {
                    card.options.isEmpty() &&
                        card.starterIds.size in 2..4 &&
                        card.starterIds.distinct().size == card.starterIds.size &&
                        card.starterIds.all { it in starters(photo) }
                } else {
                    card.options.size in 2..4 &&
                        card.options.distinctBy { it.label }.size == card.options.size &&
                        card.options.all {
                            it.label.isNotBlank() &&
                                it.label.length <= 70 &&
                                it.reply.isNotBlank() &&
                                it.reply.length <= 480
                        }
                }
            is WorkshopCard.Request ->
                card.instruction.isNotBlank() && card.instruction.length <= MAX_PROMPT
            is WorkshopCard.Native -> card.photo == photo && card.validSelection()
            is WorkshopCard.TimelineOp -> !photo && card.validOperation()
            is WorkshopCard.Playback ->
                !photo && card.target.validHandoffTarget() && validRange(card.seconds, MAX_SECONDS)
            is WorkshopCard.Export ->
                card.photo == photo && card.target.validHandoffTarget() &&
                    card.format in workshopExportOptions(photo)
            is WorkshopCard.Workflow ->
                card.photo == photo &&
                    (card.recipe == null || (card.recipe.kind == MediaProjectKind.PHOTO) == photo)
        } && card.title.isNotBlank() && card.title.length <= MAX_TITLE

    fun validRange(from: Double, to: Double): Boolean =
        from.isFinite() && to.isFinite() && from >= 0 && to > from && to <= MAX_SECONDS

    internal fun starters(photo: Boolean): List<String> =
        CraftStarterTemplate.entries
            .filter { (it.recipe.kind == MediaProjectKind.PHOTO) == photo }
            .map { it.id }

    internal fun readCard(args: JsonObject, photo: Boolean): WorkshopCard? {
        val data = args["data"] as? JsonObject ?: return null
        val title = data.string("title", MAX_TITLE) ?: return null
        val card =
            when (args.string("template", 40)) {
                "photo_recipe" -> {
                    val mono =
                        (data["monochrome"] as? JsonPrimitive)
                            ?.takeUnless { it.isString }
                            ?.booleanOrNull ?: return null
                    val crop =
                        WorkshopCrop.entries.firstOrNull { it.wireId == data.string("crop", 30) }
                            ?: return null
                    WorkshopCard.Photo(title, mono, crop)
                }
                "timeline_recipe" -> {
                    val fields = setOf("title", "look", "from_seconds", "to_seconds")
                    if (data.keys != fields && data.keys != fields + "intensity") return null
                    val look =
                        WorkshopLook.entries.firstOrNull { it.wireId == data.string("look", 30) }
                            ?: return null
                    val from = data.number("from_seconds") ?: return null
                    val to = data.number("to_seconds") ?: return null
                    val intensity = if ("intensity" in data) {
                        if (look.film == null) return null
                        (data["intensity"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                            ?: return null
                    } else 100
                    WorkshopCard.Timeline(title, look, from, to, intensity)
                }
                "choice_menu" -> {
                    if (data.keys != setOf("title", "options")) return null
                    val options = data["options"] as? JsonArray ?: return null
                    if (options.size !in 2..4) return null
                    val mapped = options.map { value ->
                        val option = value as? JsonObject ?: return null
                        if (option.keys != setOf("label", "reply")) return null
                        WorkshopChoice(
                            option.string("label", 70) ?: return null,
                            option.string("reply", 480) ?: return null,
                        )
                    }
                    WorkshopCard.Choices(title, mapped)
                }
                "starter_menu" -> {
                    if (data.keys != setOf("title", "starters")) return null
                    val ids = data["starters"] as? JsonArray ?: return null
                    if (ids.size !in 2..4) return null
                    WorkshopCard.Choices(
                        title,
                        emptyList(),
                        ids.map {
                            (it as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                        },
                    )
                }
                "launch_story" -> {
                    if (photo || args.keys.any { it !in setOf("template", "data", "fallback") }) return null
                    WorkshopCard.Launch(title, BragStory.read(data) ?: return null)
                }
                "edit_request" ->
                    WorkshopCard.Request(
                        title,
                        data.string("instruction", MAX_PROMPT) ?: return null,
                    )
                "edit_workflow" ->
                    readRecipe(data, photo)?.let { WorkshopCard.Workflow(title, photo, it) }
                        ?: return null
                else -> return null
            }
        return card.takeIf { accepts(it, photo) }
    }

    private fun readRecipe(data: JsonObject, photo: Boolean): CraftEditRecipe? =
        runCatching {
                if (data.keys != setOf("title", "steps")) return null
                val rows = data["steps"] as? JsonArray ?: return null
                if (rows.size !in 1..CraftEditRecipe.MAX_STEPS) return null
                val kind = if (photo) MediaProjectKind.PHOTO else MediaProjectKind.VIDEO
                CraftEditRecipe(
                    rows.map { value ->
                        val row = value as? JsonObject ?: return null
                        if (
                            row.keys.any {
                                it !in
                                    setOf(
                                        "tool",
                                        "amount",
                                        "option",
                                        "from_seconds",
                                        "to_seconds",
                                        "text",
                                    )
                            }
                        )
                            return null
                        val tool =
                            CraftRecipeTool.entries.singleOrNull {
                                it.kind == kind && it.wireId == row.string("tool", 40)
                            } ?: return null
                        fun time(key: String): Long? =
                            (row[key] as? JsonPrimitive)
                                ?.takeUnless { it.isString }
                                ?.content
                                ?.let(CraftRecipeTime::parseSeconds)
                        val range =
                            if (photo) {
                                if ("from_seconds" in row || "to_seconds" in row) return null
                                null
                            } else
                                CraftRecipeRange(
                                    if ("from_seconds" in row) time("from_seconds") ?: return null
                                    else 0,
                                    if ("to_seconds" in row && row["to_seconds"] != JsonNull)
                                        time("to_seconds") ?: return null
                                    else null,
                                )
                        if ("amount" in row && row.number("amount") == null) return null
                        if ("option" in row && row.string("option", 35) == null) return null
                        if ("text" in row && row.string("text", 160) == null) return null
                        CraftRecipeStep(
                            tool,
                            row.number("amount"),
                            row.string("option", 35),
                            range,
                            row.string("text", 160),
                        )
                    }
                )
            }
            .getOrNull()

    private fun JsonObject.string(key: String, max: Int): String? =
        (get(key) as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.trim()
            ?.takeIf { it.length in 1..max }

    private fun JsonObject.number(key: String): Double? =
        (get(key) as? JsonPrimitive)
            ?.takeUnless { it.isString }
            ?.doubleOrNull
            ?.takeIf { it.isFinite() }
}
