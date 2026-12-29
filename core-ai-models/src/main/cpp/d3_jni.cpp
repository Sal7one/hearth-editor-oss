// Thin JNI adapter (Protocol v3) for the resident D3 Edge session using Hearth's shared
// common/gpu_policy.h, common/jni_support.h, and common/lease_registry.h primitives.
#include <jni.h>
#include <cstdint>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>
#include "common/gpu_policy.h"
#include "common/jni_support.h"
#include "common/lease_registry.h"
#include "d3_session.h"

namespace {
using hearth::d3::Session;

stt::concurrency::LeaseRegistry<Session> sessions;
} // namespace

// Bumped with every signature change: Kotlin refuses a stale library instead of calling a
// function whose arguments no longer line up.
extern "C" JNIEXPORT jint JNICALL
Java_dev_hearth_core_ai_models_D3SessionNative_protocolVersion(JNIEnv *, jobject) { return 3; }

extern "C" JNIEXPORT void JNICALL
Java_dev_hearth_core_ai_models_D3SessionNative_configureCacheDir(JNIEnv *env, jobject, jbyteArray cache_dir) {
    try {
        hearth::d3::configure_cache_dir(
            hearth::jni::read_utf8_bytes(env, cache_dir, 4096, "D3 cache directory"));
    } catch (const std::exception &e) {
        hearth::jni::throw_utf8_exception(env, e.what());
    } catch (...) {
        hearth::jni::throw_utf8_exception(env, "Unknown D3 cache config failure");
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_hearth_core_ai_models_D3SessionNative_open(JNIEnv *env,
                                                    jobject,
                                                    jbyteArray model,
                                                    jbyteArray projector,
                                                    jint threads,
                                                    jint compute_mode) {
    try {
        auto session = std::make_unique<Session>(
            hearth::jni::read_utf8_bytes(env, model, 4096, "D3 model path"),
            hearth::jni::read_utf8_bytes(env, projector, 4096, "D3 projector path"),
            static_cast<int>(threads),
            hearth::ai::parse_compute_mode(static_cast<int>(compute_mode)));
        return static_cast<jlong>(sessions.insert(std::move(session)));
    } catch (const std::exception &e) {
        hearth::jni::throw_utf8_exception(env, e.what());
    } catch (...) {
        hearth::jni::throw_utf8_exception(env, "Unknown D3 failure");
    }
    return 0;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_D3SessionNative_info(JNIEnv *env, jobject, jlong handle) {
    return hearth::jni::guarded_lease_call(env, sessions, handle, "D3",
        [](Session &session) { return session.info(); });
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_D3SessionNative_benchmark(JNIEnv *env, jobject, jlong handle, jlong request_id) {
    return hearth::jni::guarded_lease_call(env, sessions, handle, "D3",
        [request_id](Session &session) { return session.benchmark(static_cast<uint64_t>(request_id)); });
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_D3SessionNative_answer(JNIEnv *env, jobject, jlong handle, jlong request_id, jbyteArray request, jbyteArray image) {
    return hearth::jni::guarded_lease_call(env, sessions, handle, "D3", [&](Session &session) {
        const auto body = hearth::jni::read_utf8_bytes(env, request, 65536, "D3 request");
        if (!image) return session.answer(static_cast<uint64_t>(request_id), body, nullptr, 0);
        const auto encoded = hearth::jni::read_raw_bytes(env, image, 4u * 1024 * 1024, "D3 image");
        return session.answer(static_cast<uint64_t>(request_id), body, encoded.data(), encoded.size());
    });
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_D3SessionNative_plan(JNIEnv *env, jobject, jlong handle, jlong request_id, jbyteArray request, jbyteArray image) {
    return hearth::jni::guarded_lease_call(env, sessions, handle, "D3", [&](Session &session) {
        const auto body = hearth::jni::read_utf8_bytes(env, request, 65536, "D3 plan request");
        if (!image) return session.plan(static_cast<uint64_t>(request_id), body, nullptr, 0);
        const auto encoded = hearth::jni::read_raw_bytes(env, image, 4u * 1024 * 1024, "D3 image");
        return session.plan(static_cast<uint64_t>(request_id), body, encoded.data(), encoded.size());
    });
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_D3SessionNative_warm(JNIEnv *env, jobject, jlong handle, jlong request_id, jbyteArray image) {
    return hearth::jni::guarded_lease_call(env, sessions, handle, "D3", [&](Session &session) {
        if (!image) return session.warm(static_cast<uint64_t>(request_id), nullptr, 0);
        const auto encoded = hearth::jni::read_raw_bytes(env, image, 4u * 1024 * 1024, "D3 image");
        return session.warm(static_cast<uint64_t>(request_id), encoded.data(), encoded.size());
    });
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_D3SessionNative_answerVideo(JNIEnv *env, jobject, jlong handle, jlong request_id, jbyteArray request,
    jobjectArray frames, jlongArray indices, jdouble fps, jint width, jint height) {
    return hearth::jni::guarded_lease_call(env, sessions, handle, "D3", [&](Session &session) {
        const auto body = hearth::jni::read_utf8_bytes(env, request, 65536, "D3 video request");
        if (!frames || !indices || width <= 0 || height <= 0) throw std::runtime_error("Invalid D3 video input");
        const jsize count = env->GetArrayLength(frames);
        if (count < 2 || count > 32 || env->GetArrayLength(indices) != count) throw std::runtime_error("Invalid D3 frame count");
        hearth::d3::VideoInput video;
        video.source_fps = fps;
        video.width = static_cast<uint32_t>(width);
        video.height = static_cast<uint32_t>(height);
        std::vector<jlong> source(static_cast<size_t>(count));
        env->GetLongArrayRegion(indices, 0, count, source.data());
        if (env->ExceptionCheck()) throw std::runtime_error("Could not read D3 frame indices");
        for (jsize i = 0; i < count; ++i) {
            auto entry = static_cast<jbyteArray>(env->GetObjectArrayElement(frames, i));
            auto frame = hearth::jni::read_raw_bytes(env, entry, 2u * 1024 * 1024, "D3 video frame");
            env->DeleteLocalRef(entry);
            video.frames.push_back(std::move(frame));
            video.source_indices.push_back(static_cast<int64_t>(source[static_cast<size_t>(i)]));
        }
        return session.answer_video(static_cast<uint64_t>(request_id), body, video);
    });
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hearth_core_ai_models_D3SessionNative_cancel(JNIEnv *, jobject, jlong handle, jlong request_id) {
    if (const auto session = sessions.acquire(static_cast<std::int64_t>(handle))) {
        session->cancel(static_cast<uint64_t>(request_id));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hearth_core_ai_models_D3SessionNative_close(JNIEnv *env, jobject, jlong handle) {
    hearth::jni::guarded_lease_close(env, sessions, handle, "D3");
}
