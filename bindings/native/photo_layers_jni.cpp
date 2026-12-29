#include <jni.h>
#include "hearth/photo_layers.h"
#include <cstdint>
#include <limits>

/* JNI for dev.hearth.nativecore.PhotoLayerNativeBridge. Built into the same
 * hearth_photo_binding library that PhotoNativeBridge loads. Every function
 * edits a Kotlin array in place: the written array's elements are committed
 * back only on HEARTH_OK and released with JNI_ABORT otherwise, so the Kotlin
 * array is unchanged on failure even when the VM copied it. Read-only arrays
 * are always released with JNI_ABORT. A read-only array that is the same Java
 * object as the written one reuses the written elements, so the native
 * shared-memory check refuses it with its own message. */

namespace {
jobject reply(JNIEnv* env, HearthStatus status, const HearthBytes& error) {
    if (error.length > static_cast<size_t>(std::numeric_limits<jsize>::max())) return nullptr;
    auto message = env->NewByteArray(static_cast<jsize>(error.length));
    if (!message || env->ExceptionCheck()) return nullptr;
    if (error.length > 0) {
        env->SetByteArrayRegion(message, 0, static_cast<jsize>(error.length),
                                reinterpret_cast<const jbyte*>(error.data));
    }
    auto klass = env->FindClass("dev/hearth/nativecore/PhotoLayerNativeReply");
    if (!klass || env->ExceptionCheck()) return nullptr;
    auto constructor = env->GetMethodID(klass, "<init>", "(I[B)V");
    if (!constructor || env->ExceptionCheck()) return nullptr;
    return env->NewObject(klass, constructor, static_cast<jint>(status), message);
}

jobject finish(JNIEnv* env, HearthStatus status, HearthBytes& error) {
    auto output = reply(env, status, error);
    hearth_bytes_release(&error);
    return output;
}

HearthPhotoStrokeRequest stroke_request(jint abi_version, jint mode, const jint* points,
        jsize point_ints, jint radius_px16, jint hardness_percent, jint opacity_percent,
        jint rgba) {
    // An odd number of ints is not a list of x,y pairs; report it as no points.
    const uint32_t count = (point_ints % 2 == 0) ? static_cast<uint32_t>(point_ints / 2) : 0u;
    const auto packed = static_cast<uint32_t>(rgba);  // 0xRRGGBBAA
    return HearthPhotoStrokeRequest{sizeof(HearthPhotoStrokeRequest),
        static_cast<uint32_t>(abi_version), static_cast<uint32_t>(mode),
        reinterpret_cast<const int32_t*>(points), count,
        static_cast<uint32_t>(radius_px16), static_cast<uint32_t>(hardness_percent),
        static_cast<uint32_t>(opacity_percent),
        {static_cast<uint8_t>(packed >> 24), static_cast<uint8_t>(packed >> 16),
         static_cast<uint8_t>(packed >> 8), static_cast<uint8_t>(packed)}};
}
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoLayerNativeBridge_blend(JNIEnv* env, jobject,
        jbyteArray destination, jint width, jint height, jint row_stride,
        jbyteArray layer, jint layer_width, jint layer_height, jint layer_row_stride,
        jbyteArray mask, jint mask_width, jint mask_height, jint mask_row_stride,
        jint abi_version, jint mode, jint opacity_percent, jint x, jint y) {
    HearthBytes error{};
    if (!destination || !layer)
        return finish(env, hearth_photo_blend(nullptr, nullptr, &error), error);
    auto* target = env->GetByteArrayElements(destination, nullptr);
    if (!target) return nullptr;  // JVM has raised OutOfMemoryError.
    const bool layer_alias = env->IsSameObject(destination, layer);
    auto* source = layer_alias ? target : env->GetByteArrayElements(layer, nullptr);
    if (!source) {
        env->ReleaseByteArrayElements(destination, target, JNI_ABORT);
        return nullptr;
    }
    const bool mask_alias = mask && env->IsSameObject(destination, mask);
    jbyte* coverage = nullptr;
    if (mask) {
        coverage = mask_alias ? target : env->GetByteArrayElements(mask, nullptr);
        if (!coverage) {
            if (!layer_alias) env->ReleaseByteArrayElements(layer, source, JNI_ABORT);
            env->ReleaseByteArrayElements(destination, target, JNI_ABORT);
            return nullptr;
        }
    }
    // Negative JVM sizes become huge unsigned values that the C ABI refuses.
    const HearthPhotoMutableView view{sizeof(HearthPhotoMutableView),
        reinterpret_cast<uint8_t*>(target), static_cast<size_t>(env->GetArrayLength(destination)),
        static_cast<uint32_t>(width), static_cast<uint32_t>(height),
        static_cast<size_t>(static_cast<int64_t>(row_stride))};
    const HearthPhotoView layer_view{sizeof(HearthPhotoView),
        reinterpret_cast<const uint8_t*>(source), static_cast<size_t>(env->GetArrayLength(layer)),
        static_cast<uint32_t>(layer_width), static_cast<uint32_t>(layer_height),
        static_cast<size_t>(static_cast<int64_t>(layer_row_stride))};
    const HearthPhotoMaskView mask_view{sizeof(HearthPhotoMaskView),
        reinterpret_cast<const uint8_t*>(coverage),
        mask ? static_cast<size_t>(env->GetArrayLength(mask)) : 0u,
        static_cast<uint32_t>(mask_width), static_cast<uint32_t>(mask_height),
        static_cast<size_t>(static_cast<int64_t>(mask_row_stride))};
    const HearthPhotoBlendRequest request{sizeof(HearthPhotoBlendRequest),
        static_cast<uint32_t>(abi_version), &layer_view, mask ? &mask_view : nullptr,
        static_cast<uint32_t>(mode), static_cast<uint32_t>(opacity_percent),
        static_cast<int32_t>(x), static_cast<int32_t>(y)};
    const HearthStatus status = hearth_photo_blend(&view, &request, &error);
    if (mask && !mask_alias) env->ReleaseByteArrayElements(mask, coverage, JNI_ABORT);
    if (!layer_alias) env->ReleaseByteArrayElements(layer, source, JNI_ABORT);
    env->ReleaseByteArrayElements(destination, target, status == HEARTH_OK ? 0 : JNI_ABORT);
    return finish(env, status, error);
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoLayerNativeBridge_strokeRgba(JNIEnv* env, jobject,
        jbyteArray pixels, jint width, jint height, jint row_stride, jint abi_version,
        jint mode, jintArray points, jint radius_px16, jint hardness_percent,
        jint opacity_percent, jint rgba) {
    HearthBytes error{};
    if (!pixels || !points)
        return finish(env, hearth_photo_stroke_rgba(nullptr, nullptr, &error), error);
    auto* target = env->GetByteArrayElements(pixels, nullptr);
    if (!target) return nullptr;
    auto* coordinates = env->GetIntArrayElements(points, nullptr);
    if (!coordinates) {
        env->ReleaseByteArrayElements(pixels, target, JNI_ABORT);
        return nullptr;
    }
    const HearthPhotoMutableView view{sizeof(HearthPhotoMutableView),
        reinterpret_cast<uint8_t*>(target), static_cast<size_t>(env->GetArrayLength(pixels)),
        static_cast<uint32_t>(width), static_cast<uint32_t>(height),
        static_cast<size_t>(static_cast<int64_t>(row_stride))};
    const auto request = stroke_request(abi_version, mode, coordinates,
        env->GetArrayLength(points), radius_px16, hardness_percent, opacity_percent, rgba);
    const HearthStatus status = hearth_photo_stroke_rgba(&view, &request, &error);
    env->ReleaseIntArrayElements(points, coordinates, JNI_ABORT);
    env->ReleaseByteArrayElements(pixels, target, status == HEARTH_OK ? 0 : JNI_ABORT);
    return finish(env, status, error);
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoLayerNativeBridge_strokeMask(JNIEnv* env, jobject,
        jbyteArray values, jint width, jint height, jint row_stride, jint abi_version,
        jint mode, jintArray points, jint radius_px16, jint hardness_percent,
        jint opacity_percent) {
    HearthBytes error{};
    if (!values || !points)
        return finish(env, hearth_photo_stroke_mask(nullptr, nullptr, &error), error);
    auto* target = env->GetByteArrayElements(values, nullptr);
    if (!target) return nullptr;
    auto* coordinates = env->GetIntArrayElements(points, nullptr);
    if (!coordinates) {
        env->ReleaseByteArrayElements(values, target, JNI_ABORT);
        return nullptr;
    }
    const HearthPhotoMaskMutableView view{sizeof(HearthPhotoMaskMutableView),
        reinterpret_cast<uint8_t*>(target), static_cast<size_t>(env->GetArrayLength(values)),
        static_cast<uint32_t>(width), static_cast<uint32_t>(height),
        static_cast<size_t>(static_cast<int64_t>(row_stride))};
    const auto request = stroke_request(abi_version, mode, coordinates,
        env->GetArrayLength(points), radius_px16, hardness_percent, opacity_percent, 0);
    const HearthStatus status = hearth_photo_stroke_mask(&view, &request, &error);
    env->ReleaseIntArrayElements(points, coordinates, JNI_ABORT);
    env->ReleaseByteArrayElements(values, target, status == HEARTH_OK ? 0 : JNI_ABORT);
    return finish(env, status, error);
}
