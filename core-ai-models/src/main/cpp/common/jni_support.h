// Reusable Hearth JNI boundary utilities shared across D3 Edge, Unlimited-SVG, and future
// on-device native engines (mirrors Sal7one/Hearth common-jni safety invariants: UTF-8 exact
// exceptions, bounded copies that never pin JVM arrays across blocking native work, and 100%
// exception guards on exported JNI symbols).
#pragma once

#include <jni.h>
#include <cstddef>
#include <cstdint>
#include <stdexcept>
#include <string>
#include <vector>
#include "lease_registry.h"

namespace hearth::jni {

inline void throw_utf8_exception(JNIEnv *env, const std::string &message,
                                 const char *exception_class = "java/lang/IllegalStateException") {
    if (!env || env->ExceptionCheck()) return;
    // Decode UTF-8 explicitly via Java's String(byte[], "UTF-8") instead of NewStringUTF (modified UTF-8).
    auto data = env->NewByteArray(static_cast<jsize>(message.size()));
    if (!data) return;
    if (!message.empty()) {
        env->SetByteArrayRegion(
            data, 0, static_cast<jsize>(message.size()),
            reinterpret_cast<const jbyte *>(message.data()));
    }
    if (env->ExceptionCheck()) {
        env->DeleteLocalRef(data);
        return;
    }
    auto string_class = env->FindClass("java/lang/String");
    if (!string_class) {
        env->DeleteLocalRef(data);
        return;
    }
    auto charset = env->NewStringUTF("UTF-8");
    const auto string_ctor = env->GetMethodID(string_class, "<init>", "([BLjava/lang/String;)V");
    jobject text = (charset && string_ctor)
        ? env->NewObject(string_class, string_ctor, data, charset)
        : nullptr;
    env->DeleteLocalRef(data);
    if (charset) env->DeleteLocalRef(charset);
    env->DeleteLocalRef(string_class);
    if (!text || env->ExceptionCheck()) {
        if (text) env->DeleteLocalRef(text);
        return;
    }
    auto error_class = env->FindClass(exception_class);
    if (!error_class) {
        env->DeleteLocalRef(text);
        return;
    }
    const auto error_ctor = env->GetMethodID(error_class, "<init>", "(Ljava/lang/String;)V");
    if (error_ctor) {
        auto instance = static_cast<jthrowable>(env->NewObject(error_class, error_ctor, text));
        if (instance) {
            env->Throw(instance);
            env->DeleteLocalRef(instance);
        }
    }
    env->DeleteLocalRef(error_class);
    env->DeleteLocalRef(text);
}

inline std::string read_utf8_bytes(JNIEnv *env, jbyteArray bytes, size_t limit, const char *label = "argument") {
    if (!bytes) throw std::runtime_error(std::string("Missing ") + label);
    const jsize size = env->GetArrayLength(bytes);
    if (size <= 0 || static_cast<size_t>(size) > limit) {
        throw std::runtime_error(std::string("Invalid ") + label + " length");
    }
    std::string out(static_cast<size_t>(size), '\0');
    env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte *>(out.data()));
    if (env->ExceptionCheck()) throw std::runtime_error(std::string("Could not read ") + label);
    return out;
}

// Copies out of the JVM heap immediately so no array stays pinned during long inference calls.
inline std::vector<unsigned char> read_raw_bytes(JNIEnv *env, jbyteArray bytes, size_t limit,
                                                 const char *label = "buffer") {
    if (!bytes) throw std::runtime_error(std::string("Missing ") + label);
    const jsize size = env->GetArrayLength(bytes);
    if (size <= 0 || static_cast<size_t>(size) > limit) {
        throw std::runtime_error(std::string("Invalid ") + label + " length");
    }
    std::vector<unsigned char> out(static_cast<size_t>(size));
    env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte *>(out.data()));
    if (env->ExceptionCheck()) throw std::runtime_error(std::string("Could not read ") + label);
    return out;
}

inline jbyteArray to_jbyte_array(JNIEnv *env, const std::string &value, const char *label = "response") {
    auto output = env->NewByteArray(static_cast<jsize>(value.size()));
    if (!output) throw std::runtime_error(std::string("Could not allocate ") + label);
    if (!value.empty()) {
        env->SetByteArrayRegion(
            output, 0, static_cast<jsize>(value.size()),
            reinterpret_cast<const jbyte *>(value.data()));
    }
    return output;
}

template <typename Session, typename Call>
jbyteArray guarded_lease_call(JNIEnv *env,
                              stt::concurrency::LeaseRegistry<Session> &registry,
                              jlong handle,
                              const char *engine_name,
                              Call call) {
    try {
        const auto session = registry.acquire(static_cast<std::int64_t>(handle));
        if (!session) throw std::runtime_error(std::string(engine_name) + " session is closed");
        return to_jbyte_array(env, call(*session), engine_name);
    } catch (const std::exception &e) {
        throw_utf8_exception(env, e.what());
    } catch (...) {
        throw_utf8_exception(env, std::string("Unknown ") + engine_name + " failure");
    }
    return nullptr;
}

template <typename Session>
void guarded_lease_close(JNIEnv *env,
                         stt::concurrency::LeaseRegistry<Session> &registry,
                         jlong handle,
                         const char *engine_name) {
    try {
        auto retired = registry.retire(static_cast<std::int64_t>(handle));
        if (auto *session = retired.signalTarget()) session->shutdown();
        auto exclusive = std::move(retired).lockExclusive();
    } catch (const std::exception &e) {
        throw_utf8_exception(env, e.what());
    } catch (...) {
        throw_utf8_exception(env, std::string("Unknown ") + engine_name + " teardown failure");
    }
}

} // namespace hearth::jni
