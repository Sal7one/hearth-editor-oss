# Google JNI and the explicit Java bridge require exact public class/method names.
-keep class com.google.ai.edge.litertlm.** { *; }

# libhearth_d3 resolves these methods by JNI symbol name.
# Keep names stable if a future audited build enables shrinking.
-keep class dev.hearth.core.ai.models.D3SessionNative { native <methods>; }
-keep class dev.hearth.core.ai.models.HearthEmbeddingNative { native <methods>; }
-keep class dev.hearth.core.ai.models.UnlimitedSvgNative { native <methods>; }
-keep interface dev.hearth.core.ai.models.UnlimitedSvgStreamCallback { void onDelta(byte[], int); }
-keep class * implements dev.hearth.core.ai.models.UnlimitedSvgStreamCallback { void onDelta(byte[], int); }
-keep interface dev.hearth.core.ai.models.UnlimitedSvgQuantizeCallback { void onProgress(long, long); }
-keep class * implements dev.hearth.core.ai.models.UnlimitedSvgQuantizeCallback { void onProgress(long, long); }
