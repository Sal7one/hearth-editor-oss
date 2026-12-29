#include <jni.h>
#include "hearth/asr.h"
#include "hearth/media.h"
#include "hearth/text_translation.h"
#include <climits>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
struct Owned {
    HearthBytes value{};
    ~Owned() { hearth_bytes_release(&value); }
    Owned(const Owned&) = delete;
    Owned& operator=(const Owned&) = delete;
    Owned() = default;
};
std::string input(JNIEnv* env, jbyteArray array) {
    if (!array) throw std::invalid_argument("Missing UTF-8 input");
    const jsize size = env->GetArrayLength(array);
    if (size < 0 || size > 1024 * 1024) throw std::invalid_argument("UTF-8 input exceeds limit");
    std::string value(static_cast<size_t>(size), '\0');
    if (size) env->GetByteArrayRegion(array, 0, size, reinterpret_cast<jbyte*>(value.data()));
    if (env->ExceptionCheck()) throw std::runtime_error("JNI byte input failed");
    if (value.find('\0') != std::string::npos) throw std::invalid_argument("UTF-8 input contains NUL");
    return value;
}
jbyteArray array_from(JNIEnv* env, const HearthBytes& bytes) {
    if (bytes.length > INT_MAX) throw std::overflow_error("Native output exceeds JNI array size");
    auto* result = env->NewByteArray(static_cast<jsize>(bytes.length));
    if (result && bytes.length) env->SetByteArrayRegion(result, 0, static_cast<jsize>(bytes.length),
                                                        reinterpret_cast<const jbyte*>(bytes.data));
    return result;
}
jobject reply(JNIEnv* env, HearthStatus status, uint64_t handle,
              const HearthBytes& payload, const HearthBytes& error) {
    if (env->ExceptionCheck()) return nullptr;
    auto* cls = env->FindClass("dev/hearth/nativecore/NativeReply");
    if (!cls) return nullptr;
    auto ctor = env->GetMethodID(cls, "<init>", "(IJ[B[B)V");
    if (!ctor) { env->DeleteLocalRef(cls); return nullptr; }
    auto data = array_from(env, payload);
    auto cause = array_from(env, error);
    if (!data || !cause || env->ExceptionCheck()) {
        if (data) env->DeleteLocalRef(data);
        if (cause) env->DeleteLocalRef(cause);
        env->DeleteLocalRef(cls);
        return nullptr;
    }
    auto* object = env->NewObject(cls, ctor, static_cast<jint>(status), static_cast<jlong>(handle), data, cause);
    env->DeleteLocalRef(data); env->DeleteLocalRef(cause); env->DeleteLocalRef(cls);
    return object;
}
template <typename Body>
jobject guarded(JNIEnv* env, Body body) {
    Owned payload, error;
    uint64_t handle = 0;
    HearthStatus status = HEARTH_INTERNAL_ERROR;
    std::string exception_message;
    try { status = body(handle, payload.value, error.value); }
    catch (const std::invalid_argument& e) {
        status = HEARTH_INVALID_ARGUMENT;
        exception_message = e.what();
    } catch (const std::exception& e) {
        status = HEARTH_INTERNAL_ERROR;
        exception_message = e.what();
    } catch (...) { return nullptr; }
    if (!exception_message.empty()) {
        error.value = HearthBytes{sizeof(HearthBytes),
            reinterpret_cast<uint8_t*>(exception_message.data()), exception_message.size(), nullptr, nullptr};
    }
    return reply(env, status, handle, payload.value, error.value);
}
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_mediaProbe(JNIEnv* env, jobject, jbyteArray path) {
    return guarded(env, [&](uint64_t&, HearthBytes& out, HearthBytes& err) {
        const auto p = input(env, path); return hearth_media_probe(p.c_str(), &out, &err);
    });
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_mediaRun(JNIEnv* env, jobject, jbyteArray request) {
    return guarded(env, [&](uint64_t&, HearthBytes& out, HearthBytes& err) {
        const auto r = input(env, request); return hearth_media_run(r.c_str(), &out, &err);
    });
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_mediaExtract(JNIEnv* env, jobject, jbyteArray input_path,
        jbyteArray output_path, jbyteArray format, jint sample_rate, jint bitrate) {
    return guarded(env, [&](uint64_t&, HearthBytes&, HearthBytes& err) {
        const auto in = input(env, input_path), out = input(env, output_path), fmt = input(env, format);
        return hearth_media_extract_audio(in.c_str(), out.c_str(), fmt.c_str(), sample_rate, bitrate,
                                          nullptr, nullptr, &err);
    });
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_mediaExtractWithProgress(JNIEnv* env, jobject,
        jbyteArray input_path, jbyteArray output_path, jbyteArray format,
        jint sample_rate, jint bitrate, jobject progress) {
    return guarded(env, [&](uint64_t&, HearthBytes&, HearthBytes& err) {
        if (!progress) throw std::invalid_argument("Missing media progress callback");
        auto* progress_class = env->GetObjectClass(progress);
        if (!progress_class) return HEARTH_INTERNAL_ERROR;
        auto* method = env->GetMethodID(progress_class, "onProgress", "(D)Z");
        env->DeleteLocalRef(progress_class);
        if (!method) return HEARTH_INTERNAL_ERROR;
        const auto in = input(env, input_path), out = input(env, output_path), fmt = input(env, format);
        struct Callback {
            JNIEnv* env;
            jobject progress;
            jmethodID method;
        } callback{env, progress, method};
        const auto invoke = [](void* context, double fraction) -> int {
            auto& cb = *static_cast<Callback*>(context);
            const auto keep_going = cb.env->CallBooleanMethod(cb.progress, cb.method, fraction);
            return cb.env->ExceptionCheck() ? 0 : (keep_going == JNI_TRUE ? 1 : 0);
        };
        return hearth_media_extract_audio(in.c_str(), out.c_str(), fmt.c_str(), sample_rate,
                                          bitrate, invoke, &callback, &err);
    });
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_asrDescribe(JNIEnv* env, jobject,
        jbyteArray path, jbyteArray symbol) {
    return guarded(env, [&](uint64_t&, HearthBytes& out, HearthBytes& err) {
        const auto p = input(env, path), s = input(env, symbol);
        return hearth_asr_describe(p.c_str(), s.c_str(), &out, &err);
    });
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_asrOpen(JNIEnv* env, jobject,
        jbyteArray path, jbyteArray symbol, jbyteArray config) {
    return guarded(env, [&](uint64_t& handle, HearthBytes&, HearthBytes& err) {
        const auto p = input(env, path), s = input(env, symbol), c = input(env, config);
        return hearth_asr_open(p.c_str(), s.c_str(), c.c_str(), &handle, &err);
    });
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_asrPush(JNIEnv* env, jobject,
        jlong handle, jfloatArray source, jlong first_sample) {
    return guarded(env, [&](uint64_t&, HearthBytes& out, HearthBytes& err) {
        if (!source) throw std::invalid_argument("Missing ASR samples");
        const jsize count = env->GetArrayLength(source);
        if (count < 1 || count > 16000) throw std::invalid_argument("ASR push requires 1..16000 samples");
        std::vector<float> samples(static_cast<size_t>(count));
        env->GetFloatArrayRegion(source, 0, count, samples.data());
        if (env->ExceptionCheck()) throw std::runtime_error("JNI float input failed");
        return hearth_asr_push(static_cast<uint64_t>(handle), samples.data(), samples.size(),
                               static_cast<int64_t>(first_sample), &out, &err);
    });
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_asrPushPcm16(JNIEnv* env, jobject,
        jlong handle, jshortArray source, jlong first_sample) {
    return guarded(env, [&](uint64_t&, HearthBytes& out, HearthBytes& err) {
        if (!source) throw std::invalid_argument("Missing ASR PCM16 samples");
        const jsize count = env->GetArrayLength(source);
        if (count < 1 || count > 16000) throw std::invalid_argument("ASR PCM16 push requires 1..16000 samples");
        std::vector<int16_t> samples(static_cast<size_t>(count));
        env->GetShortArrayRegion(source, 0, count, reinterpret_cast<jshort*>(samples.data()));
        if (env->ExceptionCheck()) throw std::runtime_error("JNI PCM16 input failed");
        return hearth_asr_push_pcm16(static_cast<uint64_t>(handle), samples.data(), samples.size(),
                                     static_cast<int64_t>(first_sample), &out, &err);
    });
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_asrFinish(JNIEnv* env, jobject, jlong handle) {
    return guarded(env, [&](uint64_t&, HearthBytes& out, HearthBytes& err) {
        return hearth_asr_finish(static_cast<uint64_t>(handle), &out, &err);
    });
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_asrPoll(JNIEnv* env, jobject, jlong handle) {
    return guarded(env, [&](uint64_t&, HearthBytes& out, HearthBytes& err) {
        return hearth_asr_poll(static_cast<uint64_t>(handle), &out, &err);
    });
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_asrReset(JNIEnv* env, jobject, jlong handle) {
    return guarded(env, [&](uint64_t&, HearthBytes&, HearthBytes& err) {
        return hearth_asr_reset(static_cast<uint64_t>(handle), &err);
    });
}
extern "C" JNIEXPORT jint JNICALL
Java_dev_hearth_nativecore_NativeBridge_asrInterrupt(JNIEnv*, jobject, jlong handle) {
    return hearth_asr_interrupt(static_cast<uint64_t>(handle));
}
extern "C" JNIEXPORT jint JNICALL
Java_dev_hearth_nativecore_NativeBridge_asrClose(JNIEnv*, jobject, jlong handle) {
    return hearth_asr_close(static_cast<uint64_t>(handle));
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_textDescribe(JNIEnv* env, jobject,
        jbyteArray path, jbyteArray symbol) {
    return guarded(env, [&](uint64_t&, HearthBytes& out, HearthBytes& err) {
        const auto p = input(env, path), s = input(env, symbol);
        return hearth_text_describe(p.c_str(), s.c_str(), &out, &err);
    });
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_textOpen(JNIEnv* env, jobject,
        jbyteArray path, jbyteArray symbol, jbyteArray config) {
    return guarded(env, [&](uint64_t& handle, HearthBytes&, HearthBytes& err) {
        const auto p = input(env, path), s = input(env, symbol), c = input(env, config);
        return hearth_text_open(p.c_str(), s.c_str(), c.c_str(), &handle, &err);
    });
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_NativeBridge_textTranslate(JNIEnv* env, jobject,
        jlong handle, jbyteArray source, jbyteArray source_language,
        jbyteArray target_language, jlong segment, jlong revision) {
    return guarded(env, [&](uint64_t&, HearthBytes& out, HearthBytes& err) {
        const auto text = input(env, source), from = input(env, source_language),
            to = input(env, target_language);
        return hearth_text_translate(static_cast<uint64_t>(handle), text.data(),
            text.size(), from.c_str(), to.c_str(), static_cast<uint64_t>(segment),
            static_cast<uint64_t>(revision), &out, &err);
    });
}
extern "C" JNIEXPORT jint JNICALL
Java_dev_hearth_nativecore_NativeBridge_textInterrupt(JNIEnv*, jobject, jlong handle) {
    return hearth_text_interrupt(static_cast<uint64_t>(handle));
}
extern "C" JNIEXPORT jint JNICALL
Java_dev_hearth_nativecore_NativeBridge_textClose(JNIEnv*, jobject, jlong handle) {
    return hearth_text_close(static_cast<uint64_t>(handle));
}
