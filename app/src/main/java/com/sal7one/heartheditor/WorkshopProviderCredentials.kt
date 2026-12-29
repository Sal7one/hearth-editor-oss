package com.sal7one.heartheditor

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.hearth.core.ai.models.Gemma2BackendMode
import dev.hearth.core.ai.models.UnlimitedSvgComputeMode
import dev.hearth.core.ai.models.UnlimitedSvgInstalledBundle
import dev.hearth.core.ai.models.UnlimitedSvgLocalRuntime
import dev.hearth.core.automation.WorkshopCloudModel
import dev.hearth.core.automation.WorkshopProvider
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

internal enum class UnlimitedSvgBackendMode {
    LOCAL_JNI,
    REMOTE_VLLM,
}

internal enum class UnlimitedSvgVisionQuality(val side: Int) {
    FAST_640(UnlimitedSvgLocalRuntime.FAST_VISION_SIDE),
    DETAIL_1280(UnlimitedSvgLocalRuntime.DETAIL_VISION_SIDE),
}

internal data class UnlimitedSvgConfig(
    val mode: UnlimitedSvgBackendMode = UnlimitedSvgBackendMode.LOCAL_JNI,
    val visionQuality: UnlimitedSvgVisionQuality = UnlimitedSvgVisionQuality.FAST_640,
    val computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
    val baseUrl: String = "",
    val model: String = DEFAULT_MODEL,
    val hasApiKey: Boolean = false,
) {
    val remoteConfigured: Boolean get() = baseUrl.isNotBlank()
    val configured: Boolean get() = remoteConfigured

    fun isReady(localInstalled: UnlimitedSvgInstalledBundle?): Boolean =
        when (mode) {
            UnlimitedSvgBackendMode.LOCAL_JNI ->
                UnlimitedSvgLocalRuntime.available() && localInstalled != null
            UnlimitedSvgBackendMode.REMOTE_VLLM -> remoteConfigured
        }

    fun activeLabel(localInstalled: UnlimitedSvgInstalledBundle?): String =
        when (mode) {
            UnlimitedSvgBackendMode.LOCAL_JNI ->
                if (localInstalled != null) "On-Device JNI · ${localInstalled.shortModelLabel}"
                else "On-Device JNI"
            UnlimitedSvgBackendMode.REMOTE_VLLM -> hostLabel
        }

    val hostLabel: String
        get() =
            runCatching {
                    val uri = URI(baseUrl)
                    val host = uri.host ?: baseUrl
                    if (uri.port > 0) "$host:${uri.port}" else host
                }
                .getOrElse { baseUrl }

    companion object {
        const val DEFAULT_MODEL = "Unlimited-SVG"
        const val LOCAL_VLLM_PRESET = "http://127.0.0.1:10000/v1"
    }
}

internal data class LayerGenConfig(
    val baseUrl: String = "",
    val hasApiKey: Boolean = false,
) {
    val configured: Boolean get() = baseUrl.isNotBlank()

    val hostLabel: String
        get() =
            runCatching {
                    val uri = URI(baseUrl)
                    val host = uri.host ?: baseUrl
                    if (uri.port > 0) "$host:${uri.port}" else host
                }
                .getOrElse { baseUrl }

    companion object {
        const val LOCAL_ADB_PRESET = "http://127.0.0.1:8188"
        const val LAN_EXAMPLE_PRESET = "http://192.168.1.100:8188"
    }
}

/** Separate keys per provider. The original DeepSeek entry and alias remain readable. */
internal class WorkshopProviderCredentials(context: Context) {
    private val prefs = context.getSharedPreferences("workshop-provider", Context.MODE_PRIVATE)
    private val _configured =
        MutableStateFlow(
            WorkshopProvider.entries.filter { it.isCloud && prefs.contains(entry(it)) }.toSet()
        )
    val configured = _configured.asStateFlow()

    private val _unlimitedSvg = MutableStateFlow(readUnlimitedSvgConfigFromPrefs())
    val unlimitedSvg = _unlimitedSvg.asStateFlow()

    private val _layerGen = MutableStateFlow(readLayerGenConfigFromPrefs())
    val layerGen = _layerGen.asStateFlow()

    private val _d3ComputeMode = MutableStateFlow(currentD3ComputeMode())
    val d3ComputeMode = _d3ComputeMode.asStateFlow()

    private val _gemma2ComputeMode = MutableStateFlow(currentGemma2ComputeMode())
    val gemma2ComputeMode = _gemma2ComputeMode.asStateFlow()

    fun currentD3ComputeMode(): UnlimitedSvgComputeMode {
        val parsed = UnlimitedSvgComputeMode.fromNameOrDefault(prefs.getString(D3_COMPUTE_MODE_KEY, null))
        return if (parsed == UnlimitedSvgComputeMode.VULKAN_HYBRID) UnlimitedSvgComputeMode.VULKAN_FULL else parsed
    }

    fun setD3ComputeMode(mode: UnlimitedSvgComputeMode) {
        val normalized = if (mode == UnlimitedSvgComputeMode.VULKAN_HYBRID) UnlimitedSvgComputeMode.VULKAN_FULL else mode
        synchronized(lock) {
            prefs.edit().putString(D3_COMPUTE_MODE_KEY, normalized.name).apply()
            _d3ComputeMode.value = normalized
        }
    }

    fun currentGemma2ComputeMode(): Gemma2BackendMode =
        Gemma2BackendMode.fromNameOrDefault(prefs.getString(GEMMA2_COMPUTE_MODE_KEY, null))

    fun setGemma2ComputeMode(mode: Gemma2BackendMode) {
        synchronized(lock) {
            prefs.edit().putString(GEMMA2_COMPUTE_MODE_KEY, mode.name).apply()
            _gemma2ComputeMode.value = mode
        }
    }

    private fun readLayerGenConfigFromPrefs(): LayerGenConfig {
        val url = prefs.getString(LAYERGEN_URL_KEY, "")?.trim().orEmpty()
        val hasKey = prefs.contains(LAYERGEN_API_KEY_ENTRY)
        return LayerGenConfig(baseUrl = url, hasApiKey = hasKey)
    }

    suspend fun saveLayerGen(baseUrl: String, apiKey: String? = null) =
        withContext(Dispatchers.IO) {
            val normalizedUrl = normalizeLayerGenBaseUrl(baseUrl)
            synchronized(lock) {
                val editor = prefs.edit().putString(LAYERGEN_URL_KEY, normalizedUrl)
                if (!canReuseServerKey(prefs.getString(LAYERGEN_URL_KEY, null), normalizedUrl)) {
                    editor.remove(LAYERGEN_API_KEY_ENTRY)
                }
                if (apiKey != null) {
                    val trimmed = apiKey.trim()
                    if (trimmed.isEmpty()) {
                        editor.remove(LAYERGEN_API_KEY_ENTRY)
                    } else {
                        require(trimmed.length in 1..256 && trimmed.all { it.code in 33..126 }) {
                            "Enter a valid auth token (printable ASCII, up to 256 chars)."
                        }
                        val cipher = Cipher.getInstance(CIPHER)
                        cipher.init(Cipher.ENCRYPT_MODE, aliasKey(LAYERGEN_KEY_ALIAS, create = true))
                        val encrypted = cipher.doFinal(trimmed.encodeToByteArray())
                        val encoded = Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
                        editor.putString(LAYERGEN_API_KEY_ENTRY, encoded)
                    }
                }
                check(editor.commit()) { "LayerGen settings could not be saved." }
                _layerGen.value = readLayerGenConfigFromPrefs()
            }
        }

    suspend fun removeLayerGen() =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                check(
                    prefs
                        .edit()
                        .remove(LAYERGEN_URL_KEY)
                        .remove(LAYERGEN_API_KEY_ENTRY)
                        .commit()
                ) {
                    "LayerGen settings could not be cleared."
                }
                _layerGen.value = readLayerGenConfigFromPrefs()
            }
        }

    suspend fun readLayerGenKey(baseUrl: String): String? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                if (!canReuseServerKey(prefs.getString(LAYERGEN_URL_KEY, null), baseUrl)) return@synchronized null
                val stored = prefs.getString(LAYERGEN_API_KEY_ENTRY, null) ?: return@synchronized null
                try {
                    val bytes = Base64.decode(stored, Base64.NO_WRAP)
                    check(bytes.size in 29..284)
                    val cipher = Cipher.getInstance(CIPHER)
                    cipher.init(
                        Cipher.DECRYPT_MODE,
                        aliasKey(LAYERGEN_KEY_ALIAS, create = false),
                        GCMParameterSpec(128, bytes, 0, 12),
                    )
                    cipher
                        .doFinal(bytes, 12, bytes.size - 12)
                        .decodeToString(throwOnInvalidSequence = true)
                } catch (_: Exception) {
                    null
                }
            }
        }

    private fun readUnlimitedSvgConfigFromPrefs(): UnlimitedSvgConfig {
        val url = prefs.getString(SVG_URL_KEY, "")?.trim().orEmpty()
        val model =
            prefs.getString(SVG_MODEL_KEY, UnlimitedSvgConfig.DEFAULT_MODEL)
                ?.trim()
                ?.ifEmpty { UnlimitedSvgConfig.DEFAULT_MODEL }
                ?: UnlimitedSvgConfig.DEFAULT_MODEL
        val hasKey = prefs.contains(SVG_API_KEY_ENTRY)
        val savedMode = prefs.getString(SVG_MODE_KEY, null)
        val mode =
            UnlimitedSvgBackendMode.entries.firstOrNull { it.name == savedMode }
                ?: UnlimitedSvgBackendMode.LOCAL_JNI
        val savedQuality = prefs.getString(SVG_QUALITY_KEY, null)
        val quality =
            UnlimitedSvgVisionQuality.entries.firstOrNull { it.name == savedQuality }
                ?: UnlimitedSvgVisionQuality.FAST_640
        val computeMode =
            UnlimitedSvgComputeMode.fromNameOrDefault(prefs.getString(SVG_COMPUTE_MODE_KEY, null))
        return UnlimitedSvgConfig(
            mode = mode,
            visionQuality = quality,
            computeMode = computeMode,
            baseUrl = url,
            model = model,
            hasApiKey = hasKey,
        )
    }

    fun setUnlimitedSvgMode(mode: UnlimitedSvgBackendMode) {
        synchronized(lock) {
            prefs.edit().putString(SVG_MODE_KEY, mode.name).apply()
            _unlimitedSvg.value = readUnlimitedSvgConfigFromPrefs()
        }
    }

    fun setUnlimitedSvgVisionQuality(quality: UnlimitedSvgVisionQuality) {
        synchronized(lock) {
            prefs.edit().putString(SVG_QUALITY_KEY, quality.name).apply()
            _unlimitedSvg.value = readUnlimitedSvgConfigFromPrefs()
        }
    }

    fun setUnlimitedSvgComputeMode(computeMode: UnlimitedSvgComputeMode) {
        synchronized(lock) {
            prefs.edit().putString(SVG_COMPUTE_MODE_KEY, computeMode.name).apply()
            _unlimitedSvg.value = readUnlimitedSvgConfigFromPrefs()
        }
    }

    suspend fun saveUnlimitedSvg(baseUrl: String, model: String, apiKey: String? = null) =
        withContext(Dispatchers.IO) {
            val normalizedUrl = normalizeSvgBaseUrl(baseUrl)
            val normalizedModel =
                model.trim().ifEmpty { UnlimitedSvgConfig.DEFAULT_MODEL }.take(128)
            synchronized(lock) {
                val editor =
                    prefs
                        .edit()
                        .putString(SVG_MODE_KEY, UnlimitedSvgBackendMode.REMOTE_VLLM.name)
                        .putString(SVG_URL_KEY, normalizedUrl)
                        .putString(SVG_MODEL_KEY, normalizedModel)
                if (!canReuseServerKey(prefs.getString(SVG_URL_KEY, null), normalizedUrl)) {
                    editor.remove(SVG_API_KEY_ENTRY)
                }
                if (apiKey != null) {
                    val trimmed = apiKey.trim()
                    if (trimmed.isEmpty()) {
                        editor.remove(SVG_API_KEY_ENTRY)
                    } else {
                        require(trimmed.length in 1..256 && trimmed.all { it.code in 33..126 }) {
                            "Enter a valid API key (printable ASCII, up to 256 chars)."
                        }
                        val cipher = Cipher.getInstance(CIPHER)
                        cipher.init(Cipher.ENCRYPT_MODE, aliasKey(SVG_KEY_ALIAS, create = true))
                        val encrypted = cipher.doFinal(trimmed.encodeToByteArray())
                        val encoded = Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
                        editor.putString(SVG_API_KEY_ENTRY, encoded)
                    }
                }
                check(editor.commit()) { "Unlimited-SVG settings could not be saved." }
                _unlimitedSvg.value = readUnlimitedSvgConfigFromPrefs()
            }
        }

    suspend fun removeUnlimitedSvg() =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                check(
                    prefs
                        .edit()
                        .remove(SVG_URL_KEY)
                        .remove(SVG_MODEL_KEY)
                        .remove(SVG_API_KEY_ENTRY)
                        .putString(SVG_MODE_KEY, UnlimitedSvgBackendMode.LOCAL_JNI.name)
                        .commit()
                ) {
                    "Unlimited-SVG settings could not be cleared."
                }
                _unlimitedSvg.value = readUnlimitedSvgConfigFromPrefs()
            }
        }

    suspend fun readUnlimitedSvgKey(baseUrl: String): String? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                if (!canReuseServerKey(prefs.getString(SVG_URL_KEY, null), baseUrl)) return@synchronized null
                val stored = prefs.getString(SVG_API_KEY_ENTRY, null) ?: return@synchronized null
                try {
                    val bytes = Base64.decode(stored, Base64.NO_WRAP)
                    check(bytes.size in 29..284)
                    val cipher = Cipher.getInstance(CIPHER)
                    cipher.init(
                        Cipher.DECRYPT_MODE,
                        aliasKey(SVG_KEY_ALIAS, create = false),
                        GCMParameterSpec(128, bytes, 0, 12),
                    )
                    cipher
                        .doFinal(bytes, 12, bytes.size - 12)
                        .decodeToString(throwOnInvalidSequence = true)
                } catch (_: Exception) {
                    null
                }
            }
        }

    fun selectedModel(): WorkshopCloudModel? {
        val provider =
            WorkshopProvider.entries.firstOrNull {
                it.name == prefs.getString("active-provider", null) && it.isCloud
            } ?: return null
        val id = prefs.getString("active-model", null) ?: return null
        val name = prefs.getString("active-model-name", null) ?: return null
        return runCatching {
                WorkshopCloudModel(
                    provider,
                    id,
                    name,
                    prefs.getBoolean("active-model-tools", false) ||
                        (provider == WorkshopProvider.DEEPSEEK && WorkshopCloudModel.knownDeepSeekTools(id)),
                )
            }
            .getOrNull()
    }

    fun rememberModel(model: WorkshopCloudModel?) {
        prefs
            .edit()
            .putString("active-provider", model?.provider?.name)
            .putString("active-model", model?.id)
            .putString("active-model-name", model?.name)
            .putBoolean("active-model-tools", model?.genUi == true)
            .apply()
    }

    suspend fun save(provider: WorkshopProvider, input: String) =
        withContext(Dispatchers.IO) {
            val value = input.trim()
            require(value.length in 8..256 && value.all { it.code in 33..126 }) {
                "Enter a valid ${provider.label} API key."
            }
            synchronized(lock) {
                val cipher = Cipher.getInstance(CIPHER)
                cipher.init(Cipher.ENCRYPT_MODE, key(provider, create = true))
                val encrypted = cipher.doFinal(value.encodeToByteArray())
                val encoded = Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
                check(prefs.edit().putString(entry(provider), encoded).commit()) {
                    "The API key could not be saved."
                }
                _configured.value += provider
            }
        }

    suspend fun remove(provider: WorkshopProvider) =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                check(prefs.edit().remove(entry(provider)).commit()) {
                    "The API key could not be removed."
                }
                _configured.value -= provider
            }
        }

    suspend fun read(provider: WorkshopProvider): String? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val stored = prefs.getString(entry(provider), null) ?: return@synchronized null
                try {
                    val bytes = Base64.decode(stored, Base64.NO_WRAP)
                    check(bytes.size in 36..284)
                    val cipher = Cipher.getInstance(CIPHER)
                    cipher.init(
                        Cipher.DECRYPT_MODE,
                        key(provider, create = false),
                        GCMParameterSpec(128, bytes, 0, 12),
                    )
                    cipher
                        .doFinal(bytes, 12, bytes.size - 12)
                        .decodeToString(throwOnInvalidSequence = true)
                } catch (_: Exception) {
                    error("Replace the saved ${provider.label} key in AI models.")
                }
            }
        }

    private fun key(provider: WorkshopProvider, create: Boolean): SecretKey =
        aliasKey("hearth-workshop-${provider.name.lowercase()}-v1", create)

    private fun aliasKey(alias: String, create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let {
            return it
        }
        check(create) { "Provider key unavailable" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(
                            alias,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                )
            }
            .generateKey()
    }

    private fun normalizeSvgBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        remoteServerBase(trimmed)
        return if (trimmed.endsWith("/chat/completions")) {
            trimmed.removeSuffix("/chat/completions")
        } else {
            trimmed
        }
    }

    private fun normalizeLayerGenBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        remoteServerBase(trimmed)
        return trimmed
            .removeSuffix("/studio/health")
            .removeSuffix("/studio/jobs")
            .trimEnd('/')
    }

    private fun entry(provider: WorkshopProvider): String {
        require(provider.isCloud)
        return "${provider.name.lowercase()}-key-v1"
    }

    private companion object {
        private val lock = Any()
        const val CIPHER = "AES/GCM/NoPadding"
        const val SVG_MODE_KEY = "unlimited-svg-mode-v1"
        const val SVG_QUALITY_KEY = "unlimited-svg-quality-v1"
        const val SVG_COMPUTE_MODE_KEY = "unlimited-svg-compute-mode-v1"
        const val D3_COMPUTE_MODE_KEY = "d3-edge-compute-mode-v1"
        const val GEMMA2_COMPUTE_MODE_KEY = "gemma2-compute-mode-v1"
        const val SVG_URL_KEY = "unlimited-svg-url-v1"
        const val SVG_MODEL_KEY = "unlimited-svg-model-v1"
        const val SVG_API_KEY_ENTRY = "unlimited-svg-key-v1"
        const val SVG_KEY_ALIAS = "hearth-unlimited-svg-v1"
        const val LAYERGEN_URL_KEY = "layergen-url-v1"
        const val LAYERGEN_API_KEY_ENTRY = "layergen-key-v1"
        const val LAYERGEN_KEY_ALIAS = "hearth-layergen-v1"
    }
}
