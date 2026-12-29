package dev.hearth.nativecore

private data class NativeReply(val status: Int, val handle: Long,
                               val payload: ByteArray, val error: ByteArray)

private object NativeBridge {
    init {
        val explicit = System.getProperty("hearth.native.binding.path")
        if (explicit.isNullOrBlank()) System.loadLibrary("hearth_binding") else System.load(explicit)
    }
    external fun mediaProbe(path: ByteArray): NativeReply
    external fun mediaRun(request: ByteArray): NativeReply
    external fun mediaExtract(input: ByteArray, output: ByteArray, format: ByteArray,
                              sampleRate: Int, bitrateKbps: Int): NativeReply
    external fun mediaExtractWithProgress(input: ByteArray, output: ByteArray, format: ByteArray,
                                          sampleRate: Int, bitrateKbps: Int,
                                          progress: MediaProgress): NativeReply
    external fun asrDescribe(path: ByteArray, symbol: ByteArray): NativeReply
    external fun asrOpen(path: ByteArray, symbol: ByteArray, config: ByteArray): NativeReply
    external fun asrPush(handle: Long, samples: FloatArray, firstSample: Long): NativeReply
    external fun asrPushPcm16(handle: Long, samples: ShortArray, firstSample: Long): NativeReply
    external fun asrPoll(handle: Long): NativeReply
    external fun asrFinish(handle: Long): NativeReply
    external fun asrReset(handle: Long): NativeReply
    external fun asrInterrupt(handle: Long): Int
    external fun asrClose(handle: Long): Int
    external fun textDescribe(path: ByteArray, symbol: ByteArray): NativeReply
    external fun textOpen(path: ByteArray, symbol: ByteArray, config: ByteArray): NativeReply
    external fun textTranslate(handle: Long, source: ByteArray, sourceLanguage: ByteArray,
                               targetLanguage: ByteArray, segmentId: Long, sourceRevision: Long): NativeReply
    external fun textInterrupt(handle: Long): Int
    external fun textClose(handle: Long): Int
}

private fun NativeReply.textResult(): NativeResult<String> = NativeResult(
    status, if (payload.isNotEmpty()) payload.toString(Charsets.UTF_8) else null,
    if (error.isNotEmpty()) error.toString(Charsets.UTF_8) else null,
)

class JniMediaPort : MediaProgressPort {
    override fun probe(path: String) = NativeBridge.mediaProbe(path.toByteArray(Charsets.UTF_8)).textResult()
    override fun run(requestJson: String) = NativeBridge.mediaRun(requestJson.toByteArray(Charsets.UTF_8)).textResult()
    override fun extractAudio(input: String, output: String, format: String,
                              sampleRate: Int, bitrateKbps: Int): NativeResult<Unit> {
        val reply = NativeBridge.mediaExtract(input.toByteArray(Charsets.UTF_8),
            output.toByteArray(Charsets.UTF_8), format.toByteArray(Charsets.UTF_8), sampleRate, bitrateKbps)
        return NativeResult(reply.status, if (reply.status == 0) Unit else null,
            reply.error.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8))
    }

    override fun extractAudio(input: String, output: String, format: String,
                              sampleRate: Int, bitrateKbps: Int,
                              progress: MediaProgress): NativeResult<Unit> {
        val reply = NativeBridge.mediaExtractWithProgress(input.toByteArray(Charsets.UTF_8),
            output.toByteArray(Charsets.UTF_8), format.toByteArray(Charsets.UTF_8),
            sampleRate, bitrateKbps, progress)
        return NativeResult(reply.status, if (reply.status == 0) Unit else null,
            reply.error.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8))
    }
}

class JniSpeechPort : SpeechPort {
    override fun describe(backend: BackendDescriptor): NativeResult<String> =
        NativeBridge.asrDescribe(backend.libraryPath.toByteArray(Charsets.UTF_8),
            backend.entrySymbol.toByteArray(Charsets.UTF_8)).textResult()

    override fun open(backend: BackendDescriptor, configJson: String): NativeResult<SpeechSession> {
        val reply = NativeBridge.asrOpen(backend.libraryPath.toByteArray(Charsets.UTF_8),
            backend.entrySymbol.toByteArray(Charsets.UTF_8), configJson.toByteArray(Charsets.UTF_8))
        return NativeResult(reply.status,
            if (reply.status == 0 && reply.handle != 0L) JniSpeechSession(reply.handle) else null,
            reply.error.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8))
    }
}

private class JniSpeechSession(@Volatile private var handle: Long) : SpeechSession {
    @Synchronized override fun push(samples: FloatArray, firstSample: Long): NativeResult<String> =
        NativeBridge.asrPush(requireOpen(), samples, firstSample).textResult()
    @Synchronized override fun pushPcm16(samples: ShortArray, firstSample: Long): NativeResult<String> =
        NativeBridge.asrPushPcm16(requireOpen(), samples, firstSample).textResult()
    @Synchronized override fun poll(): NativeResult<String> = NativeBridge.asrPoll(requireOpen()).textResult()
    @Synchronized override fun finish(): NativeResult<String> = NativeBridge.asrFinish(requireOpen()).textResult()
    @Synchronized override fun reset(): NativeResult<Unit> {
        val result = NativeBridge.asrReset(requireOpen())
        return NativeResult(result.status, if (result.status == 0) Unit else null,
            result.error.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8))
    }
    override fun interrupt(): Int = NativeBridge.asrInterrupt(handle)
    @Synchronized override fun close(): Int {
        val old = handle
        handle = 0
        return if (old == 0L) 1 else NativeBridge.asrClose(old)
    }
    private fun requireOpen(): Long = handle.takeIf { it != 0L } ?: error("Speech session is closed")
}

class JniTranslationPort : TranslationPort {
    override fun describe(backend: BackendDescriptor): NativeResult<String> =
        NativeBridge.textDescribe(backend.libraryPath.toByteArray(Charsets.UTF_8),
            backend.entrySymbol.toByteArray(Charsets.UTF_8)).textResult()

    override fun open(backend: BackendDescriptor, configJson: String): NativeResult<TranslationSession> {
        val reply = NativeBridge.textOpen(backend.libraryPath.toByteArray(Charsets.UTF_8),
            backend.entrySymbol.toByteArray(Charsets.UTF_8), configJson.toByteArray(Charsets.UTF_8))
        return NativeResult(reply.status,
            if (reply.status == 0 && reply.handle != 0L) JniTranslationSession(reply.handle) else null,
            reply.error.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8))
    }
}

private class JniTranslationSession(@Volatile private var handle: Long) : TranslationSession {
    @Synchronized override fun translate(source: String, sourceLanguage: String,
                                         targetLanguage: String, segmentId: Long,
                                         sourceRevision: Long): NativeResult<String> =
        NativeBridge.textTranslate(requireOpen(), source.toByteArray(Charsets.UTF_8),
            sourceLanguage.toByteArray(Charsets.UTF_8), targetLanguage.toByteArray(Charsets.UTF_8),
            segmentId, sourceRevision).textResult()
    override fun interrupt(): Int = NativeBridge.textInterrupt(handle)
    @Synchronized override fun close(): Int {
        val old = handle
        handle = 0
        return if (old == 0L) 1 else NativeBridge.textClose(old)
    }
    private fun requireOpen(): Long = handle.takeIf { it != 0L } ?: error("Translation session is closed")
}
