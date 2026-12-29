#include <jni.h>
#include "hearth/photo_pipeline.h"
#include <cstdint>
#include <limits>
#include <new>
#include <vector>

/* JNI for dev.hearth.nativecore.PhotoPipelineNativeBridge, built into the same
 * hearth_photo_binding library as PhotoNativeBridge and PhotoLayerNativeBridge.
 *
 * A program is one int array holding 7 ints per step (kind, p0..p5). A stroke
 * list is one int array holding, per stroke, the header ints
 *   abiVersion, mode, radiusPx16, hardnessPercent, opacityPercent, rgba (0xRRGGBBAA),
 *   pointInts
 * followed by pointInts ints (x0, y0, x1, y1 ... in 1/16 px). A list that does
 * not parse is handed to the native call as a NULL list with a nonzero count, so
 * the refusal text is the library's own. The arrays a call edits (the layer
 * destination, a convert target) are committed back only on HEARTH_OK and
 * released with JNI_ABORT otherwise, so the Kotlin array is unchanged on failure
 * even when the VM copied it; every other array is released with JNI_ABORT. A
 * layer array that is the same Java object as the destination reuses the
 * destination elements, so the native overlap check refuses it. */

namespace {
constexpr jsize kStepInts = 7;
constexpr jsize kStrokeHeaderInts = 7;

struct ByteTraits {
    using Array = jbyteArray;
    using Element = jbyte;
    static Element* get(JNIEnv* env, Array array) { return env->GetByteArrayElements(array, nullptr); }
    static void release(JNIEnv* env, Array array, Element* elements, jint mode) {
        env->ReleaseByteArrayElements(array, elements, mode);
    }
};

struct IntTraits {
    using Array = jintArray;
    using Element = jint;
    static Element* get(JNIEnv* env, Array array) { return env->GetIntArrayElements(array, nullptr); }
    static void release(JNIEnv* env, Array array, Element* elements, jint mode) {
        env->ReleaseIntArrayElements(array, elements, mode);
    }
};

template <typename Traits>
class Pinned {
public:
    using Array = typename Traits::Array;
    using Element = typename Traits::Element;

    Pinned(JNIEnv* env, Array array, const Pinned* share = nullptr) : env_(env), array_(array) {
        if (!array_) return;
        if (share && share->data_ && env_->IsSameObject(array_, share->array_)) {
            data_ = share->data_;
            owner_ = false;
        } else {
            data_ = Traits::get(env_, array_);
        }
    }
    Pinned(const Pinned&) = delete;
    Pinned& operator=(const Pinned&) = delete;
    ~Pinned() {
        if (data_ && owner_) Traits::release(env_, array_, data_, commit_ ? 0 : JNI_ABORT);
    }

    // True when the VM could not provide the elements (it has raised OutOfMemoryError).
    bool failed() const { return array_ && !data_; }
    Element* data() const { return data_; }
    size_t size() const { return array_ ? static_cast<size_t>(env_->GetArrayLength(array_)) : 0u; }
    void commit() { commit_ = true; }

private:
    JNIEnv* env_;
    Array array_;
    Element* data_ = nullptr;
    bool owner_ = true;
    bool commit_ = false;
};

using PinnedBytes = Pinned<ByteTraits>;
using PinnedInts = Pinned<IntTraits>;

struct OwnedBytes {
    HearthBytes bytes{};
    OwnedBytes() = default;
    OwnedBytes(const OwnedBytes&) = delete;
    OwnedBytes& operator=(const OwnedBytes&) = delete;
    ~OwnedBytes() { hearth_bytes_release(&bytes); }
};

jbyteArray copy_bytes(JNIEnv* env, const uint8_t* source, size_t length) {
    if (length > static_cast<size_t>(std::numeric_limits<jsize>::max())) return nullptr;
    auto result = env->NewByteArray(static_cast<jsize>(length));
    if (result && length > 0) {
        env->SetByteArrayRegion(result, 0, static_cast<jsize>(length),
                                reinterpret_cast<const jbyte*>(source));
    }
    return result;
}

// PhotoNativeReply(status, width, height, pixels, error)
jobject photo_reply(JNIEnv* env, HearthStatus status, uint32_t width, uint32_t height,
                    const HearthBytes& pixels, const HearthBytes& error) {
    auto pixel_array = copy_bytes(env, pixels.data, pixels.length);
    if (!pixel_array || env->ExceptionCheck()) return nullptr;
    auto error_array = copy_bytes(env, error.data, error.length);
    if (!error_array || env->ExceptionCheck()) return nullptr;
    auto klass = env->FindClass("dev/hearth/nativecore/PhotoNativeReply");
    if (!klass || env->ExceptionCheck()) return nullptr;
    auto constructor = env->GetMethodID(klass, "<init>", "(III[B[B)V");
    if (!constructor || env->ExceptionCheck()) return nullptr;
    return env->NewObject(klass, constructor, static_cast<jint>(status), static_cast<jint>(width),
                          static_cast<jint>(height), pixel_array, error_array);
}

// PhotoLayerNativeReply(status, error)
jobject layer_reply(JNIEnv* env, HearthStatus status, const HearthBytes& error) {
    auto message = copy_bytes(env, error.data, error.length);
    if (!message || env->ExceptionCheck()) return nullptr;
    auto klass = env->FindClass("dev/hearth/nativecore/PhotoLayerNativeReply");
    if (!klass || env->ExceptionCheck()) return nullptr;
    auto constructor = env->GetMethodID(klass, "<init>", "(I[B)V");
    if (!constructor || env->ExceptionCheck()) return nullptr;
    return env->NewObject(klass, constructor, static_cast<jint>(status), message);
}

jobject out_of_memory(JNIEnv* env) {
    if (env->ExceptionCheck()) return nullptr;
    auto klass = env->FindClass("java/lang/OutOfMemoryError");
    if (klass) env->ThrowNew(klass, "Photo pipeline bridge allocation failed");
    return nullptr;
}

struct ProgressContext {
    JNIEnv* env;
    jobject callback;
    jmethodID method;
};

int progress_bridge(void* context, double fraction) {
    auto* state = static_cast<ProgressContext*>(context);
    const jboolean keep_going = state->env->CallBooleanMethod(state->callback, state->method,
                                                              static_cast<jdouble>(fraction));
    return !state->env->ExceptionCheck() && keep_going == JNI_TRUE;
}

// Resolves PhotoProgress.onProgress; false leaves a pending exception. A null callback is allowed.
bool bind_progress(JNIEnv* env, jobject progress, ProgressContext& context) {
    context = ProgressContext{env, progress, nullptr};
    if (!progress) return true;
    auto klass = env->GetObjectClass(progress);
    if (!klass || env->ExceptionCheck()) return false;
    context.method = env->GetMethodID(klass, "onProgress", "(D)Z");
    return context.method && !env->ExceptionCheck();
}

struct Program {
    std::vector<HearthPhotoStep> steps;
    const HearthPhotoStep* data = nullptr;
    uint32_t count = 0;
};

// A malformed or oversize list becomes {NULL, nonzero count}, which the library refuses.
Program parse_steps(const PinnedInts& ints) {
    Program program;
    const size_t length = ints.size();
    if (length % kStepInts != 0 || length / kStepInts > HEARTH_PHOTO_STEP_LIMIT) {
        program.count = 1;
        return program;
    }
    const size_t count = length / kStepInts;
    program.steps.reserve(count);
    for (size_t i = 0; i < count; ++i) {
        const jint* raw = ints.data() + i * kStepInts;
        program.steps.push_back(HearthPhotoStep{static_cast<uint32_t>(raw[0]),
            {raw[1], raw[2], raw[3], raw[4], raw[5], raw[6]}});
    }
    program.data = program.steps.empty() ? nullptr : program.steps.data();
    program.count = static_cast<uint32_t>(count);
    return program;
}

struct Strokes {
    std::vector<HearthPhotoStrokeRequest> items;
    const HearthPhotoStrokeRequest* data = nullptr;
    uint32_t count = 0;
};

Strokes parse_strokes(const PinnedInts& ints) {
    Strokes strokes;
    const size_t length = ints.size();
    const jint* data = ints.data();
    size_t offset = 0;
    while (offset < length) {
        if (length - offset < static_cast<size_t>(kStrokeHeaderInts) ||
            strokes.items.size() > HEARTH_PHOTO_LAYER_STROKE_LIMIT) {
            strokes.items.clear();
            strokes.count = 1;
            return strokes;
        }
        const jint* header = data + offset;
        offset += kStrokeHeaderInts;
        const jint point_ints = header[6];
        if (point_ints < 0 || static_cast<size_t>(point_ints) > length - offset) {
            strokes.items.clear();
            strokes.count = 1;
            return strokes;
        }
        // An odd number of ints is not a list of x,y pairs; report it as no points.
        const uint32_t points = (point_ints % 2 == 0) ? static_cast<uint32_t>(point_ints / 2) : 0u;
        const auto packed = static_cast<uint32_t>(header[5]);
        strokes.items.push_back(HearthPhotoStrokeRequest{sizeof(HearthPhotoStrokeRequest),
            static_cast<uint32_t>(header[0]), static_cast<uint32_t>(header[1]),
            reinterpret_cast<const int32_t*>(data + offset), points,
            static_cast<uint32_t>(header[2]), static_cast<uint32_t>(header[3]),
            static_cast<uint32_t>(header[4]),
            {static_cast<uint8_t>(packed >> 24), static_cast<uint8_t>(packed >> 16),
             static_cast<uint8_t>(packed >> 8), static_cast<uint8_t>(packed)}});
        offset += static_cast<size_t>(point_ints);
    }
    strokes.data = strokes.items.empty() ? nullptr : strokes.items.data();
    strokes.count = static_cast<uint32_t>(strokes.items.size());
    return strokes;
}

// Negative JVM sizes become huge unsigned values that the C ABI refuses.
template <typename View>
View view_of(const PinnedBytes& array, jint width, jint height, jint row_stride) {
    using Pixels = decltype(View::pixels);
    return View{sizeof(View), reinterpret_cast<Pixels>(array.data()), array.size(),
                static_cast<uint32_t>(width), static_cast<uint32_t>(height),
                static_cast<size_t>(static_cast<int64_t>(row_stride))};
}
}  // namespace

extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoPipelineNativeBridge_plan(JNIEnv* env, jobject,
        jint width, jint height, jint abi_version, jintArray steps) {
    try {
        PinnedInts step_ints(env, steps);
        if (step_ints.failed()) return nullptr;
        const Program program = parse_steps(step_ints);
        const HearthPhotoPlanRequest request{sizeof(HearthPhotoPlanRequest),
            static_cast<uint32_t>(abi_version), static_cast<uint32_t>(width),
            static_cast<uint32_t>(height), program.data, program.count};
        HearthPhotoSize size{};
        OwnedBytes error;
        const HearthStatus status = hearth_photo_plan(&request, &size, &error.bytes);
        return photo_reply(env, status, size.width, size.height, HearthBytes{}, error.bytes);
    } catch (...) {
        return out_of_memory(env);
    }
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoPipelineNativeBridge_run(JNIEnv* env, jobject,
        jbyteArray input, jint width, jint height, jint row_stride, jint abi_version,
        jintArray steps, jobject progress) {
    try {
        ProgressContext context{};
        if (!bind_progress(env, progress, context)) return nullptr;
        PinnedBytes pixels(env, input);
        if (pixels.failed()) return nullptr;
        PinnedInts step_ints(env, steps);
        if (step_ints.failed()) return nullptr;
        const Program program = parse_steps(step_ints);
        const HearthPhotoView source = view_of<HearthPhotoView>(pixels, width, height, row_stride);
        const HearthPhotoRunRequest request{sizeof(HearthPhotoRunRequest),
            static_cast<uint32_t>(abi_version), input ? &source : nullptr,
            HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT, program.data, program.count};
        HearthPhotoResult result{};
        OwnedBytes error;
        const HearthStatus status = hearth_photo_run(&request, progress ? progress_bridge : nullptr,
                                                     &context, &result, &error.bytes);
        OwnedBytes output;
        output.bytes = result.pixels;
        // A callback exception propagates as the original JVM exception.
        if (env->ExceptionCheck()) return nullptr;
        return photo_reply(env, status, result.width, result.height, output.bytes, error.bytes);
    } catch (...) {
        return out_of_memory(env);
    }
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoPipelineNativeBridge_renderLayer(JNIEnv* env, jobject,
        jbyteArray destination, jint width, jint height, jint row_stride,
        jbyteArray layer, jint layer_width, jint layer_height, jint layer_row_stride,
        jint canvas_width, jint canvas_height, jint abi_version, jintArray steps,
        jintArray paint_strokes, jintArray mask_strokes, jint blend_mode, jint opacity_percent,
        jint x, jint y, jobject progress) {
    try {
        ProgressContext context{};
        if (!bind_progress(env, progress, context)) return nullptr;
        PinnedBytes target(env, destination);
        if (target.failed()) return nullptr;
        PinnedBytes content(env, layer, &target);
        if (content.failed()) return nullptr;
        PinnedInts step_ints(env, steps);
        if (step_ints.failed()) return nullptr;
        PinnedInts paint_ints(env, paint_strokes);
        if (paint_ints.failed()) return nullptr;
        PinnedInts mask_ints(env, mask_strokes);
        if (mask_ints.failed()) return nullptr;
        const Program program = parse_steps(step_ints);
        const Strokes paint = parse_strokes(paint_ints);
        const Strokes mask = parse_strokes(mask_ints);
        const HearthPhotoMutableView view =
            view_of<HearthPhotoMutableView>(target, width, height, row_stride);
        const HearthPhotoView layer_view =
            view_of<HearthPhotoView>(content, layer_width, layer_height, layer_row_stride);
        const HearthPhotoLayerRequest request{sizeof(HearthPhotoLayerRequest),
            static_cast<uint32_t>(abi_version), layer ? &layer_view : nullptr,
            static_cast<uint32_t>(canvas_width), static_cast<uint32_t>(canvas_height),
            paint.data, paint.count, program.data, program.count, mask.data, mask.count,
            static_cast<uint32_t>(blend_mode), static_cast<uint32_t>(opacity_percent),
            static_cast<int32_t>(x), static_cast<int32_t>(y)};
        OwnedBytes error;
        const HearthStatus status = hearth_photo_render_layer(
            destination ? &view : nullptr, &request, progress ? progress_bridge : nullptr, &context,
            &error.bytes);
        if (status == HEARTH_OK) target.commit();
        if (env->ExceptionCheck()) return nullptr;
        return layer_reply(env, status, error.bytes);
    } catch (...) {
        return out_of_memory(env);
    }
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoPipelineNativeBridge_convertToArgb(JNIEnv* env, jobject,
        jbyteArray rgba, jint width, jint height, jint abi_version, jint flags, jintArray argb) {
    try {
        PinnedBytes source(env, rgba);
        if (source.failed()) return nullptr;
        PinnedInts target(env, argb);
        if (target.failed()) return nullptr;
        const HearthPhotoConvertRequest request{sizeof(HearthPhotoConvertRequest),
            static_cast<uint32_t>(abi_version), static_cast<uint32_t>(width),
            static_cast<uint32_t>(height), HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32,
            static_cast<uint32_t>(flags), source.data(), source.size(), target.data(),
            target.size() * sizeof(jint)};
        OwnedBytes error;
        const HearthStatus status = hearth_photo_convert(&request, &error.bytes);
        if (status == HEARTH_OK) target.commit();
        return layer_reply(env, status, error.bytes);
    } catch (...) {
        return out_of_memory(env);
    }
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_hearth_nativecore_PhotoPipelineNativeBridge_convertToRgba(JNIEnv* env, jobject,
        jintArray argb, jint width, jint height, jint abi_version, jint flags, jbyteArray rgba) {
    try {
        PinnedInts source(env, argb);
        if (source.failed()) return nullptr;
        PinnedBytes target(env, rgba);
        if (target.failed()) return nullptr;
        const HearthPhotoConvertRequest request{sizeof(HearthPhotoConvertRequest),
            static_cast<uint32_t>(abi_version), static_cast<uint32_t>(width),
            static_cast<uint32_t>(height), HEARTH_PHOTO_PIXEL_ARGB32, HEARTH_PHOTO_PIXEL_RGBA8888,
            static_cast<uint32_t>(flags), source.data(), source.size() * sizeof(jint),
            target.data(), target.size()};
        OwnedBytes error;
        const HearthStatus status = hearth_photo_convert(&request, &error.bytes);
        if (status == HEARTH_OK) target.commit();
        return layer_reply(env, status, error.bytes);
    } catch (...) {
        return out_of_memory(env);
    }
}
