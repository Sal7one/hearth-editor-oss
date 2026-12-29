package com.sal7one.heartheditor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import dev.hearth.craft.CraftEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * The Engine bench: run every command each Rust engine reports, on bench media, and see what the
 * engine answered. Tap a command to switch it off for this run of the app; a feature that still
 * works with its command switched off is not being done by the engine.
 */
@Composable
internal fun EngineBenchScreen(language: AppLanguage, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runs by EngineBench.runs.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var switched by remember { mutableStateOf(CraftEngine.switchedOff) }
    var showCalls by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { EngineBench.restore(context.applicationContext) }
    val tr = { en: String, ar: String, zh: String -> aiText(language, en, ar, zh) }
    fun start(photo: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try { EngineBench.run(context.applicationContext, photo) } finally { busy = false }
        }
    }
    val rows = runs.values.flatMap { run -> run.rows.map { run.photo to it } }
        .filter { (_, row) -> query.isBlank() || row.command.id.contains(query, true) || row.command.label.contains(query, true) }
    Column(Modifier.fillMaxSize().background(HearthColors.background).safeDrawingPadding().hearthTag("settings.engine_bench.screen")) {
        HearthTopBar(
            tr("Engine bench", "اختبار المحركات", "引擎测试台"),
            subtitle = tr("Every Rust engine command, run on this phone", "كل أوامر محركات Rust على هذا الهاتف", "在本机运行每个 Rust 引擎命令"),
            onBack = onBack,
            backLabel = tr("Back", "رجوع", "返回"),
        )
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    tr("Each command runs in the engine's own preview, on test media in a separate folder. Nothing is saved to your projects.",
                        "يعمل كل أمر في معاينة المحرك نفسه على وسائط اختبار في مجلد منفصل. لا يُحفظ شيء في مشاريعك.",
                        "每个命令都在引擎自己的预览中、在单独文件夹的测试素材上运行。不会保存到你的项目。"),
                    style = HearthType.caption, color = HearthColors.textSecondary,
                )
            }
            for (photo in listOf(true, false)) item(key = "run-$photo") {
                val run = runs[photo]
                Column(
                    Modifier.fillMaxWidth().background(HearthColors.surface2, HearthShapes.field).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HearthButton(
                        if (photo) tr("Run every photo command", "شغّل كل أوامر الصور", "运行全部照片命令")
                        else tr("Run every video command", "شغّل كل أوامر الفيديو", "运行全部视频命令"),
                        { start(photo) },
                        Modifier.fillMaxWidth().heightIn(min = 72.dp).hearthTag(if (photo) "bench.run.photo" else "bench.run.video"),
                        enabled = !busy,
                    )
                    if (run != null) BenchSummary(run, tr)
                }
            }
            if (switched.isNotEmpty()) item {
                Column(
                    Modifier.fillMaxWidth().background(HearthColors.surface3, HearthShapes.field).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(tr("Switched off: ", "أوامر متوقفة: ", "已关闭：") + switched.sorted().joinToString(", "),
                        style = HearthType.body, color = HearthColors.warning)
                    Text(tr("Use the editor now. Anything that still works without these commands is not done by the engine.",
                        "استخدم المحرر الآن. ما يعمل بدون هذه الأوامر لا ينفذه المحرك.",
                        "现在去使用编辑器。没有这些命令仍能工作的功能不是由引擎完成的。"),
                        style = HearthType.caption, color = HearthColors.textSecondary)
                    HearthButton(tr("Switch all back on", "أعد تشغيل الكل", "全部重新开启"), {
                        CraftEngine.switchAllOn(); switched = CraftEngine.switchedOff
                    }, variant = HearthButtonVariant.Secondary)
                }
            }
            item {
                HearthButton(
                    if (showCalls) tr("Hide engine calls", "إخفاء استدعاءات المحرك", "隐藏引擎调用")
                    else tr("Show the last engine calls", "اعرض آخر استدعاءات المحرك", "显示最近的引擎调用"),
                    { showCalls = !showCalls }, Modifier.fillMaxWidth(), variant = HearthButtonVariant.Quiet,
                )
            }
            if (showCalls) {
                // Read from the Rust bridge: Kotlin can neither write nor change this record.
                val calls = bridgeLog().takeLast(40).asReversed()
                val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
                item {
                    Text(tr("Recorded by the Rust engine bridge", "سجل جسر محرك Rust", "由 Rust 引擎桥记录"),
                        style = HearthType.label, color = HearthColors.textPrimary)
                }
                if (calls.isEmpty()) item { Text(tr("No engine calls yet.", "لا استدعاءات بعد.", "尚无引擎调用。"), style = HearthType.caption, color = HearthColors.textSecondary) }
                items(calls) { call ->
                    Text(
                        "${clock.format(Date(call.at))} · ${call.engine} · ${call.method} " +
                            call.commands.take(4).joinToString(", ") + (if (call.commands.size > 4) " +${call.commands.size - 4}" else "") +
                            " · ${if (call.ok) "ok" else "refused"} · ${call.micros / 1000} ms" +
                            (call.revision?.let { " · revision $it" } ?: "") + (call.message?.let { " · $it" } ?: ""),
                        style = HearthType.caption, color = if (call.ok) HearthColors.textSecondary else HearthColors.warning,
                    )
                }
            }
            if (runs.isNotEmpty()) item {
                HearthTextField(query, { query = it.take(64) }, tr("Find a command", "ابحث عن أمر", "查找命令"), Modifier.fillMaxWidth())
            }
            items(rows.take(400), key = { (photo, row) -> "$photo:${row.command.id}" }) { (photo, row) ->
                val off = row.command.id in switched
                Column(
                    Modifier.fillMaxWidth().background(HearthColors.surface2, HearthShapes.field)
                        .clickable {
                            if (off) CraftEngine.switchOn(row.command.id) else CraftEngine.switchOff(row.command.id)
                            switched = CraftEngine.switchedOff
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        "${if (photo) "Photo" else "Video"} · ${row.command.label.ifBlank { row.command.id }}" + if (off) " · switched off" else "",
                        style = HearthType.body, color = HearthColors.textPrimary,
                    )
                    Text(
                        "${row.command.id} · ${outcomeText(row.outcome, tr)}" + (row.millis?.let { " · $it ms" } ?: ""),
                        style = HearthType.caption, color = outcomeColor(row.outcome),
                    )
                    row.params?.let { Text(tr("Inputs: ", "المدخلات: ", "输入：") + it, style = HearthType.caption, color = HearthColors.textTertiary) }
                    row.message?.let { Text(it, style = HearthType.caption, color = HearthColors.textSecondary) }
                }
            }
            if (rows.size > 400) item {
                Text(tr("Showing 400 of ${rows.size}. Search to narrow the list.", "تعرض 400 من ${rows.size}. ابحث لتضييق القائمة.", "显示 ${rows.size} 中的 400 条。搜索以缩小范围。"),
                    style = HearthType.caption, color = HearthColors.textSecondary)
            }
        }
    }
}

private class BridgeCall(val at: Long, val engine: String, val method: String, val commands: List<String>,
    val ok: Boolean, val micros: Long, val revision: Long?, val message: String?)

private fun bridgeLog(): List<BridgeCall> = runCatching {
    kotlinx.serialization.json.Json.parseToJsonElement(CraftEngine.bridgeCalls()).jsonArray.map { element ->
        val o = element.jsonObject
        BridgeCall(
            o["at"]?.jsonPrimitive?.longOrNull ?: 0L, o["engine"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            o["method"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            o["commands"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
            o["ok"]?.jsonPrimitive?.booleanOrNull == true, o["micros"]?.jsonPrimitive?.longOrNull ?: 0L,
            o["revision"]?.jsonPrimitive?.longOrNull, o["message"]?.jsonPrimitive?.contentOrNull,
        )
    }
}.getOrDefault(emptyList())

@Composable
private fun BenchSummary(run: EngineBenchRun, tr: (String, String, String) -> String) {
    val counts = run.rows.groupingBy { it.outcome }.eachCount()
    run.current?.let {
        Text("${run.done} / ${run.total} · $it", style = HearthType.numeric, color = HearthColors.textPrimary)
    }
    run.error?.let { Text(it, style = HearthType.body, color = HearthColors.warning) }
    if (run.rows.isNotEmpty()) {
        Text(
            EngineBenchOutcome.entries.filter { (counts[it] ?: 0) > 0 }
                .joinToString(" · ") { "${counts[it]} ${outcomeText(it, tr)}" },
            style = HearthType.body, color = HearthColors.textPrimary,
        )
    }
    run.finishedAt?.let {
        Text(tr("Finished $it · saved for scripts/pull-engine-bench.sh", "انتهى $it", "完成于 $it"),
            style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

private fun outcomeText(outcome: EngineBenchOutcome, tr: (String, String, String) -> String) = when (outcome) {
    EngineBenchOutcome.CHANGED -> tr("changed the picture", "غيّر الصورة", "改变了画面")
    EngineBenchOutcome.NO_VISIBLE_CHANGE -> tr("ran, picture unchanged", "عمل، الصورة لم تتغير", "已运行，画面未变")
    EngineBenchOutcome.REFUSED -> tr("refused by the engine", "رفضه المحرك", "被引擎拒绝")
    EngineBenchOutcome.DISABLED -> tr("unavailable here", "غير متاح هنا", "此处不可用")
    EngineBenchOutcome.NOT_PREVIEWABLE -> tr("not run", "لم يُشغَّل", "未运行")
    EngineBenchOutcome.NEEDS_INPUT -> tr("needs input", "يحتاج مدخلات", "需要输入")
    EngineBenchOutcome.TIMED_OUT -> tr("timed out", "انتهت المهلة", "超时")
    EngineBenchOutcome.CRASHED -> tr("crashed the app", "أوقف التطبيق", "导致应用崩溃")
}

@Composable
private fun outcomeColor(outcome: EngineBenchOutcome): Color = when (outcome) {
    EngineBenchOutcome.CHANGED -> HearthColors.success
    EngineBenchOutcome.NO_VISIBLE_CHANGE -> HearthColors.textPrimary
    EngineBenchOutcome.REFUSED, EngineBenchOutcome.TIMED_OUT -> HearthColors.warning
    EngineBenchOutcome.NEEDS_INPUT -> HearthColors.textSecondary
    EngineBenchOutcome.CRASHED -> HearthColors.danger
    else -> HearthColors.textSecondary
}
