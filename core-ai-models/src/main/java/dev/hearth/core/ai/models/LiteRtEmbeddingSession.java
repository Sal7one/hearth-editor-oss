package dev.hearth.core.ai.models;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Calls the pinned LiteRT-LM 0.19.1 embedding APIs without exposing Kotlin 2.4 metadata to
 * Hearth's Kotlin 2.2 compiler. Supports:
 * - GPU (FP16 activations + persistent shader cache) with automatic verified CPU fallback
 * - Prime+Big cluster CPU thread count (from native cpu_topology.h)
 * - Batched candidate embedding via computeEmbeddingBatch() (single JNI/graph dispatch)
 * - Resident reuse across requests (caller owns lifecycle via initialize/close)
 */
public final class LiteRtEmbeddingSession implements AutoCloseable {
    public static final int MODE_AUTO = 0; // Try LiteRT GPU (FP16) -> fall back cleanly to CPU
    public static final int MODE_GPU = 1;  // Prefer LiteRT GPU (FP16), fall back to CPU on driver error
    public static final int MODE_CPU = 2;  // CPU only (zero GPU delegate touch)

    private static final String PACKAGE = "com.google.ai.edge.litertlm.";

    private final String modelPath;
    private final String cacheDir;
    private final int requestedMode;
    private final int cpuThreads;

    private Object engine;
    private final Object options;
    private final Constructor<?> textConstructor;
    private final Constructor<?> imageConstructor;
    private final Method initializeMethod;
    private final Method computeMethod;
    private final Method computeBatchMethod;
    private final Method closeMethod;
    private final Method initializedMethod;

    private boolean activeGpu = false;
    private String activeBackendLabel = "CPU";
    private String fallbackReason = "";

    public LiteRtEmbeddingSession(String modelPath, String cacheDir) {
        this(modelPath, cacheDir, MODE_AUTO, 4);
    }

    public LiteRtEmbeddingSession(String modelPath, String cacheDir, int mode, int cpuThreads) {
        this.modelPath = modelPath;
        this.cacheDir = cacheDir;
        this.requestedMode = mode;
        this.cpuThreads = Math.max(1, Math.min(cpuThreads > 0 ? cpuThreads : 4, 8));
        try {
            Class<?> engineType = Class.forName(PACKAGE + "EmbeddingEngine");
            Class<?> optionType = Class.forName(PACKAGE + "EmbeddingOptions");
            options = optionType.getConstructor(Boolean.class, Boolean.class, Integer.class, Integer.class)
                .newInstance(true, true, 768, 140);
            textConstructor = Class.forName(PACKAGE + "InputData$Text").getConstructor(String.class);
            imageConstructor = Class.forName(PACKAGE + "InputData$Image").getConstructor(byte[].class);
            initializeMethod = engineType.getMethod("initialize");
            computeMethod = engineType.getMethod("computeEmbedding", List.class, optionType);
            Method batch = null;
            try {
                batch = engineType.getMethod("computeEmbeddingBatch", List.class, optionType);
            } catch (NoSuchMethodException ignored) {
                batch = null;
            }
            computeBatchMethod = batch;
            closeMethod = engineType.getMethod("close");
            initializedMethod = engineType.getMethod("isInitialized");
        } catch (ReflectiveOperationException failure) {
            throw runtimeFailure(failure);
        }
    }

    public boolean isUsingGpu() {
        return activeGpu;
    }

    public String getActiveBackendLabel() {
        return activeBackendLabel;
    }

    public String getFallbackReason() {
        return fallbackReason;
    }

    public boolean isInitialized() {
        if (engine == null) return false;
        try {
            return Boolean.TRUE.equals(invoke(initializedMethod, engine));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public void initialize() {
        if (isInitialized()) return;

        if (requestedMode != MODE_CPU) {
            Object gpuEngine = null;
            try {
                File gpuCache = new File(cacheDir, "litert-gpu-fp16");
                if (!gpuCache.isDirectory()) gpuCache.mkdirs();
                gpuEngine = createEngine(/*useGpu=*/true, gpuCache.getAbsolutePath());
                invoke(initializeMethod, gpuEngine);
                engine = gpuEngine;
                activeGpu = true;
                activeBackendLabel = "LiteRT GPU (FP16)";
                fallbackReason = "";
                return;
            } catch (Throwable gpuFailure) {
                safeClose(gpuEngine);
                String msg = gpuFailure.getMessage();
                fallbackReason = (msg != null && !msg.isEmpty())
                    ? msg.substring(0, Math.min(msg.length(), 140))
                    : gpuFailure.getClass().getSimpleName();
                // Automatic safe fallback to CPU on phones whose GPU delegate rejects EmbeddingGemma 2.
            }
        }

        File cpuCache = new File(cacheDir, "litert-cpu");
        if (!cpuCache.isDirectory()) cpuCache.mkdirs();
        Object cpuEngine = createEngine(/*useGpu=*/false, cpuCache.getAbsolutePath());
        try {
            invoke(initializeMethod, cpuEngine);
            engine = cpuEngine;
            activeGpu = false;
            activeBackendLabel = "LiteRT CPU (" + cpuThreads + " Big threads)";
        } catch (Throwable failure) {
            safeClose(cpuEngine);
            if (failure instanceof RuntimeException) throw (RuntimeException) failure;
            throw new IllegalStateException("Pinned LiteRT-LM CPU initialization failed", failure);
        }
    }

    /** A standalone image must reach the vision encoder without a text prefix or role label. */
    public float[] embedImage(byte[] imageBytes) {
        if (imageBytes == null || imageBytes.length == 0) {
            throw new IllegalArgumentException("Expected a nonempty image");
        }
        return embed(null, imageBytes);
    }

    public float[] embed(String text, byte[] imageBytes) {
        ensureEngineReady();
        if (text == null && imageBytes == null) {
            throw new IllegalArgumentException("Expected text or an image");
        }
        try {
            List<Object> contents = new ArrayList<>(imageBytes != null ? 2 : 1);
            if (text != null) contents.add(textConstructor.newInstance(text));
            if (imageBytes != null) contents.add(imageConstructor.newInstance((Object) imageBytes));
            Object response = invoke(computeMethod, engine, contents, options);
            return (float[]) response.getClass().getMethod("getEmbedding").invoke(response);
        } catch (ReflectiveOperationException failure) {
            throw runtimeFailure(failure);
        }
    }

    /**
     * Embeds multiple text candidates in a single native LiteRT-LM computeEmbeddingBatch() call.
     * Falls back seamlessly to per-item embed() if a specific runtime build rejects batch > 1.
     */
    @SuppressWarnings("unchecked")
    public List<float[]> embedBatch(List<String> texts) {
        ensureEngineReady();
        if (texts == null || texts.isEmpty()) return Collections.emptyList();
        if (texts.size() == 1 || computeBatchMethod == null) {
            List<float[]> out = new ArrayList<>(texts.size());
            for (String t : texts) out.add(embed(t, null));
            return out;
        }
        try {
            List<List<Object>> batchInputs = new ArrayList<>(texts.size());
            for (String t : texts) {
                batchInputs.add(Collections.singletonList(textConstructor.newInstance(t)));
            }
            List<Object> responses = (List<Object>) invoke(computeBatchMethod, engine, batchInputs, options);
            if (responses != null && responses.size() == texts.size()) {
                List<float[]> out = new ArrayList<>(responses.size());
                Method getEmbedding = null;
                for (Object resp : responses) {
                    if (getEmbedding == null) {
                        getEmbedding = resp.getClass().getMethod("getEmbedding");
                    }
                    out.add((float[]) getEmbedding.invoke(resp));
                }
                return out;
            }
        } catch (Throwable ignored) {
            // Fall back safely to sequential embed() if this LiteRT delegate rejects batched input.
        }
        List<float[]> out = new ArrayList<>(texts.size());
        for (String t : texts) out.add(embed(t, null));
        return out;
    }

    @Override
    public void close() {
        Object current = engine;
        engine = null;
        safeClose(current);
    }

    private void ensureEngineReady() {
        if (engine == null) {
            throw new IllegalStateException("LiteRT embedding engine is not initialized");
        }
    }

    private Object createEngine(boolean useGpu, String subCacheDir) {
        try {
            Class<?> backendType = Class.forName(PACKAGE + "Backend");
            Class<?> activation = Class.forName(PACKAGE + "ActivationDataType");
            Class<?> configType = Class.forName(PACKAGE + "EmbeddingEngineConfig");
            Class<?> engineType = Class.forName(PACKAGE + "EmbeddingEngine");

            Object backend;
            Object dtype;
            if (useGpu) {
                backend = Class.forName(PACKAGE + "Backend$GPU").getConstructor().newInstance();
                dtype = activation.getField("FLOAT16").get(null);
            } else {
                backend = Class.forName(PACKAGE + "Backend$CPU")
                    .getConstructor(Integer.class, Integer.class)
                    .newInstance(cpuThreads, null);
                dtype = activation.getField("FLOAT32").get(null);
            }
            Object config = configType.getConstructor(
                String.class, backendType, backendType, backendType, String.class,
                Integer.class, Integer.class, Integer.class, activation)
                .newInstance(modelPath, backend, backend, null, subCacheDir, null, 2048, 140, dtype);
            return engineType.getConstructor(configType).newInstance(config);
        } catch (ReflectiveOperationException failure) {
            throw runtimeFailure(failure);
        }
    }

    private void safeClose(Object target) {
        if (target == null) return;
        try {
            if (Boolean.TRUE.equals(invoke(initializedMethod, target))) {
                invoke(closeMethod, target);
            }
        } catch (Throwable ignored) {
            // Best-effort cleanup during fallback or shutdown.
        }
    }

    private static Object invoke(Method method, Object receiver, Object... args) {
        try {
            return method.invoke(receiver, args);
        } catch (ReflectiveOperationException failure) {
            throw runtimeFailure(failure);
        }
    }

    private static RuntimeException runtimeFailure(ReflectiveOperationException failure) {
        Throwable cause = failure instanceof InvocationTargetException
            ? ((InvocationTargetException) failure).getTargetException() : failure;
        if (cause instanceof RuntimeException) return (RuntimeException) cause;
        if (cause instanceof Error) throw (Error) cause;
        return new IllegalStateException("Pinned LiteRT-LM embedding runtime failed", cause);
    }
}
