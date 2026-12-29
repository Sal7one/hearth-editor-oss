// Thin JNI adapter (Protocol v4) for Hearth's on-device Unlimited-SVG engine using Hearth's
// shared common/jni_support.h + common/lease_registry.h primitives.
#include <jni.h>
#include <cstdint>
#include <memory>
#include <stdexcept>
#include <string>
#include "common/gpu_policy.h"
#include "common/jni_support.h"
#include "common/lease_registry.h"
#include "svg_session.h"

namespace {
using hearth::svg::SvgSession;
using hearth::svg::VectorizeOptions;

stt::concurrency::LeaseRegistry<SvgSession> svg_sessions;
} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_protocolVersion(JNIEnv *, jobject) {
    return 4;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_configureCacheDir(JNIEnv *env,
                                                                    jobject,
                                                                    jbyteArray cache_dir) {
    try {
        hearth::svg::configure_cache_dir(
            hearth::jni::read_utf8_bytes(env, cache_dir, 4096, "cache directory"));
    } catch (const std::exception &e) {
        hearth::jni::throw_utf8_exception(env, e.what());
    } catch (...) {
        hearth::jni::throw_utf8_exception(env, "Unknown cache dir configuration failure");
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_runtimeDiagnostics(JNIEnv *env, jobject) {
    try {
        return hearth::jni::to_jbyte_array(env, hearth::svg::runtime_diagnostics_json(), "diagnostics");
    } catch (const std::exception &e) {
        hearth::jni::throw_utf8_exception(env, e.what());
    } catch (...) {
        hearth::jni::throw_utf8_exception(env, "Unknown runtime diagnostics failure");
    }
    return nullptr;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_inspectProjector(JNIEnv *env,
                                                                   jobject,
                                                                   jbyteArray projector_path) {
    try {
        const auto path = hearth::jni::read_utf8_bytes(env, projector_path, 4096, "projector path");
        return hearth::jni::to_jbyte_array(env, hearth::svg::inspect_projector_json(path), "projector info");
    } catch (const std::exception &e) {
        hearth::jni::throw_utf8_exception(env, e.what());
    } catch (...) {
        hearth::jni::throw_utf8_exception(env, "Unknown projector inspection failure");
    }
    return nullptr;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_quantizeProjectorQ8(JNIEnv *env,
                                                                      jobject,
                                                                      jbyteArray input_path,
                                                                      jbyteArray output_path,
                                                                      jint threads,
                                                                      jobject progress_cb) {
    try {
        const auto in_path = hearth::jni::read_utf8_bytes(env, input_path, 4096, "input projector path");
        const auto out_path = hearth::jni::read_utf8_bytes(env, output_path, 4096, "output projector path");

        jmethodID on_progress = nullptr;
        if (progress_cb) {
            jclass cls = env->GetObjectClass(progress_cb);
            if (cls) {
                on_progress = env->GetMethodID(cls, "onProgress", "(JJ)V");
                env->DeleteLocalRef(cls);
            }
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                on_progress = nullptr;
            }
        }

        const std::string result = hearth::svg::quantize_projector_q8_json(
            in_path,
            out_path,
            static_cast<int>(threads),
            [&](int64_t done, int64_t total) {
                if (!progress_cb || !on_progress || env->ExceptionCheck()) return;
                env->CallVoidMethod(
                    progress_cb, on_progress, static_cast<jlong>(done), static_cast<jlong>(total));
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                }
            });
        return hearth::jni::to_jbyte_array(env, result, "quantize result");
    } catch (const std::exception &e) {
        hearth::jni::throw_utf8_exception(env, e.what());
    } catch (...) {
        hearth::jni::throw_utf8_exception(env, "Unknown projector quantization failure");
    }
    return nullptr;
}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_open(JNIEnv *env,
                                                       jobject,
                                                       jbyteArray model,
                                                       jbyteArray projector,
                                                       jint threads,
                                                       jint n_ctx,
                                                       jint compute_mode) {
    try {
        auto session = std::make_unique<SvgSession>(
            hearth::jni::read_utf8_bytes(env, model, 4096, "model path"),
            hearth::jni::read_utf8_bytes(env, projector, 4096, "projector path"),
            static_cast<int>(threads),
            static_cast<int>(n_ctx),
            hearth::ai::parse_compute_mode(static_cast<int>(compute_mode)));
        return static_cast<jlong>(svg_sessions.insert(std::move(session)));
    } catch (const std::exception &e) {
        hearth::jni::throw_utf8_exception(env, e.what());
    } catch (...) {
        hearth::jni::throw_utf8_exception(env, "Unknown Unlimited-SVG load failure");
    }
    return 0;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_info(JNIEnv *env, jobject, jlong handle) {
    return hearth::jni::guarded_lease_call(env, svg_sessions, handle, "Unlimited-SVG",
        [](SvgSession &session) { return session.info(); });
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_verifyProjector(JNIEnv *env, jobject, jlong handle) {
    return hearth::jni::guarded_lease_call(env, svg_sessions, handle, "Unlimited-SVG",
        [](SvgSession &session) { return session.verify_projector(); });
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_benchmark(JNIEnv *env,
                                                            jobject,
                                                            jlong handle,
                                                            jlong request_id) {
    return hearth::jni::guarded_lease_call(env, svg_sessions, handle, "Unlimited-SVG",
        [request_id](SvgSession &session) {
            return session.benchmark(static_cast<uint64_t>(request_id));
        });
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_vectorize(JNIEnv *env,
                                                            jobject,
                                                            jlong handle,
                                                            jlong request_id,
                                                            jbyteArray png_bytes,
                                                            jfloat temperature,
                                                            jint max_tokens,
                                                            jint vision_side,
                                                            jobject callback) {
    return hearth::jni::guarded_lease_call(env, svg_sessions, handle, "Unlimited-SVG",
        [&](SvgSession &session) {
            const auto png = hearth::jni::read_raw_bytes(env, png_bytes, 24u * 1024u * 1024u, "PNG input");
            VectorizeOptions options;
            options.temperature = static_cast<float>(temperature);
            options.max_tokens = static_cast<int>(max_tokens);
            options.vision_side = static_cast<int>(vision_side);

            jmethodID on_delta_method = nullptr;
            if (callback) {
                jclass cb_class = env->GetObjectClass(callback);
                if (cb_class) {
                    on_delta_method = env->GetMethodID(cb_class, "onDelta", "([BI)V");
                    env->DeleteLocalRef(cb_class);
                }
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                    on_delta_method = nullptr;
                }
            }

            return session.vectorize(
                static_cast<uint64_t>(request_id),
                png.data(),
                png.size(),
                options,
                [&](const std::string &delta, int tokens) {
                    if (!callback || !on_delta_method || delta.empty()) return;
                    if (env->ExceptionCheck()) return;
                    auto arr = env->NewByteArray(static_cast<jsize>(delta.size()));
                    if (!arr) return;
                    env->SetByteArrayRegion(
                        arr, 0, static_cast<jsize>(delta.size()),
                        reinterpret_cast<const jbyte *>(delta.data()));
                    env->CallVoidMethod(callback, on_delta_method, arr, static_cast<jint>(tokens));
                    env->DeleteLocalRef(arr);
                    if (env->ExceptionCheck()) {
                        env->ExceptionClear();
                    }
                });
        });
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_continueVectorize(JNIEnv *env,
                                                                    jobject,
                                                                    jlong handle,
                                                                    jlong request_id,
                                                                    jbyteArray png_bytes,
                                                                    jbyteArray existing_svg,
                                                                    jfloat temperature,
                                                                    jint max_tokens,
                                                                    jint vision_side,
                                                                    jboolean break_repetition,
                                                                    jobject callback) {
    return hearth::jni::guarded_lease_call(env, svg_sessions, handle, "Unlimited-SVG",
        [&](SvgSession &session) {
            const auto png = hearth::jni::read_raw_bytes(env, png_bytes, 24u * 1024u * 1024u, "PNG input");
            const auto existing = (existing_svg && env->GetArrayLength(existing_svg) > 0)
                ? hearth::jni::read_utf8_bytes(env, existing_svg, 2u * 1024u * 1024u, "existing SVG")
                : std::string();
            VectorizeOptions options;
            options.temperature = static_cast<float>(temperature);
            options.max_tokens = static_cast<int>(max_tokens);
            options.vision_side = static_cast<int>(vision_side);
            options.break_repetition = (break_repetition == JNI_TRUE);

            jmethodID on_delta_method = nullptr;
            if (callback) {
                jclass cb_class = env->GetObjectClass(callback);
                if (cb_class) {
                    on_delta_method = env->GetMethodID(cb_class, "onDelta", "([BI)V");
                    env->DeleteLocalRef(cb_class);
                }
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                    on_delta_method = nullptr;
                }
            }

            return session.continue_vectorize(
                static_cast<uint64_t>(request_id),
                png.data(),
                png.size(),
                existing,
                options,
                [&](const std::string &delta, int tokens) {
                    if (!callback || !on_delta_method || delta.empty()) return;
                    if (env->ExceptionCheck()) return;
                    auto arr = env->NewByteArray(static_cast<jsize>(delta.size()));
                    if (!arr) return;
                    env->SetByteArrayRegion(
                        arr, 0, static_cast<jsize>(delta.size()),
                        reinterpret_cast<const jbyte *>(delta.data()));
                    env->CallVoidMethod(callback, on_delta_method, arr, static_cast<jint>(tokens));
                    env->DeleteLocalRef(arr);
                    if (env->ExceptionCheck()) {
                        env->ExceptionClear();
                    }
                });
        });
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_trimMemory(JNIEnv *env, jobject, jlong handle) {
    try {
        if (const auto session = svg_sessions.acquire(static_cast<std::int64_t>(handle))) {
            session->trim_memory();
        }
    } catch (const std::exception &e) {
        hearth::jni::throw_utf8_exception(env, e.what());
    } catch (...) {
        hearth::jni::throw_utf8_exception(env, "Unknown Unlimited-SVG trim failure");
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_stopKeep(JNIEnv *, jobject, jlong handle, jlong request_id) {
    if (const auto session = svg_sessions.acquire(static_cast<std::int64_t>(handle))) {
        session->stop_keep(static_cast<uint64_t>(request_id));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_cancel(JNIEnv *, jobject, jlong handle, jlong request_id) {
    if (const auto session = svg_sessions.acquire(static_cast<std::int64_t>(handle))) {
        session->cancel(static_cast<uint64_t>(request_id));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hearth_core_ai_models_UnlimitedSvgNative_close(JNIEnv *env, jobject, jlong handle) {
    hearth::jni::guarded_lease_close(env, svg_sessions, handle, "Unlimited-SVG");
}
