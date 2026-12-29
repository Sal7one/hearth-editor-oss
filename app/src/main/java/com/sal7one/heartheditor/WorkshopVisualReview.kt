package com.sal7one.heartheditor

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.WorkshopCloudModel
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.*

/** This scope and its answer disappear when either preview or the selected model changes. */
@Composable
internal fun WorkshopVisualReview(
    client: CloudWorkshopClient,
    model: WorkshopCloudModel,
    before: ImageBitmap,
    after: ImageBitmap,
    language: AppLanguage,
    photo: Boolean,
) {
    if (!model.supportsVisualReview) return
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    key(client, model, before, after, language, photo) {
        var open by remember { mutableStateOf(false) }
        var answer by remember { mutableStateOf<String?>(null) }
        var question by remember { mutableStateOf("") }
        HearthButton(
            if (answer == null) tr("Ask DeepSeek to compare", "اطلب مقارنة من DeepSeek", "请 DeepSeek 比较")
            else tr("Read comparison", "اقرأ المقارنة", "查看比较结果"),
            { open = true },
            Modifier.fillMaxWidth().hearthTag("workshop.vision.open"),
            variant = HearthButtonVariant.Secondary,
            compact = true,
        )
        if (open) {
            val scope = rememberCoroutineScope()
            var job by remember { mutableStateOf<Job?>(null) }
            var failed by remember { mutableStateOf(false) }
            fun close() {
                job?.cancel()
                open = false
            }
            HearthSheet(
                tr("Compare with DeepSeek Flash", "مقارنة عبر DeepSeek Flash", "使用 DeepSeek Flash 比较"),
                { close() },
                tr("Close", "إغلاق", "关闭"),
                Modifier.hearthTag("workshop.vision.sheet"),
                height = HearthSheetHeight.Full,
                dismissOnDrag = false,
            ) {
                val focus = LocalFocusManager.current
                Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((label, frame) in listOf(
                            tr("Before", "قبل", "原图") to before,
                            tr("After", "بعد", "编辑后") to after,
                        )) Column(Modifier.weight(1f)) {
                            Text(label, style = HearthType.label, color = HearthColors.textSecondary)
                            Image(frame, null, Modifier.fillMaxWidth().height(136.dp))
                        }
                    }
                    answer?.let {
                        SelectionContainer {
                            Text(it, Modifier.hearthTag("workshop.vision.answer"),
                                style = HearthType.body, color = HearthColors.textPrimary)
                        }
                    }
                    if (job != null) {
                        Text(tr("Comparing the two previews…", "تجري مقارنة المعاينتين…", "正在比较两张预览图…"),
                            style = HearthType.body, color = HearthColors.textSecondary)
                        HearthButton(
                            tr("Stop", "إيقاف", "停止"), { close() },
                            Modifier.fillMaxWidth().hearthTag("workshop.vision.stop"),
                            variant = HearthButtonVariant.Secondary,
                        )
                    } else {
                        if (failed) Text(
                            tr("Couldn’t compare these previews. Check the connection, API key and model access.",
                                "تعذّرت مقارنة المعاينتين. تحقّق من الاتصال ومفتاح API وصلاحية استخدام النموذج.",
                                "无法比较预览图。请检查网络、API 密钥和模型权限。"),
                            style = HearthType.body, color = HearthColors.warning,
                        )
                        Text(
                            tr("Each request sends both previews shown here and your question to DeepSeek. Your chat and original files stay on this device. API charges may apply.",
                                "يرسل كل طلب المعاينتين الظاهرتين وسؤالك إلى DeepSeek. تبقى المحادثة والملفات الأصلية على جهازك. قد تُطبّق رسوم API.",
                                "每次请求会将上方两张预览图和你的问题发送给 DeepSeek。聊天记录和原始文件保留在本机。可能产生 API 费用。"),
                            style = HearthType.body, color = HearthColors.textSecondary,
                        )
                        if (!photo) Text(
                            tr("Only one still frame per preview. Motion and sound can’t be evaluated.",
                                "تعرض كل معاينة إطارًا ثابتًا واحدًا. لا يمكن تقييم الحركة أو الصوت.",
                                "每张预览图仅包含一帧，无法评估动态效果或声音。"),
                            style = HearthType.caption, color = HearthColors.textSecondary,
                        )
                        HearthTextField(
                            question, { question = it.take(WorkshopVisualReviewTurn.MAX_QUESTION) },
                            tr("Question (optional)", "سؤال (اختياري)", "问题（可选）"),
                            Modifier.fillMaxWidth().hearthTag("workshop.vision.question"),
                            singleLine = false,
                        )
                        HearthButton(
                            tr("Send both previews", "أرسل المعاينتين", "发送两张预览图"),
                            {
                                if (job == null) {
                                    focus.clearFocus()
                                    val prompt = question
                                    failed = false
                                    answer = null
                                    val task = scope.launch(start = CoroutineStart.LAZY) {
                                        try {
                                            val reply = withContext(Dispatchers.Default) {
                                                client.comparePreviews(model, before.previewPng(), after.previewPng(),
                                                    prompt, language, photo)
                                            }
                                            ensureActive()
                                            answer = reply
                                        } catch (cancel: CancellationException) {
                                            throw cancel
                                        } catch (_: Exception) {
                                            failed = true
                                        } finally {
                                            job = null
                                        }
                                    }
                                    job = task
                                    task.start()
                                }
                            },
                            Modifier.fillMaxWidth().hearthTag("workshop.vision.send"),
                        )
                    }
                }
            }
        }
    }
}

/** Encode the same engine-rendered display frame that the person agreed to send. */
private suspend fun ImageBitmap.previewPng(): ByteArray {
    currentCoroutineContext().ensureActive()
    require(width in 1..1024 && height in 1..1024)
    return ByteArrayOutputStream().use { output ->
        check(asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, output))
        output.toByteArray()
    }
}
