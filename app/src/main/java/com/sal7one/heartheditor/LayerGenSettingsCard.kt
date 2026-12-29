package com.sal7one.heartheditor

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthTextField
import dev.hearth.core.ui.HearthType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun LayerGenSettingsCard(
    language: AppLanguage,
    credentials: WorkshopProviderCredentials,
    client: LayerGenClient,
) {
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    val config by credentials.layerGen.collectAsState()
    var editing by remember { mutableStateOf(!config.configured) }
    var baseUrl by remember(config.baseUrl) { mutableStateOf(config.baseUrl) }
    var apiKeyInput by remember(baseUrl) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun runAction(block: suspend () -> String) {
        if (busy) return
        busy = true
        notice = null
        noticeError = false
        scope.launch {
            try {
                notice = block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                noticeError = true
                notice = e.message?.take(240) ?: tr("LayerGen request failed.", "فشل الاتصال بخادم LayerGen.", "LayerGen 连接失败。")
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().background(HearthColors.surface2, HearthShapes.field).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            tr("LayerGen · AI Layer Split", "LayerGen · فصل الطبقات بالذكاء الاصطناعي", "LayerGen · AI 智能分层"),
            style = HearthType.title,
            color = HearthColors.textPrimary,
        )
        Text(
            tr(
                "Connects to cocktailpeanut/layergen (Ming-Image 0.2 Design-Layer, 19.2 GB ComfyUI NVIDIA / 37.6 GB Apple Silicon MLX) to split any flat photo into editable transparent PNG layers directly inside PhotoCraft.",
                "يتصل بخادم cocktailpeanut/layergen (نموذج Ming-Image 0.2 Design-Layer) لفصل أي صورة مسطّحة إلى طبقات PNG شفافة قابلة للتعديل مباشرة داخل PhotoCraft.",
                "连接 cocktailpeanut/layergen（Ming-Image 0.2 Design-Layer，19.2 GB ComfyUI NVIDIA / 37.6 GB Apple Silicon MLX），将任意平面图拆分为可编辑透明 PNG 图层。",
            ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )

        if (config.configured && !editing) {
            Text(
                tr(
                    "Connected server: ${config.baseUrl}",
                    "الخادم المتصل: ${config.baseUrl}",
                    "已连接服务器：${config.baseUrl}",
                ),
                style = HearthType.body,
                color = HearthColors.textPrimary,
            )
            if (config.hasApiKey) {
                Text(
                    tr("Bearer auth token saved (encrypted).", "تم حفظ رمز التحقق مشفراً.", "已加密保存 Bearer 令牌。"),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HearthButton(
                    tr("Test connection", "اختبار الاتصال", "测试连接"),
                    {
                        runAction {
                            val health = client.testHealth()
                            val speedNote = health.speeds.joinToString("/")
                            "Connected · ${health.device} (${health.memoryProfile}) · speeds: $speedNote · ${health.latencyMs} ms"
                        }
                    },
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                    enabled = !busy,
                )
                HearthButton(
                    tr("Edit", "تعديل", "编辑"),
                    { editing = true },
                    variant = HearthButtonVariant.Quiet,
                    compact = true,
                    enabled = !busy,
                )
                HearthButton(
                    tr("Disconnect", "فصل", "断开"),
                    {
                        runAction {
                            credentials.removeLayerGen()
                            editing = true
                            baseUrl = ""
                            apiKeyInput = ""
                            tr("LayerGen server removed.", "تمت إزالة خادم LayerGen.", "已移除 LayerGen 服务器。")
                        }
                    },
                    variant = HearthButtonVariant.Quiet,
                    compact = true,
                    enabled = !busy,
                )
            }
        } else {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HearthChoiceChip(
                    tr("USB (adb reverse) · :8188", "USB محلي · :8188", "USB 转发 · :8188"),
                    baseUrl.trim() == LayerGenConfig.LOCAL_ADB_PRESET,
                    { baseUrl = LayerGenConfig.LOCAL_ADB_PRESET },
                    enabled = !busy,
                )
                HearthChoiceChip(
                    tr("LAN Example", "مثال شبكة محلية", "局域网示例"),
                    baseUrl.trim() == LayerGenConfig.LAN_EXAMPLE_PRESET,
                    { baseUrl = LayerGenConfig.LAN_EXAMPLE_PRESET },
                    enabled = !busy,
                )
            }
            HearthTextField(
                baseUrl,
                { baseUrl = it },
                tr("LayerGen Server URL (e.g. http://192.168.1.50:8188)", "رابط خادم LayerGen", "LayerGen 服务器地址"),
                Modifier.fillMaxWidth(),
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            RemoteServerNotice(language, baseUrl, config.baseUrl, config.hasApiKey)
            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = { apiKeyInput = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                singleLine = true,
                label = {
                    Text(
                        tr("Optional Bearer token (for tunnels/proxies)", "رمز تحقق اختياري (للنفق/الوكيل)", "可选 Bearer 令牌（用于隧道/代理）"),
                        style = HearthType.label,
                    )
                },
                visualTransformation = PasswordVisualTransformation(),
                shape = HearthShapes.field,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HearthButton(
                    tr("Save & Test", "حفظ واختبار", "保存并测试"),
                    {
                        runAction {
                            val tokenToSave = if (apiKeyInput.isNotBlank()) apiKeyInput else null
                            credentials.saveLayerGen(baseUrl, tokenToSave)
                            apiKeyInput = ""
                            val health = client.testHealth()
                            editing = false
                            val speedNote = health.speeds.joinToString("/")
                            "Saved & Connected · ${health.device} (${health.memoryProfile}) · speeds: $speedNote · ${health.latencyMs} ms"
                        }
                    },
                    variant = HearthButtonVariant.Primary,
                    compact = true,
                    enabled = !busy && baseUrl.isNotBlank(),
                )
                HearthButton(
                    tr("Save only", "حفظ فقط", "仅保存"),
                    {
                        runAction {
                            val tokenToSave = if (apiKeyInput.isNotBlank()) apiKeyInput else null
                            credentials.saveLayerGen(baseUrl, tokenToSave)
                            apiKeyInput = ""
                            editing = false
                            tr("LayerGen server URL saved.", "تم حفظ رابط خادم LayerGen.", "已保存 LayerGen 地址。")
                        }
                    },
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                    enabled = !busy && baseUrl.isNotBlank(),
                )
                if (config.configured) {
                    HearthButton(
                        tr("Cancel", "إلغاء", "取消"),
                        {
                            baseUrl = config.baseUrl
                            apiKeyInput = ""
                            editing = false
                        },
                        variant = HearthButtonVariant.Quiet,
                        compact = true,
                        enabled = !busy,
                    )
                }
            }
            Text(
                tr(
                    "Tip: Launch LayerGen via Pinokio or `serve.py --port 8188`. For phone access, use Pinokio LAN share, `tailscale serve 8188`, or USB `adb reverse tcp:8188 tcp:8188`.",
                    "نصيحة: شغّل LayerGen عبر Pinokio أو `serve.py --port 8188`. للوصول من الهاتف استخدم مشاركة الشبكة في Pinokio أو `tailscale serve 8188` أو عبر USB بالأمر `adb reverse tcp:8188 tcp:8188`.",
                    "提示：通过 Pinokio 或 `serve.py --port 8188` 启动 LayerGen；手机可通过 Pinokio 局域网共享、`tailscale serve 8188` 或 USB `adb reverse tcp:8188 tcp:8188` 连接。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }

        notice?.let { msg ->
            Text(
                msg,
                style = HearthType.caption,
                color = if (noticeError) HearthColors.warning else HearthColors.ember,
            )
        }
    }
}

@Composable
internal fun RemoteServerNotice(language: AppLanguage, baseUrl: String, savedBaseUrl: String, hasApiKey: Boolean) {
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    if (baseUrl.trim().startsWith("http://")) {
        Text(
            tr(
                "HTTP sends images and keys without encryption. Use only on a trusted local network.",
                "يرسل HTTP الصور والمفاتيح دون تشفير. استخدمه فقط على شبكة محلية موثوقة.",
                "HTTP 明文传输图像和密钥。仅限可信的本地网络使用。",
            ),
            style = HearthType.caption,
            color = HearthColors.warning,
        )
    }
    if (hasApiKey && !canReuseServerKey(savedBaseUrl, baseUrl.trim().trimEnd('/'))) {
        Text(
            tr(
                "Enter a new key if this server needs one. Saving another address clears the previous key.",
                "أدخل مفتاحًا جديدًا إذا تطلّبه الخادم. يؤدي حفظ عنوان مختلف إلى حذف المفتاح السابق.",
                "如新服务器需要密钥，请重新输入。保存不同地址将清除原密钥。",
            ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
    }
}
