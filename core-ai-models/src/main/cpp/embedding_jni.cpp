// Thin JNI bridge for ARM64 NEON EmbeddingGemma 2 vector kernels & Prime+Big topology query.
#include <jni.h>
#include <stdexcept>
#include <vector>

#include "common/cpu_topology.h"
#include "common/embedding_math.h"
#include "common/jni_support.h"

namespace {

void throw_illegal_arg(JNIEnv *env, const char *message) {
    if (!env || env->ExceptionCheck()) return;
    jclass cls = env->FindClass("java/lang/IllegalArgumentException");
    if (!cls) {
        hearth::jni::throw_utf8_exception(env, message);
        return;
    }
    env->ThrowNew(cls, message ? message : "Invalid embedding argument");
    env->DeleteLocalRef(cls);
}

} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_dev_hearth_core_ai_models_HearthEmbeddingNative_recommendedPerfThreads(JNIEnv *, jobject) {
    const auto topo = hearth::ai::detect_cpu_topology();
    return static_cast<jint>(hearth::ai::recommended_perf_threads(topo, 0));
}

extern "C" JNIEXPORT jdouble JNICALL
Java_dev_hearth_core_ai_models_HearthEmbeddingNative_cosine(JNIEnv *env,
                                                            jobject,
                                                            jfloatArray first,
                                                            jfloatArray second) {
    if (!first || !second) {
        throw_illegal_arg(env, "Missing embedding vector");
        return 0.0;
    }
    const jsize n1 = env->GetArrayLength(first);
    const jsize n2 = env->GetArrayLength(second);
    if (n1 <= 0 || n1 != n2) {
        throw_illegal_arg(env, "Expected two equal-length embeddings");
        return 0.0;
    }
    jfloat *a = env->GetFloatArrayElements(first, nullptr);
    jfloat *b = env->GetFloatArrayElements(second, nullptr);
    if (!a || !b) {
        if (a) env->ReleaseFloatArrayElements(first, a, JNI_ABORT);
        if (b) env->ReleaseFloatArrayElements(second, b, JNI_ABORT);
        hearth::jni::throw_utf8_exception(env, "Could not pin embedding arrays");
        return 0.0;
    }
    double result = 0.0;
    try {
        result = hearth::ai::cosine_similarity_f32(a, b, static_cast<int>(n1));
    } catch (const std::invalid_argument &e) {
        env->ReleaseFloatArrayElements(first, a, JNI_ABORT);
        env->ReleaseFloatArrayElements(second, b, JNI_ABORT);
        throw_illegal_arg(env, e.what());
        return 0.0;
    } catch (const std::exception &e) {
        env->ReleaseFloatArrayElements(first, a, JNI_ABORT);
        env->ReleaseFloatArrayElements(second, b, JNI_ABORT);
        hearth::jni::throw_utf8_exception(env, e.what());
        return 0.0;
    }
    env->ReleaseFloatArrayElements(first, a, JNI_ABORT);
    env->ReleaseFloatArrayElements(second, b, JNI_ABORT);
    return static_cast<jdouble>(result);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hearth_core_ai_models_HearthEmbeddingNative_normalizeInPlace(JNIEnv *env,
                                                                      jobject,
                                                                      jfloatArray vec) {
    if (!vec) return JNI_FALSE;
    const jsize n = env->GetArrayLength(vec);
    if (n <= 0) return JNI_FALSE;
    jfloat *data = env->GetFloatArrayElements(vec, nullptr);
    if (!data) return JNI_FALSE;
    const bool ok = hearth::ai::l2_normalize_f32(data, static_cast<int>(n));
    env->ReleaseFloatArrayElements(vec, data, ok ? 0 : JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_dev_hearth_core_ai_models_HearthEmbeddingNative_batchCosine(JNIEnv *env,
                                                                 jobject,
                                                                 jfloatArray query,
                                                                 jfloatArray flat_matrix,
                                                                 jint count,
                                                                 jint dim,
                                                                 jboolean rows_are_unit) {
    if (!query || !flat_matrix || count < 0 || dim <= 0) {
        throw_illegal_arg(env, "Invalid batch cosine arguments");
        return nullptr;
    }
    const jsize q_len = env->GetArrayLength(query);
    const jsize m_len = env->GetArrayLength(flat_matrix);
    if (q_len != dim || static_cast<int64_t>(m_len) < static_cast<int64_t>(count) * static_cast<int64_t>(dim)) {
        throw_illegal_arg(env, "Batch cosine buffer dimensions mismatch");
        return nullptr;
    }

    jdoubleArray out = env->NewDoubleArray(count);
    if (!out) return nullptr;
    if (count == 0) return out;

    jfloat *q_ptr = env->GetFloatArrayElements(query, nullptr);
    jfloat *m_ptr = env->GetFloatArrayElements(flat_matrix, nullptr);
    if (!q_ptr || !m_ptr) {
        if (q_ptr) env->ReleaseFloatArrayElements(query, q_ptr, JNI_ABORT);
        if (m_ptr) env->ReleaseFloatArrayElements(flat_matrix, m_ptr, JNI_ABORT);
        hearth::jni::throw_utf8_exception(env, "Could not pin batch embedding buffers");
        return nullptr;
    }

    std::vector<double> scores(static_cast<size_t>(count), 0.0);
    try {
        hearth::ai::batch_cosine_f32(
            q_ptr, m_ptr, static_cast<int>(count), static_cast<int>(dim),
            rows_are_unit == JNI_TRUE, scores.data());
    } catch (const std::invalid_argument &e) {
        env->ReleaseFloatArrayElements(query, q_ptr, JNI_ABORT);
        env->ReleaseFloatArrayElements(flat_matrix, m_ptr, JNI_ABORT);
        throw_illegal_arg(env, e.what());
        return nullptr;
    } catch (const std::exception &e) {
        env->ReleaseFloatArrayElements(query, q_ptr, JNI_ABORT);
        env->ReleaseFloatArrayElements(flat_matrix, m_ptr, JNI_ABORT);
        hearth::jni::throw_utf8_exception(env, e.what());
        return nullptr;
    }

    env->ReleaseFloatArrayElements(query, q_ptr, JNI_ABORT);
    env->ReleaseFloatArrayElements(flat_matrix, m_ptr, JNI_ABORT);
    env->SetDoubleArrayRegion(out, 0, count, scores.data());
    return out;
}
