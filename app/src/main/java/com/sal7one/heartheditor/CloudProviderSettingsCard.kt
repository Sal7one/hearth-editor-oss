package com.sal7one.heartheditor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.WorkshopProvider
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun CloudProviderSettingsCard(
    language: AppLanguage,
    provider: WorkshopProvider,
    credentials: WorkshopProviderCredentials,
    client: CloudWorkshopClient,
) {
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    val configuredProviders by credentials.configured.collectAsState()
    val configured = provider in configuredProviders
    val name = provider.label
    val tag = "settings.${provider.name.lowercase()}"
    var change by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun run(action: suspend () -> String) {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            try {
                notice = action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                notice = e.message
            } catch (_: Exception) {
                notice =
                    tr(
                        "The key couldn't be updated. Check the value and try again.",
                        "تعذّر تحديث المفتاح. تحقق منه وأعد المحاولة.",
                        "无法更新密钥，请检查后重试。",
                    )
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxWidth()
            .background(HearthColors.surface2, HearthShapes.field)
            .padding(12.dp)
            .hearthTag(tag),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(name, color = HearthColors.textPrimary, style = HearthType.title)
        Text(
            tr(
                "Conversation and interactive cards in the editor chat.",
                "محادثة وبطاقات تفاعلية في المحرر.",
                "在编辑器对话中使用聊天和互动卡片。",
            ),
            color = HearthColors.textSecondary,
            style = HearthType.caption,
        )
        if (configured)
            Text(
                tr(
                    "API key saved on this device",
                    "حُفظ مفتاح API على هذا الجهاز",
                    "API 密钥已保存在此设备",
                ),
                style = HearthType.label,
                color = HearthColors.textPrimary,
            )
        if (change) {
            OutlinedTextField(
                input,
                { input = it.take(256) },
                Modifier.fillMaxWidth().hearthTag("$tag.key"),
                label = { Text(tr("$name API key", "مفتاح $name API", "$name API 密钥")) },
                singleLine = true,
                enabled = !busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                shape = HearthShapes.field,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthButton(
                    tr("Save key", "احفظ المفتاح", "保存密钥"),
                    {
                        run {
                            credentials.save(provider, input)
                            input = ""
                            change = false
                            tr("$name key saved.", "حُفظ مفتاح $name.", "$name 密钥已保存。")
                        }
                    },
                    enabled = input.isNotBlank() && !busy,
                    compact = true,
                )
                HearthButton(
                    tr("Cancel", "إلغاء", "取消"),
                    {
                        change = false
                        input = ""
                    },
                    variant = HearthButtonVariant.Quiet,
                    enabled = !busy,
                    compact = true,
                )
            }
        } else {
            HearthButton(
                if (configured) tr("Replace key", "استبدل المفتاح", "更换密钥")
                else tr("Add API key", "أضف مفتاح API", "添加 API 密钥"),
                { change = true },
                enabled = !busy,
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
            if (configured) {
                HearthButton(
                    tr("Check $name connection", "تحقق من اتصال $name", "检查 $name 连接"),
                    {
                        run {
                            client.verifyKey(provider)
                            tr(
                                "$name accepted the key.",
                                "قَبِل $name المفتاح.",
                                "$name 已接受密钥。",
                            )
                        }
                    },
                    enabled = !busy,
                    compact = true,
                )
                HearthButton(
                    tr("Remove key", "احذف المفتاح", "移除密钥"),
                    {
                        run {
                            credentials.remove(provider)
                            tr("$name key removed.", "حُذف مفتاح $name.", "$name 密钥已移除。")
                        }
                    },
                    variant = HearthButtonVariant.Quiet,
                    enabled = !busy,
                    compact = true,
                )
            }
        }
        if (busy)
            HearthProgress(
                tr("Working on $name settings", "جارٍ إعداد $name", "正在处理 $name 设置"),
                null,
            )
        notice?.let { Text(it, style = HearthType.caption, color = HearthColors.textSecondary) }
    }
}
