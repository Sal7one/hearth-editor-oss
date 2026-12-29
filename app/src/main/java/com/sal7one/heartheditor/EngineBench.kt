package com.sal7one.heartheditor

import android.content.Context
import android.os.Build
import dev.hearth.craft.CraftCommand
import dev.hearth.craft.CraftEdit
import dev.hearth.craft.CraftEngine
import dev.hearth.craft.CraftFrameDigest
import dev.hearth.craft.CraftPreviewCancellation
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** What one engine command did when the bench ran it. */
internal enum class EngineBenchOutcome(val key: String) {
    CHANGED("changed"),        // the engine accepted it and rendered a different picture
    NO_VISIBLE_CHANGE("ran"),   // the engine accepted it; the picture is byte for byte the same
    REFUSED("refused"),         // the engine returned an error, shown in its own words
    DISABLED("disabled"),       // the engine reports it unavailable here, with its reason
    NOT_PREVIEWABLE("skipped"), // needs its own file, job or export action; not run
    NEEDS_INPUT("needs input"), // refused, and its parameters cannot be filled in plainly
    TIMED_OUT("timeout"),
    CRASHED("crashed"),         // the app died while it ran; found on the next start
}

internal data class EngineBenchRow(
    val command: CraftCommand,
    val outcome: EngineBenchOutcome,
    val message: String?,
    val millis: Long?,
    val digest: String?,
    /** The inputs it ran with, when not none. */
    val params: String? = null,
)

internal data class EngineBenchRun(
    val photo: Boolean,
    val total: Int,
    val done: Int,
    val current: String?,
    val rows: List<EngineBenchRow>,
    val baseline: CraftFrameDigest?,
    val finishedAt: String?,
    val error: String?,
)

/**
 * Runs every command an engine reports, through that engine's own preview, on bench media in a
 * folder of its own. Preview edits a throwaway copy inside the engine, so nothing is saved. Every
 * outcome and message is the engine's answer; this code only counts and writes it down.
 */
internal object EngineBench {
    private val _runs = MutableStateFlow<Map<Boolean, EngineBenchRun>>(emptyMap())
    val runs: StateFlow<Map<Boolean, EngineBenchRun>> = _runs

    private const val SIDE = 256
    private const val TIMEOUT_MS = 10_000L

    fun folder(context: Context) = File(context.filesDir, "engine-bench")
    fun report(context: Context) = File(folder(context), "report.json")
    private fun running(context: Context, photo: Boolean) = File(folder(context), if (photo) "running-photo.txt" else "running-video.txt")
    private fun crashed(context: Context, photo: Boolean) = File(folder(context), if (photo) "crashed-photo.txt" else "crashed-video.txt")

    /** Loads the last report so a finished run stays visible, and notes a run the app died in. */
    fun restore(context: Context) {
        if (_runs.value.isNotEmpty()) return
        for (photo in listOf(true, false)) {
            val marker = running(context, photo)
            if (marker.isFile) {
                val id = marker.readText().trim()
                if (id.isNotEmpty()) crashed(context, photo).appendText("$id\n")
                marker.delete()
            }
        }
        val saved = runCatching { Json.parseToJsonElement(report(context).readText()).jsonObject }.getOrNull() ?: return
        val restored = mutableMapOf<Boolean, EngineBenchRun>()
        for (photo in listOf(true, false)) {
            val section = saved[if (photo) "photo" else "video"] as? JsonObject ?: continue
            val rows = (section["commands"] as? JsonArray)?.mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                val bench = item["bench"] as? JsonObject ?: return@mapNotNull null
                fun text(owner: JsonObject, key: String) = (owner[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val command = CraftCommand(
                    text(item, "id") ?: return@mapNotNull null, text(item, "label").orEmpty(),
                    (item["menu"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
                    text(item, "params").orEmpty(), (item["enabled"] as? JsonPrimitive)?.booleanOrNull == true,
                    text(item, "disabledReason"), (item["journal"] as? JsonPrimitive)?.booleanOrNull == true,
                    (item["previewable"] as? JsonPrimitive)?.booleanOrNull == true,
                )
                val outcome = EngineBenchOutcome.entries.firstOrNull { it.key == text(bench, "outcome") } ?: return@mapNotNull null
                EngineBenchRow(command, outcome, text(bench, "message"), (bench["ms"] as? JsonPrimitive)?.longOrNull,
                    text(bench, "sha256"), (bench["params"] as? JsonObject)?.toString())
            }.orEmpty()
            restored[photo] = EngineBenchRun(photo, rows.size, rows.size, null, rows, null, text(section, "finishedAt"), null)
        }
        _runs.value = restored
    }

    private fun text(owner: JsonObject, key: String) = (owner[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    suspend fun run(context: Context, photo: Boolean) = withContext(Dispatchers.Default) {
        val app = context.applicationContext
        val root = File(folder(app), if (photo) "photo" else "video")
        fun publish(run: EngineBenchRun) { _runs.value = _runs.value + (photo to run) }
        publish(EngineBenchRun(photo, 0, 0, "Preparing the bench media", emptyList(), null, null, null))
        val skip = crashed(app, photo).takeIf { it.isFile }?.readLines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        var engine: CraftEngine? = null
        try {
            root.deleteRecursively()
            check(root.mkdirs()) { "Cannot create the bench folder" }
            val media = mutableListOf<File>()
            for (name in if (photo) listOf("still.jpg") else listOf("clip.mp4", "clip-2.mp4")) {
                val target = File(root, name)
                app.assets.open("engine-bench/" + if (photo) "still.jpg" else "clip.mp4").use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
                media += target
            }
            val native = CraftEngine(photo, root.absolutePath)
            engine = native
            native.open(media.first().absolutePath)
            var tick = 0L
            val known = HashMap<String, JsonElement>()
            if (!photo) {
                native.addMedia(media[1].absolutePath)
                // Put the playhead inside the first clip and select it, as a person would before
                // using a clip command. These are session settings in the bench's own copy.
                native.execute("playhead.set", buildJsonObject { put("seconds", 1.0) }.toString())
                val inspection = Json.parseToJsonElement(native.inspect()).jsonObject
                val sequence = inspection["sequence"] as? JsonObject
                tick = (sequence?.get("playhead") as? JsonPrimitive)?.longOrNull ?: 0L
                val first = ((sequence?.get("video") as? JsonArray)?.firstOrNull() as? JsonObject)
                    ?.let { (it["items"] as? JsonArray)?.firstOrNull() as? JsonObject }
                    ?.let { (it["clip"] as? JsonPrimitive)?.longOrNull }
                if (first != null) native.execute("timeline.select", buildJsonObject {
                    put("clips", buildJsonArray { add(first) }); put("linked", true)
                }.toString())
                // Values the inputs for a command can use: the clips, the playhead, one frame.
                fun items(kind: String) = ((sequence?.get(kind) as? JsonArray)?.firstOrNull() as? JsonObject)
                    ?.let { it["items"] as? JsonArray }?.mapNotNull { it as? JsonObject }.orEmpty()
                val pictures = items("video")
                pictures.getOrNull(0)?.get("clip")?.let { known["clip"] = it }
                pictures.getOrNull(1)?.get("clip")?.let { known["clip2"] = it }
                pictures.getOrNull(0)?.get("item")?.let { known["item"] = it }
                items("audio").firstOrNull()?.get("clip")?.let { known["audio"] = it }
                known["playhead"] = JsonPrimitive(tick)
                val rate = (sequence?.get("settings") as? JsonObject)?.get("frame_rate") as? JsonObject
                val num = (rate?.get("num") as? JsonPrimitive)?.longOrNull
                val den = (rate?.get("den") as? JsonPrimitive)?.longOrNull
                if (num != null && den != null && num > 0) known["frame"] = JsonPrimitive(254_016_000_000L * den / num)
            }
            val overrides = runCatching {
                val all = Json.parseToJsonElement(app.assets.open("engine-bench/inputs.json").bufferedReader().use { it.readText() }).jsonObject
                (all[if (photo) "photo" else "video"] as? JsonObject)?.mapValues { it.value.jsonObject }.orEmpty()
            }.getOrDefault(emptyMap())
            val inputs = EngineBenchInputs(photo, known, overrides)
            val revision = Json.parseToJsonElement(native.inspect()).jsonObject["revision"]?.jsonPrimitive?.content?.toULongOrNull()
                ?: error("The engine reported no revision")
            val baseline = native.frameDigest(tick, SIDE)
            val commands = native.commands()
            val rows = mutableListOf<EngineBenchRow>()
            fun progress(current: String?) = publish(EngineBenchRun(photo, commands.size, rows.size, current, rows.toList(), baseline, null, null))
            for (command in commands) {
                progress(command.id)
                rows += when {
                    command.id in skip -> EngineBenchRow(command, EngineBenchOutcome.CRASHED,
                        "The app stopped while this command ran in an earlier bench run, so it is not run again.", null, null)
                    !command.enabled -> EngineBenchRow(command, EngineBenchOutcome.DISABLED, command.disabledReason, null, null)
                    !command.previewable -> EngineBenchRow(command, EngineBenchOutcome.NOT_PREVIEWABLE,
                        "Needs its own file, job or export action, so the bench does not run it.", null, null)
                    else -> {
                        running(app, photo).writeText(command.id)
                        try {
                            attempt(native, photo, command, revision, tick, baseline, inputs)
                        } finally {
                            running(app, photo).delete()
                        }
                    }
                }
            }
            val finished = Instant.now().toString()
            publish(EngineBenchRun(photo, commands.size, rows.size, null, rows.toList(), baseline, finished, null))
            save(app)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Throwable) {
            val previous = _runs.value[photo]
            publish((previous ?: EngineBenchRun(photo, 0, 0, null, emptyList(), null, null, null))
                .copy(current = null, error = failure.message ?: failure.toString()))
        } finally {
            engine?.closeAndAwait()
        }
    }

    /**
     * First with no inputs, as a person tapping the command would. When the engine refuses it or
     * nothing changes, again with inputs built from its own parameter description; the better of
     * the two is kept, with the inputs it used.
     */
    private suspend fun attempt(
        engine: CraftEngine,
        photo: Boolean,
        command: CraftCommand,
        revision: ULong,
        tick: Long,
        baseline: CraftFrameDigest,
        inputs: EngineBenchInputs,
    ): EngineBenchRow {
        val plain = once(engine, photo, command, JsonObject(emptyMap()), revision, tick, baseline)
        if (plain.outcome == EngineBenchOutcome.CHANGED || plain.outcome == EngineBenchOutcome.TIMED_OUT) return plain
        return when (val built = inputs.build(command.id, command.parameters)) {
            is EngineBenchInputs.Result.Params -> {
                val filled = once(engine, photo, command, built.params, revision, tick, baseline)
                val better = rank(filled.outcome) > rank(plain.outcome)
                if (better) filled else plain.copy(message = listOfNotNull(plain.message,
                    "With ${built.params}: ${filled.message ?: label(filled.outcome)}").joinToString(" · "))
            }
            is EngineBenchInputs.Result.NeedsInput ->
                if (plain.outcome == EngineBenchOutcome.REFUSED)
                    plain.copy(outcome = EngineBenchOutcome.NEEDS_INPUT, message = "${built.reason}. The engine said: ${plain.message}")
                else plain
            EngineBenchInputs.Result.Nothing -> plain
        }
    }

    private fun rank(outcome: EngineBenchOutcome) = when (outcome) {
        EngineBenchOutcome.CHANGED -> 3
        EngineBenchOutcome.NO_VISIBLE_CHANGE -> 2
        else -> 1
    }

    private fun label(outcome: EngineBenchOutcome) = when (outcome) {
        EngineBenchOutcome.NO_VISIBLE_CHANGE -> "ran, picture unchanged"
        else -> outcome.key
    }

    private suspend fun once(
        engine: CraftEngine,
        photo: Boolean,
        command: CraftCommand,
        params: JsonObject,
        revision: ULong,
        tick: Long,
        baseline: CraftFrameDigest,
    ): EngineBenchRow = coroutineScope {
        val token = CraftPreviewCancellation(photo)
        var timedOut = false
        val watchdog = launch {
            delay(TIMEOUT_MS)
            timedOut = true
            token.cancel()
        }
        val started = System.nanoTime()
        try {
            val digest = engine.previewDigest(listOf(CraftEdit(command.id, params)), revision, tick, SIDE, token)
            val millis = (System.nanoTime() - started) / 1_000_000
            val changed = digest.sha256 != baseline.sha256
            EngineBenchRow(command, if (changed) EngineBenchOutcome.CHANGED else EngineBenchOutcome.NO_VISIBLE_CHANGE,
                null, millis, digest.sha256, params.takeIf { it.isNotEmpty() }?.toString())
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Throwable) {
            val millis = (System.nanoTime() - started) / 1_000_000
            val used = params.takeIf { it.isNotEmpty() }?.toString()
            if (timedOut) EngineBenchRow(command, EngineBenchOutcome.TIMED_OUT, "No answer within ${TIMEOUT_MS / 1000} s", millis, null, used)
            else EngineBenchRow(command, EngineBenchOutcome.REFUSED, failure.message?.take(400) ?: failure.toString(), millis, null, used)
        } finally {
            watchdog.cancel()
            token.close()
        }
    }

    /** Writes both engines' latest results to report.json, the file scripts/pull-engine-bench.sh reads. */
    private fun save(context: Context) {
        val runs = _runs.value
        val report = buildJsonObject {
            putJsonObject("device") {
                put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
                put("abi", Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
                put("sdk", Build.VERSION.SDK_INT)
            }
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            put("app", "${info.versionName} · installed ${Instant.ofEpochMilli(info.lastUpdateTime)}")
            put("finishedAt", Instant.now().toString())
            for ((photo, run) in runs) putJsonObject(if (photo) "photo" else "video") {
                run.finishedAt?.let { put("finishedAt", it) }
                run.baseline?.let { put("baselineSha256", it.sha256); put("frame", "${it.width}x${it.height} ${it.encoding}") }
                putJsonArray("commands") {
                    run.rows.forEach { row ->
                        addJsonObject {
                            put("id", row.command.id)
                            put("label", row.command.label)
                            putJsonArray("menu") { row.command.menu.forEach { add(it) } }
                            put("params", row.command.parameters)
                            put("enabled", row.command.enabled)
                            row.command.disabledReason?.let { put("disabledReason", it) }
                            put("journal", row.command.journal)
                            put("previewable", row.command.previewable)
                            putJsonObject("bench") {
                                put("outcome", row.outcome.key)
                                if (row.outcome == EngineBenchOutcome.CHANGED || row.outcome == EngineBenchOutcome.NO_VISIBLE_CHANGE)
                                    put("changed", row.outcome == EngineBenchOutcome.CHANGED)
                                row.message?.let { put("message", it) }
                                row.millis?.let { put("ms", it) }
                                row.digest?.let { put("sha256", it) }
                                row.params?.let { put("params", Json.parseToJsonElement(it)) }
                            }
                        }
                    }
                }
            }
        }
        report(context).writeText(report.toString())
    }
}
