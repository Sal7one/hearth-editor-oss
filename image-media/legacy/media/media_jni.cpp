/**
 * Media editing engine JNI bridge.
 *
 * Maps Kotlin com.sal7one.common_jni.media.MediaEditNative calls onto the
 * hearth::media engine (probeJson / runJson, see media_engine.h).
 *
 * Conventions (mirroring the marian/tts bridges):
 *  - Input jstring -> std::string via jni::JStringGuard (strict UTF-16
 *    validation, no exceptions propagate).
 *  - Output JSON -> jstring via NewStringUTF: native JSON is ASCII-only
 *    and retains the repo's explicit NewStringUTF boundary contract
 *    (jni_helper.h). Bridge-level failures are ASCII too, so this is safe.
 *  - Never throw across JNI: engine/JSON envelopes are passed through
 *    untouched, and any C++ exception is folded into
 *    {"status":"ERROR","message":"..."} instead.
 *
 * Thread-safety: the bridge holds no mutable global state. Both entry
 * points are synchronous pass-throughs (Kotlin calls them on
 * Dispatchers.IO); concurrent runs are serialized by the engine core if
 * needed, never by this file.
 */

#include <jni.h>

#include <cstdio>
#include <exception>
#include <string>

#include "../jni/jni_helper.h"
#include "media_engine.h"

// hearth_media_set_java_vm() lives in media_engine.cpp — that translation
// unit carries the FFmpeg include paths and the libavcodec/jni.h header
// the handoff needs; this file's CMake target has no FFmpeg includes.

namespace {

// Escapes a C++ string so it can be embedded inside a JSON string literal.
std::string jsonEscape(const std::string& raw) {
    std::string out;
    out.reserve(raw.size() + 16);
    for (const unsigned char c : raw) {
        switch (c) {
            case '"':  out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b";  break;
            case '\f': out += "\\f";  break;
            case '\n': out += "\\n";  break;
            case '\r': out += "\\r";  break;
            case '\t': out += "\\t";  break;
            default:
                if (c < 0x20) {
                    char buf[7];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out += static_cast<char>(c);
                }
                break;
        }
    }
    return out;
}

// Uniform bridge-level error envelope. Engine-level failures (probe
// {"ok":false,...} / run {"status":"ERROR",...}) pass through untouched;
// only bridge-level failures (bad input, exceptions) use this shape.
std::string errorJson(const std::string& message) {
    return std::string("{\"status\":\"ERROR\",\"message\":\"") +
           jsonEscape(message) + "\"}";
}

// Converts a jstring to UTF-8. Returns false and fills `error` when the
// string is null, empty, or fails UTF-16 validation. Any pending Java
// exception raised while converting (e.g. OOM) is cleared so that the
// caller returns an error JSON instead of throwing across JNI.
bool jstringToStd(JNIEnv* env, jstring input, std::string& out,
                  std::string& error) {
    if (input == nullptr) {
        error = "Input string is null";
        return false;
    }
    jni::JStringGuard guard(env, input);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
    if (!guard.valid()) {
        error = guard.error().empty() ? "Invalid input string"
                                      : guard.error();
        return false;
    }
    if (guard.str().empty()) {
        error = "Input string is empty";
        return false;
    }
    out = guard.str();
    return true;
}

jstring toJString(JNIEnv* env, const std::string& utf8) {
    if (env == nullptr) return nullptr;
    return env->NewStringUTF(utf8.c_str());
}

}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_sal7one_common_1jni_media_MediaEditNative_nativeProbe(
    JNIEnv* env, jobject /*thiz*/, jstring path
) {
    try {
        std::string pathUtf8;
        std::string error;
        if (!jstringToStd(env, path, pathUtf8, error)) {
            return toJString(env, errorJson(error));
        }
        return toJString(env, hearth::media::probeJson(pathUtf8));
    } catch (const std::exception& e) {
        return toJString(env,
                         errorJson(std::string("Exception: ") + e.what()));
    } catch (...) {
        return toJString(env, errorJson("Unknown native exception"));
    }
}

JNIEXPORT jstring JNICALL
Java_com_sal7one_common_1jni_media_MediaEditNative_nativeEdit(
    JNIEnv* env, jobject /*thiz*/, jstring requestJson
) {
    try {
        std::string requestUtf8;
        std::string error;
        if (!jstringToStd(env, requestJson, requestUtf8, error)) {
            return toJString(env, errorJson(error));
        }
        return toJString(env, hearth::media::runJson(requestUtf8));
    } catch (const std::exception& e) {
        return toJString(env,
                         errorJson(std::string("Exception: ") + e.what()));
    } catch (...) {
        return toJString(env, errorJson("Unknown native exception"));
    }
}

// runJsonV2: identical to nativeEdit but routes through the session path
// (progress pipe + cancel pipe + hw_encode). The request JSON itself
// carries the optional progress_fd/cancel_fd/hw_encode fields; the JNI
// signature stays a single string so the frozen MediaEditNative surface
// only gains one ADDITIONAL method.
JNIEXPORT jstring JNICALL
Java_com_sal7one_common_1jni_media_MediaEditNative_nativeEditV2(
    JNIEnv* env, jobject /*thiz*/, jstring requestJson
) {
    try {
        std::string requestUtf8;
        std::string error;
        if (!jstringToStd(env, requestJson, requestUtf8, error)) {
            return toJString(env, errorJson(error));
        }
        return toJString(env, hearth::media::runJsonV2(requestUtf8));
    } catch (const std::exception& e) {
        return toJString(env,
                         errorJson(std::string("Exception: ") + e.what()));
    } catch (...) {
        return toJString(env, errorJson("Unknown native exception"));
    }
}

}  // extern "C"
