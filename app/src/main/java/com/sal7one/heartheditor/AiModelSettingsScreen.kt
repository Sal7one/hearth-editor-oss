package com.sal7one.heartheditor

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.hearth.core.ai.models.D3BenchmarkResult
import dev.hearth.core.ai.models.D3EdgeModel
import dev.hearth.core.ai.models.EmbeddingGemma2Model
import dev.hearth.core.ai.models.Gemma2BackendMode
import dev.hearth.core.ai.models.Gemma2BenchmarkResult
import dev.hearth.core.ai.models.UnlimitedSvgComputeMode
import dev.hearth.core.automation.DecisionCandidate
import dev.hearth.core.automation.DecisionProtocol
import dev.hearth.core.automation.DecisionRequest
import dev.hearth.core.automation.DecisionResult
import dev.hearth.core.automation.WorkshopProvider
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Composable
internal fun AiModelSettingsScreen(
    language: AppLanguage,
    credentials: WorkshopProviderCredentials,
    client: CloudWorkshopClient,
    svgClient: UnlimitedSvgClient,
    layerGenClient: LayerGenClient,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val state by AiModelDownloads.state.collectAsState()
    val app = context.applicationContext
    val copy = remember(language) { LocalAssistantCopy(language) }
    val decisionHelper = remember(app) { CraftAssistantDecision(app) }
    val d3ComputeMode by credentials.d3ComputeMode.collectAsState()
    val gemma2ComputeMode by credentials.gemma2ComputeMode.collectAsState()
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf<CraftAssistantBackend?>(null) }
    var checkJob by remember { mutableStateOf<Job?>(null) }
    val preferred = state.preferredLocalModel(decisionHelper::backendAvailable)
    val d3Modes = remember { UnlimitedSvgComputeMode.selectableModes }
    var requestPermissionFor by rememberSaveable { mutableStateOf<String?>(null) }
    var askedForNotifications by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        requestPermissionFor?.let { name ->
            CraftAssistantBackend.entries.firstOrNull { it.name == name }?.let { backend ->
                AiModelDownloads.start(context, backend, AiModelInput.Download)
            }
        }
        requestPermissionFor = null
    }
    fun download(backend: CraftAssistantBackend) {
        if (Build.VERSION.SDK_INT >= 33 && !askedForNotifications &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedForNotifications = true
            requestPermissionFor = backend.name
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else AiModelDownloads.start(context, backend, AiModelInput.Download)
    }
    val tr = { en: String, ar: String, zh: String -> aiText(language, en, ar, zh) }
    Column(Modifier.fillMaxSize().background(HearthColors.background).safeDrawingPadding().hearthTag("settings.ai_models.screen")) {
        HearthTopBar(
            tr("AI models", "نماذج الذكاء الاصطناعي", "AI 模型"),
            subtitle = tr("On-device and cloud models", "نماذج محلية وسحابية", "本地和云端模型"),
            onBack = onBack,
            backLabel = tr("Back", "رجوع", "返回"),
        )
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                tr("On-device editing", "التحرير على الجهاز", "设备端编辑"),
                style = HearthType.title, color = HearthColors.textPrimary,
            )
            Text(
                tr(
                    "Choose a default for local edits. Tap “Test edits” to try two sample requests without opening your projects.",
                    "اختر النموذج الافتراضي للتحرير المحلي. يختبر زر «اختبار التعديلات» طلبين على جهازك دون فتح مشاريعك.",
                    "选择默认本地模型。“测试编辑”会在此设备上测试两个示例请求，无需打开你的项目。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            state.progress?.let { progress ->
                Column(
                    Modifier.fillMaxWidth().background(HearthColors.surface2, HearthShapes.field).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AiModelProgressIndicator(progress, language)
                    HearthButton(
                        if (progress.verb == "Downloading") tr("Pause (keep progress)", "إيقاف مؤقت (حفظ التقدم)", "暂停（保留进度）")
                        else tr("Cancel model operation", "إلغاء عملية النموذج", "取消模型操作"),
                        { AiModelDownloads.cancel() },
                        variant = HearthButtonVariant.Quiet,
                        enabled = !progress.cancelling,
                    )
                }
            }
            state.message?.let {
                Text(it, style = HearthType.body, color = if (state.failed) HearthColors.warning else HearthColors.textPrimary)
            }
            CraftAssistantBackend.entries.reversed().forEach { backend ->
                val runtime = decisionHelper.backendAvailable(backend)
                val status = state.status(backend)
                val installed = status != CraftAssistantModelStatus.MISSING
                val idle = state.progress == null && requestPermissionFor == null && checking == null
                val canSelect = runtime && installed && idle
                val tag = "settings.ai_models.${backend.name.lowercase()}"
                val mode = if (backend == CraftAssistantBackend.D3_EDGE) d3ComputeMode.name else gemma2ComputeMode.name
                // Results belong to one accelerator and one installation.
                val installing = state.progress?.backend == backend
                var samples by remember(mode, installing) { mutableStateOf<List<LocalEditCheck>?>(null) }
                var d3Benchmark by remember(mode, installing) { mutableStateOf<D3BenchmarkResult?>(null) }
                var gemma2Benchmark by remember(mode, installing) { mutableStateOf<Gemma2BenchmarkResult?>(null) }
                var checkError by remember(mode, installing) { mutableStateOf<String?>(null) }
                var testingEdits by remember { mutableStateOf(false) }

                fun runCheck(edits: Boolean) {
                    if (!canSelect || checking != null) return
                    testingEdits = edits
                    checking = backend
                    checkError = null
                    if (edits) samples = null else {
                        d3Benchmark = null
                        gemma2Benchmark = null
                    }
                    checkJob = scope.launch {
                        try {
                            when {
                                edits -> samples = checkLocalEdits { decisionHelper.rankChoices(it, backend) }
                                backend == CraftAssistantBackend.D3_EDGE ->
                                    d3Benchmark = decisionHelper.benchmarkD3(d3ComputeMode)
                                else -> gemma2Benchmark = decisionHelper.benchmarkGemma2(gemma2ComputeMode)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            checkError = e.message?.take(220)
                                ?: tr("Model test failed.", "تعذّر اختبار النموذج.", "模型测试失败。")
                        } finally {
                            checking = null
                        }
                    }
                }

                Column(
                    Modifier.fillMaxWidth().background(HearthColors.surface2, HearthShapes.field).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) card@{
                    Row(
                        Modifier.fillMaxWidth().hearthTag("$tag.select").selectable(
                            selected = preferred == backend,
                            enabled = canSelect,
                            role = Role.RadioButton,
                            onClick = { AiModelDownloads.select(app, backend) },
                        ),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = preferred == backend, onClick = null, enabled = canSelect)
                        Text(backend.label, style = HearthType.title, color = HearthColors.textPrimary)
                    }
                    Text(
                        copy.capability(backend) + if (backend == CraftAssistantBackend.D3_EDGE)
                            " · 922 MB" else " · 388 MB",
                        style = HearthType.caption, color = HearthColors.textSecondary,
                    )
                    if (!runtime) {
                        Text(copy.incompatible(backend), style = HearthType.body, color = HearthColors.warning)
                        return@card
                    }

                    // Keep the accelerator fixed throughout both sample requests.
                    if (installed && backend == CraftAssistantBackend.D3_EDGE) {
                        Text(
                            tr("Accelerator", "المسرّع الحسابي", "计算加速引擎"),
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                        )
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            d3Modes.forEach { mode ->
                                HearthChip(
                                    mode.shortLabel,
                                    selected = d3ComputeMode == mode,
                                    onClick = { credentials.setD3ComputeMode(mode) },
                                    enabled = idle,
                                )
                            }
                        }
                        Text(
                            when (d3ComputeMode) {
                                UnlimitedSvgComputeMode.AUTO -> tr(
                                    "Choose an available accelerator or use the CPU. Test edits shows which one ran.",
                                    "يختار مسرّعًا متاحًا أو يستخدم المعالج. يعرض اختبار التعديلات ما تم استخدامه.",
                                    "自动选择可用的加速器或使用 CPU。试运行编辑后可查看实际使用的设备。",
                                )
                                UnlimitedSvgComputeMode.CPU_ONLY -> tr(
                                    "Use the CPU only. Try this if GPU requests fail.",
                                    "استخدم المعالج فقط إذا فشلت طلبات معالج الرسومات.",
                                    "仅使用 CPU。GPU 请求失败时可尝试此选项。",
                                )
                                UnlimitedSvgComputeMode.OPENCL_ADRENO -> tr(
                                    "Try OpenCL on compatible Adreno hardware.",
                                    "جرّب OpenCL على أجهزة Adreno المتوافقة.",
                                    "在兼容的 Adreno 设备上尝试 OpenCL。",
                                )
                                else -> tr(
                                    "Try Vulkan on compatible devices.",
                                    "جرّب Vulkan على الأجهزة المتوافقة.",
                                    "在兼容的设备上尝试 Vulkan。",
                                )
                            },
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                        )
                    } else if (installed && backend == CraftAssistantBackend.EMBEDDING_GEMMA) {
                        Text(
                            tr("Accelerator", "المسرّع الحسابي", "计算加速引擎"),
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                        )
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Gemma2BackendMode.entries.forEach { mode ->
                                HearthChip(
                                    mode.shortLabel,
                                    selected = gemma2ComputeMode == mode,
                                    onClick = { credentials.setGemma2ComputeMode(mode) },
                                    enabled = idle,
                                )
                            }
                        }
                        Text(
                            gemma2ComputeMode.detail,
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                        )
                    }

                    Text(
                        when (status) {
                            CraftAssistantModelStatus.MISSING -> tr("Download or import model data", "نزّل بيانات النموذج أو استوردها", "下载或导入模型数据")
                            CraftAssistantModelStatus.PRESENT_UNVERIFIED -> tr("Model files found · verified before use", "تم العثور على الملفات · تُفحص قبل الاستخدام", "找到模型文件 · 使用前校验")
                            CraftAssistantModelStatus.VERIFIED -> tr("Model files verified", "تم التحقق من ملفات النموذج", "模型文件已校验")
                        },
                        style = HearthType.body, color = HearthColors.textPrimary,
                    )

                    if (checking == backend) {
                        HearthProgress(
                            if (testingEdits) tr("Testing photo and video requests…", "جارٍ اختبار طلبَي الصور والفيديو…", "正在测试照片和视频请求…")
                            else tr("Running on-device benchmark…", "جارٍ تشغيل اختبار الأداء…", "正在运行端侧测速…"),
                            null,
                            backend.label,
                        )
                        HearthButton(
                            copy.cancel,
                            { checkJob?.cancel() },
                            variant = HearthButtonVariant.Quiet,
                            compact = true,
                        )
                    }

                    if (status == CraftAssistantModelStatus.MISSING) {
                        val savedPartialMb = state.savedPartialBytes(backend) / 1_000_000L
                        HearthButton(
                            if (savedPartialMb > 0L)
                                tr("Resume download ($savedPartialMb MB saved)", "استئناف التنزيل ($savedPartialMb م.ب محفوظة)", "继续下载（已保存 $savedPartialMb MB）")
                            else tr("Download", "تنزيل", "下载"),
                            { download(backend) },
                            Modifier.fillMaxWidth(),
                            enabled = idle,
                        )
                    } else {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HearthButton(
                                tr("Test edits", "اختبار التعديلات", "测试编辑"),
                                { runCheck(edits = true) },
                                Modifier.weight(1f).hearthTag("$tag.test"),
                                enabled = canSelect,
                                compact = true,
                            )
                            HearthButton(
                                tr("Run Benchmark", "اختبار السرعة", "运行测速"),
                                { runCheck(edits = false) },
                                Modifier.weight(1f).hearthTag("$tag.benchmark"),
                                variant = HearthButtonVariant.Secondary,
                                enabled = canSelect,
                                compact = true,
                            )
                        }
                        checkError?.let { Text(it, style = HearthType.caption, color = HearthColors.warning) }
                        samples?.let { LocalEditResults(it, language, Modifier.hearthTag("$tag.results")) }
                        HearthButton(
                            tr("Verify files", "التحقق من الملفات", "校验文件"),
                            { AiModelDownloads.start(context, backend, AiModelInput.Verify) },
                            Modifier.fillMaxWidth().hearthTag("$tag.verify"),
                            variant = HearthButtonVariant.Quiet,
                            enabled = idle,
                            compact = true,
                        )
                        if (state.failed) HearthButton(
                            tr("Download again", "إعادة التنزيل", "重新下载"),
                            { download(backend) },
                            enabled = idle,
                            variant = HearthButtonVariant.Quiet,
                        )
                    }

                    // Live benchmark results card per model
                    if (backend == CraftAssistantBackend.D3_EDGE) {
                        d3Benchmark?.let { b ->
                            Column(
                                Modifier.fillMaxWidth()
                                    .background(HearthColors.surface1, HearthShapes.field)
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                val gpuTag =
                                    if (b.gpuDevice.isNotBlank() && b.backend != "CPU") " · ${b.gpuDevice}" else ""
                                Text(
                                    "${b.shortBackendLabel}$gpuTag · Vision ${b.visionBackend}",
                                    style = HearthType.label,
                                    color = HearthColors.textPrimary,
                                )
                                val spliceTag = if (b.fastSpliceActive) "Zero-Decode Splice ✓" else "Standard"
                                Text(
                                    "Cold Vision: ${b.visionPassMs.toInt()} ms (enc ${b.visionEncodeMs.toInt()} ms) · Cached: ${b.cachedVisionPassMs.toInt()} ms ($spliceTag)",
                                    style = HearthType.caption,
                                    color = HearthColors.textPrimary,
                                )
                                val memPart =
                                    if (b.backend != "CPU") {
                                        "Text: ${b.textPassMs.toInt()} ms · ${String.format("%.1f", b.tokPerSec)} tok/s · Layers ${b.layersOffloaded}/${b.layersTotal} · GPU ${b.gpuModelMiB.toInt()} MiB"
                                    } else {
                                        "Text: ${b.textPassMs.toInt()} ms · ${String.format("%.1f", b.tokPerSec)} tok/s · ${b.armIsa} · KleidiAI=${if (b.kleidiai) "ON" else "OFF"} · ${b.threads}T"
                                    }
                                Text(
                                    memPart,
                                    style = HearthType.caption,
                                    color = HearthColors.textSecondary,
                                )
                            }
                        }
                    } else if (backend == CraftAssistantBackend.EMBEDDING_GEMMA) {
                        gemma2Benchmark?.let { b ->
                            Column(
                                Modifier.fillMaxWidth()
                                    .background(HearthColors.surface1, HearthShapes.field)
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                val neonTag = if (b.neonActive) "ARM64 NEON ✓" else "Scalar"
                                Text(
                                    "${b.activeBackend} · $neonTag · ${b.perfThreads} Big cores",
                                    style = HearthType.label,
                                    color = HearthColors.textPrimary,
                                )
                                Text(
                                    "Query: ${String.format("%.1f", b.queryMs)} ms · Batch (${b.batchCount}): ${String.format("%.1f", b.batchCandidatesMs)} ms · Cosine: ${String.format("%.1f", b.cosineMicros)} µs",
                                    style = HearthType.caption,
                                    color = HearthColors.textPrimary,
                                )
                                val extra =
                                    buildList {
                                        add("Resident init: ${b.initMs.toInt()} ms")
                                        add("Disk cache: ${b.cachedEntries} vectors")
                                        if (b.fallbackReason.isNotBlank()) add(b.fallbackReason)
                                    }.joinToString(" · ")
                                Text(
                                    extra,
                                    style = HearthType.caption,
                                    color = HearthColors.textSecondary,
                                )
                            }
                        }
                    }

                    if (!installed) Text(
                        when (backend) {
                            CraftAssistantBackend.EMBEDDING_GEMMA -> EmbeddingGemma2Model.fileName
                            CraftAssistantBackend.D3_EDGE -> D3EdgeModel.modelName + "\n" + D3EdgeModel.projectorName
                        },
                        style = HearthType.caption, color = HearthColors.textSecondary,
                    )
                    AiModelDocumentButtons(context, backend, language, idle)
                }
            }
            CloudProviderSettingsCard(language, WorkshopProvider.DEEPSEEK, credentials, client)
            CloudProviderSettingsCard(language, WorkshopProvider.OPENROUTER, credentials, client)
            UnlimitedSvgSettingsCard(language, credentials, svgClient)
            LayerGenSettingsCard(language, credentials, layerGenClient)
        }
    }
}

internal data class LocalEditCheck(
    val instruction: String,
    val expected: DecisionCandidate,
    val selected: DecisionCandidate?,
    val elapsedMs: Long,
    val device: String,
) {
    val matched get() = selected == expected
}

/** Exercise the real choice path without access to a document, model prompt history or media. */
internal suspend fun checkLocalEdits(
    rank: suspend (DecisionRequest) -> DecisionResult,
): List<LocalEditCheck> {
    val keep = DecisionCandidate("keep_current", "Keep the current edit unchanged")
    val mono = DecisionCandidate("mono", "Convert the photo to black and white")
    val slow = DecisionCandidate("slow", "Slow the clip to half speed")
    val photo = DecisionRequest(
        requestId = "settings.photo",
        projectId = "sample-photo",
        baseRevision = "1",
        instruction = "Make this photo black and white.",
        context = buildJsonObject {
            put("width", 1600)
            put("height", 1200)
        },
        candidates = listOf(
            keep,
            DecisionCandidate("crop", "Crop the photo to a square"),
            DecisionCandidate("warm", "Make colors warmer"),
            mono,
        ),
    )
    val video = DecisionRequest(
        requestId = "settings.video",
        projectId = "sample-video",
        baseRevision = "1",
        instruction = "Play this clip at half speed.",
        context = buildJsonObject {
            put("clipDurationTicks", 90000)
            put("ticksPerFrame", 1000)
            put("playheadTicks", 0)
        },
        candidates = listOf(
            keep,
            slow,
            DecisionCandidate("mute", "Mute the clip audio"),
            DecisionCandidate("fast", "Play the clip at double speed"),
        ),
    )
    return listOf(photo to mono, video to slow).map { (request, expected) ->
        kotlin.coroutines.coroutineContext.ensureActive()
        val result = DecisionProtocol.validate(rank(request), request)
        kotlin.coroutines.coroutineContext.ensureActive()
        LocalEditCheck(
            instruction = request.instruction,
            expected = expected,
            selected = request.candidates.firstOrNull { it.id == result.selectedCandidateId },
            elapsedMs = result.elapsedMs,
            device = result.backend.device,
        )
    }
}

@Composable
private fun LocalEditResults(samples: List<LocalEditCheck>, language: AppLanguage, modifier: Modifier) {
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    val score = "${samples.count { it.matched }}/${samples.size}"
    Column(
        modifier.fillMaxWidth().background(HearthColors.surface1, HearthShapes.field).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            tr("Text requests matched · $score", "طلبات النص المتطابقة · $score", "文本请求匹配 · $score"),
            style = HearthType.label,
            color = if (samples.all { it.matched }) HearthColors.success else HearthColors.warning,
        )
        samples.forEach { sample ->
            val selected = sample.selected?.description ?: tr("No suggestion", "بلا اقتراح", "未给出建议")
            Text("“${sample.instruction}”", style = HearthType.caption, color = HearthColors.textSecondary)
            Text(
                "$selected · ${sample.elapsedMs} ms",
                style = HearthType.caption,
                color = if (sample.matched) HearthColors.textPrimary else HearthColors.warning,
            )
            if (!sample.matched) Text(
                tr("Expected", "المتوقع", "预期") + " · " + sample.expected.description,
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        }
        Text(
            samples.map { it.device }.distinct().joinToString(" · "),
            style = HearthType.caption, color = HearthColors.textSecondary,
        )
    }
}

@Composable
private fun AiModelDocumentButtons(
    context: Context,
    backend: CraftAssistantBackend,
    language: AppLanguage,
    enabled: Boolean,
) {
    val tr = { en: String, ar: String, zh: String -> aiText(language, en, ar, zh) }
    var modelFile by rememberSaveable(backend) { mutableStateOf<String?>(null) }
    var projectorFile by rememberSaveable(backend) { mutableStateOf<String?>(null) }
    val model = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            if (backend == CraftAssistantBackend.EMBEDDING_GEMMA)
                AiModelDownloads.start(context, backend, AiModelInput.GemmaDocument(uri))
            else modelFile = uri.toString()
        }
    }
    val projector = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) projectorFile = uri.toString()
    }
    HearthButton(
        if (modelFile == null) tr("Choose model file", "اختر ملف النموذج", "选择模型文件")
        else tr("Model file selected", "تم اختيار ملف النموذج", "已选择模型文件"),
        { model.launch(arrayOf("*/*")) },
        Modifier.fillMaxWidth(), variant = HearthButtonVariant.Quiet, enabled = enabled,
    )
    if (backend == CraftAssistantBackend.D3_EDGE) {
        HearthButton(
            if (projectorFile == null) tr("Choose vision projector", "اختر ملف الرؤية", "选择视觉投影文件")
            else tr("Vision projector selected", "تم اختيار ملف الرؤية", "已选择视觉投影文件"),
            { projector.launch(arrayOf("*/*")) },
            Modifier.fillMaxWidth(), variant = HearthButtonVariant.Quiet, enabled = enabled,
        )
        if (modelFile != null && projectorFile != null) {
            if (modelFile == projectorFile) Text(
                tr(
                    "Choose a different file for the vision projector.",
                    "اختر ملفًا مختلفًا لنموذج الرؤية.",
                    "请为视觉投影选择不同的文件。",
                ),
                style = HearthType.caption, color = HearthColors.warning,
            )
            HearthButton(
                tr("Import both files", "استيراد الملفين", "导入两个文件"),
                { AiModelDownloads.start(context, backend, AiModelInput.D3Documents(
                    android.net.Uri.parse(requireNotNull(modelFile)), android.net.Uri.parse(requireNotNull(projectorFile)),
                )) },
                Modifier.fillMaxWidth(), variant = HearthButtonVariant.Secondary,
                enabled = enabled && modelFile != projectorFile,
            )
        }
    }
}

@Composable
internal fun AiModelProgressIndicator(progress: AiModelProgress, language: AppLanguage) {
    val tr = { en: String, ar: String, zh: String -> aiText(language, en, ar, zh) }
    val status = when {
        progress.cancelling && progress.verb != "Downloading" -> tr("Cancelling…", "جارٍ الإلغاء…", "正在取消…")
        progress.cancelling -> tr("Pausing & saving progress…", "جارٍ الإيقاف المؤقت وحفظ التقدم…", "正在暂停并保存进度…")
        !progress.statusNote.isNullOrBlank() -> progress.statusNote
        progress.percent == 100 || progress.verb == "Verifying" -> tr("Verifying model", "جارٍ التحقق من النموذج", "正在校验模型")
        progress.verb == "Importing" -> tr("Importing model", "جارٍ استيراد النموذج", "正在导入模型")
        else -> tr("Downloading in background…", "جارٍ التنزيل في الخلفية…", "后台下载中…")
    }
    val value = progress.percent?.takeIf { !progress.cancelling && progress.statusNote.isNullOrBlank() && it < 100 }
    val doneMb = progress.doneBytes / 1_000_000L
    val totalMb = progress.totalBytes / 1_000_000L
    val rate = ModelTransferEnvironment.formatRateAndEta(progress.doneBytes, progress.totalBytes, progress.speedBytesPerSec)
    val detail =
        buildString {
            append(progress.backend.label)
            value?.let { append(" · $it%") }
            if (totalMb > 0L) append(" · $doneMb / $totalMb MB")
            if (rate.isNotEmpty()) append(" · $rate")
        }
    HearthProgress(status, value?.div(100f), detail)
}

internal fun aiText(language: AppLanguage, en: String, ar: String, zh: String): String =
    when (language) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }
