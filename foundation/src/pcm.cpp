#include "hearth/pcm.h"
#include <cstdint>
#include <limits>

extern "C" HearthStatus hearth_pcm16_to_f32(const int16_t* source, size_t count,
        float* destination, size_t capacity) {
    if (count == 0) return HEARTH_OK;
    if (!source || !destination || capacity < count ||
        count > std::numeric_limits<size_t>::max() / sizeof(float))
        return HEARTH_INVALID_ARGUMENT;
    const auto a = reinterpret_cast<uintptr_t>(source);
    const auto b = reinterpret_cast<uintptr_t>(destination);
    if (a % alignof(int16_t) != 0 || b % alignof(float) != 0)
        return HEARTH_INVALID_ARGUMENT;
    const auto source_bytes = count * sizeof(int16_t);
    const auto destination_bytes = count * sizeof(float);
    if (a > std::numeric_limits<uintptr_t>::max() - source_bytes ||
        b > std::numeric_limits<uintptr_t>::max() - destination_bytes ||
        (a < b + destination_bytes && b < a + source_bytes))
        return HEARTH_INVALID_ARGUMENT;
    for (size_t i = 0; i < count; ++i)
        destination[i] = static_cast<float>(source[i]) * (1.0f / 32768.0f);
    return HEARTH_OK;
}
