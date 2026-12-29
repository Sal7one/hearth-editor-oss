#include <jni.h>
#include "hearth/media.h"
#include <cstring>
#include <exception>
#include <new>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
std::string path(JNIEnv* env, jbyteArray data) {
    if (!data) throw std::invalid_argument("Missing trim path");
    const jsize size = env->GetArrayLength(data);
    if (size <= 0 || size > 4096) throw std::invalid_argument("Trim path must contain 1..4096 UTF-8 bytes");
    std::string value(static_cast<size_t>(size), '\0');
    env->GetByteArrayRegion(data, 0, size, reinterpret_cast<jbyte*>(value.data()));
    if (env->ExceptionCheck()) throw std::runtime_error("Cannot read trim path");
    if (value.find('\0') != std::string::npos) throw std::invalid_argument("Trim path contains NUL");
    return value;
}
struct Callback {
    JNIEnv* env;
    jobject object;
    jmethodID method;
    static int report(void* context, double fraction) {
        auto& self = *static_cast<Callback*>(context);
        if (self.env->ExceptionCheck()) return 0;
        const jboolean keep = self.env->CallBooleanMethod(self.object, self.method, fraction);
        return !self.env->ExceptionCheck() && keep == JNI_TRUE;
    }
};
jobject reply(JNIEnv* env, HearthStatus status, const uint8_t* error, size_t length) {
    if (env->ExceptionCheck()) return nullptr;
    auto cls = env->FindClass("dev/hearth/nativecore/VideoTrimNativeReply");
    if (!cls) return nullptr;
    auto ctor = env->GetMethodID(cls, "<init>", "(I[B)V");
    if (!ctor) return nullptr;
    auto bytes = env->NewByteArray(static_cast<jsize>(length));
    if (!bytes) return nullptr;
    if (length) env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(length), reinterpret_cast<const jbyte*>(error));
    if (env->ExceptionCheck()) return nullptr;
    return env->NewObject(cls, ctor, static_cast<jint>(status), bytes);
}
// A null audio array is the unchanged plain trim (audio_path == NULL).
jobject run(JNIEnv* env, jbyteArray input, jbyteArray output, jlong inUs, jlong outUs,
            jbyteArray audio, jlong audioInUs, jlong audioOutUs, jlong audioStartUs, jobject progress) {
    HearthBytes error{};
    try {
        const auto in = path(env, input), out = path(env, output);
        const auto clip = audio ? path(env, audio) : std::string();
        if (!progress) throw std::invalid_argument("Missing trim progress callback");
        auto cls = env->GetObjectClass(progress);
        if (!cls) return nullptr;
        auto method = env->GetMethodID(cls, "onProgress", "(D)Z");
        if (!method) return nullptr;
        Callback callback{env, progress, method};
        HearthMediaTrimRequest request{};
        request.struct_size = sizeof(HearthMediaTrimRequest);
        request.abi_version = HEARTH_MEDIA_TRIM_ABI;
        request.input_path = in.c_str();
        request.output_path = out.c_str();
        request.in_us = static_cast<int64_t>(inUs);
        request.out_us = static_cast<int64_t>(outUs);
        request.audio_path = audio ? clip.c_str() : nullptr;
        request.audio_in_us = static_cast<int64_t>(audioInUs);
        request.audio_out_us = static_cast<int64_t>(audioOutUs);
        request.audio_start_us = static_cast<int64_t>(audioStartUs);
        const auto status = hearth_media_trim(&request, Callback::report, &callback, &error);
        const auto result = reply(env, status, error.data, error.length);
        hearth_bytes_release(&error);
        return result;
    } catch (const std::exception& e) {
        hearth_bytes_release(&error);
        const HearthStatus status = dynamic_cast<const std::invalid_argument*>(&e)
            ? HEARTH_INVALID_ARGUMENT : dynamic_cast<const std::bad_alloc*>(&e)
                ? HEARTH_OUT_OF_MEMORY : HEARTH_INTERNAL_ERROR;
        return reply(env, status, reinterpret_cast<const uint8_t*>(e.what()), std::strlen(e.what()));
    } catch (...) {
        hearth_bytes_release(&error);
        return reply(env, HEARTH_INTERNAL_ERROR, reinterpret_cast<const uint8_t*>("Unknown JNI trim failure"), 24);
    }
}
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_VideoTrimNativeBridge_trim(JNIEnv* env, jobject,
        jbyteArray input, jbyteArray output, jlong inUs, jlong outUs, jobject progress) {
    return run(env, input, output, inUs, outUs, nullptr, 0, 0, 0, progress);
}
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_VideoTrimNativeBridge_trimWithAudio(JNIEnv* env, jobject,
        jbyteArray input, jbyteArray output, jlong inUs, jlong outUs, jbyteArray audio,
        jlong audioInUs, jlong audioOutUs, jlong audioStartUs, jobject progress) {
    if (!audio) {
        static constexpr char message[] = "Missing A1 audio clip path";
        return reply(env, HEARTH_INVALID_ARGUMENT, reinterpret_cast<const uint8_t*>(message), sizeof(message) - 1);
    }
    return run(env, input, output, inUs, outUs, audio, audioInUs, audioOutUs, audioStartUs, progress);
}

// Sequence v1: parallel arrays describe the segments; canvas = [width, height, fpsNum, fpsDen, rate].
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_VideoTrimNativeBridge_renderSequence(JNIEnv* env, jobject,
        jintArray kinds, jobjectArray paths, jlongArray ins, jlongArray outs, jintArray widths,
        jintArray heights, jbyteArray output, jintArray canvas, jbyteArray audio, jlong audioInUs,
        jlong audioOutUs, jlong audioStartUs, jobject progress) {
    HearthBytes error{};
    try {
        if (!kinds || !paths || !ins || !outs || !widths || !heights || !canvas || !progress)
            throw std::invalid_argument("Missing sequence argument");
        const jsize count = env->GetArrayLength(kinds);
        if (count < 1 || count > 64 || env->GetArrayLength(paths) != count || env->GetArrayLength(ins) != count ||
            env->GetArrayLength(outs) != count || env->GetArrayLength(widths) != count ||
            env->GetArrayLength(heights) != count || env->GetArrayLength(canvas) != 5)
            throw std::invalid_argument("Sequence arrays must have matching lengths of 1..64");
        std::vector<jint> kind(count), width(count), height(count), size(5);
        std::vector<jlong> in(count), out(count);
        env->GetIntArrayRegion(kinds, 0, count, kind.data());
        env->GetIntArrayRegion(widths, 0, count, width.data());
        env->GetIntArrayRegion(heights, 0, count, height.data());
        env->GetIntArrayRegion(canvas, 0, 5, size.data());
        env->GetLongArrayRegion(ins, 0, count, in.data());
        env->GetLongArrayRegion(outs, 0, count, out.data());
        if (env->ExceptionCheck()) throw std::runtime_error("Cannot read sequence arrays");
        std::vector<std::string> names;
        names.reserve(static_cast<size_t>(count));
        for (jsize i = 0; i < count; ++i) {
            auto item = static_cast<jbyteArray>(env->GetObjectArrayElement(paths, i));
            if (env->ExceptionCheck()) throw std::runtime_error("Cannot read sequence path");
            names.push_back(path(env, item));
            env->DeleteLocalRef(item);
        }
        const auto target = path(env, output);
        const auto clip = audio ? path(env, audio) : std::string();
        auto cls = env->GetObjectClass(progress);
        if (!cls) return nullptr;
        auto method = env->GetMethodID(cls, "onProgress", "(D)Z");
        if (!method) return nullptr;
        Callback callback{env, progress, method};
        std::vector<HearthSequenceSegment> segments(static_cast<size_t>(count));
        for (jsize i = 0; i < count; ++i)
            segments[i] = {static_cast<uint32_t>(kind[i]), names[i].c_str(), static_cast<int64_t>(in[i]),
                static_cast<int64_t>(out[i]), static_cast<int32_t>(width[i]), static_cast<int32_t>(height[i])};
        HearthMediaSequenceRequest request{};
        request.struct_size = sizeof(request);
        request.abi_version = HEARTH_MEDIA_SEQUENCE_ABI;
        request.segments = segments.data();
        request.segment_count = static_cast<uint32_t>(count);
        request.output_path = target.c_str();
        request.canvas_width = size[0];
        request.canvas_height = size[1];
        request.fps_num = size[2];
        request.fps_den = size[3];
        request.sample_rate = size[4];
        request.audio_path = audio ? clip.c_str() : nullptr;
        request.audio_in_us = static_cast<int64_t>(audioInUs);
        request.audio_out_us = static_cast<int64_t>(audioOutUs);
        request.audio_start_us = static_cast<int64_t>(audioStartUs);
        const auto status = hearth_media_render_sequence(&request, Callback::report, &callback, &error);
        const auto result = reply(env, status, error.data, error.length);
        hearth_bytes_release(&error);
        return result;
    } catch (const std::exception& e) {
        hearth_bytes_release(&error);
        const HearthStatus status = dynamic_cast<const std::invalid_argument*>(&e)
            ? HEARTH_INVALID_ARGUMENT : dynamic_cast<const std::bad_alloc*>(&e)
                ? HEARTH_OUT_OF_MEMORY : HEARTH_INTERNAL_ERROR;
        return reply(env, status, reinterpret_cast<const uint8_t*>(e.what()), std::strlen(e.what()));
    } catch (...) {
        hearth_bytes_release(&error);
        return reply(env, HEARTH_INTERNAL_ERROR, reinterpret_cast<const uint8_t*>("Unknown JNI sequence failure"), 28);
    }
}
