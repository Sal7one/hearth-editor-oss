#ifndef HEARTH_PCM_H
#define HEARTH_PCM_H
#include "hearth/foundation.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Convert signed native-endian PCM16 to normalized float PCM, preserving
 * amplitude and exact sample count. Buffers must not overlap. Output capacity
 * is measured in float samples; no output is written on validation failure. */
HearthStatus hearth_pcm16_to_f32(const int16_t* source, size_t count,
                                float* destination, size_t capacity);

#ifdef __cplusplus
}
#endif
#endif
