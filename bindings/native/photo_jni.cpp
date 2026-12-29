#include <jni.h>
#include "hearth/photo.h"
#include <cstdint>
#include <limits>

namespace {
jbyteArray bytes(JNIEnv* env, const uint8_t* source, size_t length) {
    if (length > static_cast<size_t>(std::numeric_limits<jsize>::max())) return nullptr;
    auto result = env->NewByteArray(static_cast<jsize>(length));
    if (result && length > 0) {
        env->SetByteArrayRegion(result, 0, static_cast<jsize>(length),
                                reinterpret_cast<const jbyte*>(source));
    }
    return result;
}

jobject reply(JNIEnv* env, HearthStatus status, uint32_t width, uint32_t height,
              const HearthBytes& pixels, const HearthBytes& error) {
    auto pixel_array = bytes(env, pixels.data, pixels.length);
    if (!pixel_array || env->ExceptionCheck()) return nullptr;
    auto error_array = bytes(env, error.data, error.length);
    if (!error_array || env->ExceptionCheck()) return nullptr;
    auto klass = env->FindClass("dev/hearth/nativecore/PhotoNativeReply");
    if (!klass || env->ExceptionCheck()) return nullptr;
    auto constructor = env->GetMethodID(klass, "<init>", "(III[B[B)V");
    if (!constructor || env->ExceptionCheck()) return nullptr;
    return env->NewObject(klass, constructor, static_cast<jint>(status),
                          static_cast<jint>(width), static_cast<jint>(height),
                          pixel_array, error_array);
}

struct ResizeProgressContext {
    JNIEnv* env;
    jobject callback;
    jmethodID method;
};

int resize_progress(void* context, double fraction) {
    auto* state = static_cast<ResizeProgressContext*>(context);
    const jboolean keep_going = state->env->CallBooleanMethod(
        state->callback, state->method, static_cast<jdouble>(fraction));
    return !state->env->ExceptionCheck() && keep_going == JNI_TRUE;
}
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoNativeBridge_apply(JNIEnv* env, jobject,
        jbyteArray input, jint width, jint height, jint row_stride,
        jint kind, jint x, jint y, jint crop_width, jint crop_height) {
    HearthPhotoResult result{};
    HearthBytes error{};
    HearthStatus status = HEARTH_INVALID_ARGUMENT;
    if (input && width > 0 && height > 0 && row_stride > 0 &&
        x >= 0 && y >= 0 && crop_width >= 0 && crop_height >= 0) {
        const jsize length = env->GetArrayLength(input);
        auto* input_data = env->GetByteArrayElements(input, nullptr);
        if (!input_data) return nullptr;  // JVM has raised OutOfMemoryError.
        const HearthPhotoView source{sizeof(HearthPhotoView),
            reinterpret_cast<const uint8_t*>(input_data), static_cast<size_t>(length),
            static_cast<uint32_t>(width), static_cast<uint32_t>(height),
            static_cast<size_t>(row_stride)};
        const HearthPhotoOperation operation{sizeof(HearthPhotoOperation),
            static_cast<HearthPhotoOperationKind>(kind), static_cast<uint32_t>(x),
            static_cast<uint32_t>(y), static_cast<uint32_t>(crop_width),
            static_cast<uint32_t>(crop_height)};
        status = hearth_photo_apply(&source, &operation, &result, &error);
        env->ReleaseByteArrayElements(input, input_data, JNI_ABORT);
    } else {
        // Keep errors from the native layer, including invalid input details.
        status = hearth_photo_apply(nullptr, nullptr, &result, &error);
    }
    auto output = reply(env, status, result.width, result.height, result.pixels, error);
    hearth_bytes_release(&result.pixels);
    hearth_bytes_release(&error);
    return output;
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoNativeBridge_resize(JNIEnv* env, jobject,
        jbyteArray input, jint width, jint height, jint row_stride,
        jint target_width, jint target_height, jint policy_version,
        jint pixel_format, jint filter, jint edge, jint alpha, jobject progress) {
    if (!progress) return nullptr;
    auto callback_class = env->GetObjectClass(progress);
    if (!callback_class || env->ExceptionCheck()) return nullptr;
    auto method = env->GetMethodID(callback_class, "onProgress", "(D)Z");
    if (!method || env->ExceptionCheck()) return nullptr;
    ResizeProgressContext context{env, progress, method};
    HearthPhotoResult result{};
    HearthBytes error{};
    HearthPhotoView source{};
    jbyte* input_data = nullptr;
    if (input && width > 0 && height > 0 && row_stride > 0) {
        input_data = env->GetByteArrayElements(input, nullptr);
        if (!input_data) return nullptr;  // JVM has raised OutOfMemoryError.
        source = HearthPhotoView{sizeof(HearthPhotoView),
            reinterpret_cast<const uint8_t*>(input_data),
            static_cast<size_t>(env->GetArrayLength(input)),
            static_cast<uint32_t>(width), static_cast<uint32_t>(height),
            static_cast<size_t>(row_stride)};
    }
    const HearthPhotoResizeRequest request{
        sizeof(HearthPhotoResizeRequest), static_cast<uint32_t>(policy_version),
        input_data ? &source : nullptr, static_cast<uint32_t>(pixel_format),
        static_cast<uint32_t>(target_width), static_cast<uint32_t>(target_height),
        static_cast<uint32_t>(filter), static_cast<uint32_t>(edge),
        static_cast<uint32_t>(alpha)};
    const HearthStatus status = hearth_photo_resize(&request, resize_progress,
        &context, &result, &error);
    if (input_data) env->ReleaseByteArrayElements(input, input_data, JNI_ABORT);
    // A callback exception propagates as the original JVM exception.
    jobject output = env->ExceptionCheck() ? nullptr :
        reply(env, status, result.width, result.height, result.pixels, error);
    hearth_bytes_release(&result.pixels);
    hearth_bytes_release(&error);
    return output;
}

/* Composites `layer` into `destination` in place. The destination elements
 * are committed back only on HEARTH_OK; any failure releases them with
 * JNI_ABORT, so the Kotlin array is unchanged even when the VM copied it. */
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoNativeBridge_composite(JNIEnv* env, jobject,
        jbyteArray destination, jint width, jint height, jint row_stride,
        jbyteArray layer, jint layer_width, jint layer_height, jint layer_row_stride,
        jint x, jint y, jint opacity_percent, jint abi_version, jint pixel_format,
        jint mode, jint alpha) {
    HearthBytes error{};
    HearthStatus status = HEARTH_INVALID_ARGUMENT;
    const HearthBytes no_pixels{};
    if (destination && layer && !env->IsSameObject(destination, layer) &&
        width > 0 && height > 0 && row_stride > 0 && layer_width > 0 &&
        layer_height > 0 && layer_row_stride > 0 && opacity_percent >= 0) {
        auto* target = env->GetByteArrayElements(destination, nullptr);
        if (!target) return nullptr;  // JVM has raised OutOfMemoryError.
        auto* source = env->GetByteArrayElements(layer, nullptr);
        if (!source) {
            env->ReleaseByteArrayElements(destination, target, JNI_ABORT);
            return nullptr;
        }
        HearthPhotoMutableView view{sizeof(HearthPhotoMutableView),
            reinterpret_cast<uint8_t*>(target),
            static_cast<size_t>(env->GetArrayLength(destination)),
            static_cast<uint32_t>(width), static_cast<uint32_t>(height),
            static_cast<size_t>(row_stride)};
        const HearthPhotoView layer_view{sizeof(HearthPhotoView),
            reinterpret_cast<const uint8_t*>(source),
            static_cast<size_t>(env->GetArrayLength(layer)),
            static_cast<uint32_t>(layer_width), static_cast<uint32_t>(layer_height),
            static_cast<size_t>(layer_row_stride)};
        const HearthPhotoCompositeRequest request{sizeof(HearthPhotoCompositeRequest),
            static_cast<uint32_t>(abi_version), &layer_view,
            static_cast<uint32_t>(pixel_format), static_cast<uint32_t>(mode),
            static_cast<uint32_t>(alpha), static_cast<uint32_t>(opacity_percent),
            static_cast<int32_t>(x), static_cast<int32_t>(y)};
        status = hearth_photo_composite(&view, &request, &error);
        env->ReleaseByteArrayElements(layer, source, JNI_ABORT);
        env->ReleaseByteArrayElements(destination, target, status == HEARTH_OK ? 0 : JNI_ABORT);
    } else {
        // Keep the native layer's own refusal text for invalid JVM arguments.
        status = hearth_photo_composite(nullptr, nullptr, &error);
    }
    auto output = reply(env, status, static_cast<uint32_t>(width > 0 ? width : 0),
                        static_cast<uint32_t>(height > 0 ? height : 0), no_pixels, error);
    hearth_bytes_release(&error);
    return output;
}

/* Adjusts `image` in place. As with composite, the elements are committed back
 * only on HEARTH_OK; any failure releases them with JNI_ABORT. */
extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoNativeBridge_adjust(JNIEnv* env, jobject,
        jbyteArray image, jint width, jint height, jint row_stride,
        jint abi_version, jint kind, jint amount) {
    HearthBytes error{};
    HearthStatus status = HEARTH_INVALID_ARGUMENT;
    const HearthBytes no_pixels{};
    if (image && width > 0 && height > 0 && row_stride > 0) {
        auto* pixels = env->GetByteArrayElements(image, nullptr);
        if (!pixels) return nullptr;  // JVM has raised OutOfMemoryError.
        const HearthPhotoMutableView view{sizeof(HearthPhotoMutableView),
            reinterpret_cast<uint8_t*>(pixels),
            static_cast<size_t>(env->GetArrayLength(image)),
            static_cast<uint32_t>(width), static_cast<uint32_t>(height),
            static_cast<size_t>(row_stride)};
        const HearthPhotoAdjustRequest request{sizeof(HearthPhotoAdjustRequest),
            static_cast<uint32_t>(abi_version), static_cast<uint32_t>(kind),
            static_cast<int32_t>(amount)};
        status = hearth_photo_adjust(&view, &request, &error);
        env->ReleaseByteArrayElements(image, pixels, status == HEARTH_OK ? 0 : JNI_ABORT);
    } else {
        // Keep the native layer's own refusal text for invalid JVM arguments.
        status = hearth_photo_adjust(nullptr, nullptr, &error);
    }
    auto output = reply(env, status, static_cast<uint32_t>(width > 0 ? width : 0),
                        static_cast<uint32_t>(height > 0 ? height : 0), no_pixels, error);
    hearth_bytes_release(&error);
    return output;
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoNativeBridge_straighten(JNIEnv* env, jobject,
        jbyteArray input, jint width, jint height, jint row_stride,
        jint abi_version, jint pixel_format, jint angle_centidegrees,
        jint target_width, jint target_height) {
    HearthPhotoResult result{};
    HearthBytes error{};
    HearthPhotoView source{};
    jbyte* input_data = nullptr;
    if (input && width > 0 && height > 0 && row_stride > 0) {
        input_data = env->GetByteArrayElements(input, nullptr);
        if (!input_data) return nullptr;  // JVM has raised OutOfMemoryError.
        source = HearthPhotoView{sizeof(HearthPhotoView),
            reinterpret_cast<const uint8_t*>(input_data),
            static_cast<size_t>(env->GetArrayLength(input)),
            static_cast<uint32_t>(width), static_cast<uint32_t>(height),
            static_cast<size_t>(row_stride)};
    }
    // Negative JVM sizes become huge unsigned values that the native call refuses.
    const HearthPhotoStraightenRequest request{sizeof(HearthPhotoStraightenRequest),
        static_cast<uint32_t>(abi_version), input_data ? &source : nullptr,
        static_cast<uint32_t>(pixel_format), static_cast<int32_t>(angle_centidegrees),
        static_cast<uint32_t>(target_width), static_cast<uint32_t>(target_height)};
    const HearthStatus status = hearth_photo_straighten(&request, &result, &error);
    if (input_data) env->ReleaseByteArrayElements(input, input_data, JNI_ABORT);
    auto output = reply(env, status, result.width, result.height, result.pixels, error);
    hearth_bytes_release(&result.pixels);
    hearth_bytes_release(&error);
    return output;
}
