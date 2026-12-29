package com.sal7one.heartheditor

import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.hearth.core.automation.*
import dev.hearth.craft.CraftEdit
import dev.hearth.craft.CraftEngine
import dev.hearth.craft.CraftPreviewCancellation
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*

internal data class DemoInput(
    val product: String, val notes: String, val files: List<Uri>, val vertical: Boolean,
    val sound: Boolean, val music: Uri?, val daybreak: Boolean, val local: CraftAssistantBackend?, val cloud: WorkshopCloudModel?,
)

internal data class DemoReview(
    val plan: BragDemo, val movies: List<Boolean>, val frames: List<ImageBitmap>,
    val cues: List<LaunchCue>, val credit: String, val sheet: ImageBitmap,
)

internal data class DemoScreenState(
    val progress: String? = null, val review: DemoReview? = null,
    val saving: Boolean = false, val problem: String? = null,
)

/** One private engine per request. Keep the exact rendered edit alive until Apply or Cancel. */
internal class ProductDemoDirector(
    private val scope: CoroutineScope,
    private val store: CraftProjectStore,
    private val local: CraftAssistantDecision,
    private val cloud: CloudWorkshopClient,
    private val published: (String) -> Unit,
) {
    val screen = MutableStateFlow<DemoScreenState?>(null)
    private var worker: Job? = null
    private var token: CraftPreviewCancellation? = null
    private var requests: Channel<BragDemo?>? = null

    var initialBrief = ""
        private set

    fun open(brief: String = "") {
        if (worker == null) {
            initialBrief = brief.take(3000)
            screen.value = DemoScreenState()
        }
    }

    fun cancel(exit: Boolean) {
        if (screen.value?.saving == true) return
        val job = worker
        if (job == null) { screen.value = if (exit) null else DemoScreenState(); return }
        token?.cancel()
        job.cancel()
        screen.value = if (exit) null else DemoScreenState(progress = "Discarding preview")
    }

    fun revise(plan: BragDemo) = request(plan)
    fun apply() = request(null)

    private fun request(plan: BragDemo?) {
        val state = screen.value ?: return
        if (state.review == null || state.progress != null) return
        screen.value = state.copy(progress = if (plan == null) "Saving product demo" else "Updating the five scenes",
            saving = plan == null, problem = null)
        if (requests?.trySend(plan)?.isSuccess != true) screen.value = state.copy(problem = "Start a fresh review.")
    }

    fun start(input: DemoInput) {
        if (worker != null || screen.value == null || input.files.size !in 1..8 ||
            input.product.isBlank() || input.notes.isBlank() || (input.local != null && input.cloud != null)) return
        val updates = Channel<BragDemo?>(1)
        requests = updates
        val item = CraftProject(UUID.randomUUID().toString(), input.product.trim().take(80) + " · Demo", false, System.currentTimeMillis())
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var owner: CraftEngine? = null
            val ownedCopies = mutableListOf<File>()
            var created = false
            var saved = false
            var problem: String? = null
            try {
                screen.value = DemoScreenState(progress = "Reading product media")
                val cancel = CraftPreviewCancellation(photo = false)
                token = cancel
                val paths = withContext(Dispatchers.IO) {
                    store.beginImport(item)
                    created = true
                    var remaining = 2L * 1024 * 1024 * 1024
                    val staged = (input.files + listOfNotNull(input.music)).map { uri ->
                        ensureActive()
                        require(uri.scheme == "content") { "Choose media through the Android file picker." }
                        val copy = store.copy(uri, item, remaining)
                        ownedCopies.add(copy)
                        remaining -= copy.length()
                        copy.absolutePath
                    }
                    if (input.daybreak && input.music == null) {
                        staged + store.copyDemoMusic(item).also { ownedCopies.add(it) }.absolutePath
                    } else staged
                }
                val folder = withContext(Dispatchers.IO) { store.directory(item.id) }
                val engine = withContext(Dispatchers.IO) { CraftEngine(false, folder.absolutePath).also { owner = it } }
                screen.value = DemoScreenState(progress = "Sampling screenshots and recordings")
                val sources = engine.inspectDemo(paths.take(input.files.size), paths.getOrNull(input.files.size), input.vertical, cancel)
                val movies = sources.movies
                val contactSheet = withContext(Dispatchers.Default) { engine.demoSheet(sources).asImageBitmap() }
                screen.value = DemoScreenState(progress = "Matching the action to its result")
                val plan = when {
                    input.cloud != null -> cloud.productDemo(input.cloud, input.product, input.notes, movies, sources.sheet)
                    input.local != null -> localPlan(input, movies, folder, sources.sheet, item.id, sources.revision)
                    else -> BragDemo.draft(input.product, input.notes, movies)
                }
                val credit = input.cloud?.name ?: input.local?.label ?: "Offline outline"
                var proposed = plan
                var rendered: Pair<DemoReview, CraftEdit>? = null
                while (true) {
                    try {
                        val step = proposed.edit(sources.sequence, movies.size, input.sound)
                        val edit = CraftEdit(step.commandId, step.parameters)
                        val raw = engine.bragStoryboard(step.parameters.toString(), sources.revision)
                        val cues = CraftLaunchReview.read(proposed.story, raw, sources.frame).cues
                        val frames = cues.mapIndexed { index, cue ->
                            ensureActive()
                            screen.value = DemoScreenState(progress = "Rendering scene ${index + 1} of 5")
                            engine.preview(listOf(edit), sources.revision, cue.review, 640, cancel).asImageBitmap()
                        }
                        val review = DemoReview(proposed, movies, frames, cues, credit, contactSheet)
                        rendered = review to edit
                        screen.value = DemoScreenState(review = review)
                    } catch (failure: Exception) {
                        if (failure is CancellationException || rendered == null) throw failure
                        screen.value = DemoScreenState(review = rendered.first,
                            problem = "Could not render that change. The previous preview is still selected.")
                    }
                    val replacement = updates.receive()
                    if (replacement != null) { proposed = replacement; continue }
                    val exact = requireNotNull(rendered).second
                    withContext(NonCancellable) {
                        engine.apply(listOf(exact), sources.revision)
                        withContext(Dispatchers.IO) { store.save(item) }
                        saved = true
                    }
                    break
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = failure.message?.take(180) ?: "Could not build a demo. Check your files and try again."
            } finally {
                updates.close()
                requests = null
                val current = token
                token = null
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { current?.close() }
                    val closed = runCatching { owner?.closeAndAwait() }.isSuccess
                    if (closed && created && !saved) {
                        runCatching { store.discardDemoImport(item, ownedCopies) }.onFailure {
                            problem = "Check the interrupted import in your library."
                        }
                    }
                }
                worker = null
                screen.value = if (saved || screen.value == null) null else DemoScreenState(problem = problem)
            }
            if (saved && scope.isActive) published(item.id)
        }
        worker = job
        job.start()
    }

    private suspend fun localPlan(
        input: DemoInput, movies: List<Boolean>, folder: File, sheet: ByteArray,
        project: String, revision: ULong,
    ): BragDemo {
        val backend = requireNotNull(input.local)
        val file = File(folder, "director.png")
        val base = BragDemo.draft(input.product, input.notes, movies)
        val captions = BragDemo.lines(input.notes)
        val rows = movies.mapIndexed { i, video ->
            DecisionCandidate("row${i+1}", "Row ${i+1} from the top, " + if (video) "screen recording" else "screenshot")
        }
        val brief = input.product.take(80) + " — " + input.notes.take(2100)
        suspend fun pick(goal: String, choices: List<DecisionCandidate>): String? {
            currentCoroutineContext().ensureActive()
            val request = DecisionRequest(requestId = UUID.randomUUID().toString(), projectId = project,
                baseRevision = revision.toString(), instruction = "$goal. Use the real product flow. Brief: $brief",
                context = buildJsonObject { put("sheet", "Each row is one source. Columns show early, middle and late frames.") },
                candidates = choices + DecisionCandidate("keep_current","Cannot verify this from the supplied screens."))
            return local.rankDemo(request, backend, file)
        }
        try {
            withContext(Dispatchers.IO) { file.writeBytes(sheet) }
            val sources = base.sources.toMutableList()
            val beats = base.beats.toMutableList()
            val moments = base.moments.toMutableList()
            for (i in 1..3) {
                val role = BragDemo.roles[i]
                if (movies.size > 1) {
                    val id = pick("Choose the row that shows the $role", rows)
                    sources[i] = rows.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.plus(1)
                        ?: error("No clear $role. Try the offline outline and choose the shot yourself.")
                }
                if (movies[sources[i]-1]) {
                    val windows = listOf("early", "middle", "late").mapIndexed { n, label ->
                        DecisionCandidate("sample$n", "Column ${n+1} from the left, $label in the recording")
                    }
                    val moment = pick("Which sample in row ${sources[i]} best shows the $role?", windows)
                    windows.indexOfFirst { it.id == moment }.takeIf { it >= 0 }?.let { moments[i] = it }
                }
                if (captions.size > 1) {
                    val choices = captions.mapIndexed { n, line -> DecisionCandidate("line$n", line) }
                    val match = pick("Which supplied line describes the $role on row ${sources[i]}?", choices)
                    choices.firstOrNull { it.id == match }?.let { beats[i] = it.description }
                }
            }
            sources[0] = sources[3]
            sources[4] = sources[3]
            moments[0] = moments[3]
            moments[4] = moments[3]
            val style = local.rankChoices(BragStory(beats,base.style).request(project,revision,UUID.randomUUID().toString()),backend)
                .selectedCandidateId?.takeIf { it in BragStory.styles } ?: base.style
            return base.copy(sources = sources, moments = moments, beats = beats, style = style)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { file.delete() }
        }
    }
}
