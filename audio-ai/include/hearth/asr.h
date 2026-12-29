#ifndef HEARTH_ASR_H
#define HEARTH_ASR_H
#include "hearth/foundation.h"

#ifdef __cplusplus
extern "C" {
#endif

#define HEARTH_ASR_PLUGIN_ABI 2u
#define HEARTH_ASR_API_ABI 1u

/* Plugins are trusted binaries supplied with the host application, never
 * executable code accepted from a downloaded model package. Strings returned
 * by next() are borrowed only until the next plugin call. */
typedef struct HearthAsrRawEvent {
    uint32_t size;
    uint64_t segment_id;
    uint64_t revision;
    const char* text;
    size_t text_size;
    const char* source_language;
    size_t source_language_size;
    int64_t audio_end_samples;
    int32_t is_final;
} HearthAsrRawEvent;

/* Append-only: a plugin may report a larger size while ABI v2 consumers
 * read only the prefix known to them. Never reorder the existing fields. */
typedef struct HearthAsrPluginV2 {
    uint32_t abi_version;
    uint32_t size;
    const char* id;
    const char* revision;
    /* Static strict JSON describing input format, supported languages,
     * language hints, streaming kind, and output semantics. */
    const char* capabilities_json;
    HearthStatus (*create)(const char* config_json, void** instance, HearthBytes* error);
    void (*destroy)(void* instance);
    HearthStatus (*push)(void* instance, const float* samples, size_t count, HearthBytes* error);
    HearthStatus (*next)(void* instance, HearthAsrRawEvent* result, int* available,
                        HearthBytes* error);
    HearthStatus (*finish)(void* instance, HearthBytes* error);
    HearthStatus (*reset)(void* instance, HearthBytes* error);
    /* Must be safe concurrently with push/next/finish. Whether it can stop
     * in-flight inference is explicitly reported in capabilities_json. */
    void (*interrupt)(void* instance);
} HearthAsrPluginV2;
typedef const HearthAsrPluginV2* (*HearthAsrEntryV2)(void);

/* Backend selection has no built-in model-family list. A trusted package
 * registry supplies the pinned runtime path and exact entry symbol. */
HearthStatus hearth_asr_open(const char* library_path, const char* entry_symbol,
                            const char* config_json, uint64_t* handle,
                            HearthBytes* error);
HearthStatus hearth_asr_describe(const char* library_path, const char* entry_symbol,
                                HearthBytes* descriptor_json, HearthBytes* error);
HearthStatus hearth_asr_push(uint64_t handle, const float* samples, size_t count,
                            int64_t first_sample, HearthBytes* events_json,
                            HearthBytes* error);
/* 16 kHz mono PCM16 ingress. Conversion is native and preserves amplitude;
 * this does not perform sample-rate conversion or channel mixing. */
HearthStatus hearth_asr_push_pcm16(uint64_t handle, const int16_t* samples,
                                  size_t count, int64_t first_sample,
                                  HearthBytes* events_json, HearthBytes* error);
/* Drain pending events without adding audio. The JSON `mayHaveMore` flag is
 * true when the bounded 64-event batch was filled; poll again in that case. */
HearthStatus hearth_asr_poll(uint64_t handle, HearthBytes* events_json,
                            HearthBytes* error);
HearthStatus hearth_asr_finish(uint64_t handle, HearthBytes* events_json,
                              HearthBytes* error);
HearthStatus hearth_asr_reset(uint64_t handle, HearthBytes* error);
HearthStatus hearth_asr_interrupt(uint64_t handle);
HearthStatus hearth_asr_close(uint64_t handle);

#ifdef __cplusplus
}
#endif
#endif
