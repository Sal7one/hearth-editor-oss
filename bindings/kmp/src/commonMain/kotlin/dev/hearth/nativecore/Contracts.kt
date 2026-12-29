package dev.hearth.nativecore

/** No model-family enum belongs in the shared API. The runtime descriptor
 * points to a trusted, separately packaged native backend. */
data class BackendDescriptor(val libraryPath: String, val entrySymbol: String)

data class NativeResult<out T>(
    val status: Int,
    val value: T?,
    /** The native engine/provider's original UTF-8 message, unchanged. */
    val error: String?,
) {
    val isSuccess: Boolean get() = status == 0
}

interface MediaPort {
    fun probe(path: String): NativeResult<String>
    fun run(requestJson: String): NativeResult<String>
    fun extractAudio(input: String, output: String, format: String,
                     sampleRate: Int = 0, bitrateKbps: Int = 0): NativeResult<Unit>
}

/** Called on the extraction caller's thread; return false to cancel. Run the
 * synchronous extraction on a worker when used from a UI. */
fun interface MediaProgress {
    fun onProgress(fraction: Double): Boolean
}

/** Optional capability so existing MediaPort implementations keep their API. */
interface MediaProgressPort : MediaPort {
    fun extractAudio(input: String, output: String, format: String,
                     sampleRate: Int, bitrateKbps: Int,
                     progress: MediaProgress): NativeResult<Unit>
}

interface SpeechPort {
    fun describe(backend: BackendDescriptor): NativeResult<String>
    fun open(backend: BackendDescriptor, configJson: String): NativeResult<SpeechSession>
}

interface SpeechSession {
    fun push(samples: FloatArray, firstSample: Long): NativeResult<String>
    /** Native PCM16 conversion; input is already 16 kHz mono. */
    fun pushPcm16(samples: ShortArray, firstSample: Long): NativeResult<String>
    fun poll(): NativeResult<String>
    fun finish(): NativeResult<String>
    fun reset(): NativeResult<Unit>
    fun interrupt(): Int
    fun close(): Int
}

/** A translator plugin advertises its actual language directions. The result
 * carries segment/revision IDs to reject translations of obsolete captions. */
interface TranslationPort {
    fun describe(backend: BackendDescriptor): NativeResult<String>
    fun open(backend: BackendDescriptor, configJson: String): NativeResult<TranslationSession>
}

interface TranslationSession {
    fun translate(source: String, sourceLanguage: String, targetLanguage: String,
                  segmentId: Long, sourceRevision: Long): NativeResult<String>
    fun interrupt(): Int
    fun close(): Int
}
