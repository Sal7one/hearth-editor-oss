#ifndef HEARTH_TEXT_TRANSLATION_H
#define HEARTH_TEXT_TRANSLATION_H
#include "hearth/foundation.h"

#ifdef __cplusplus
extern "C" {
#endif

#define HEARTH_TEXT_PLUGIN_ABI 1u

/* A trusted, separately packaged translator. Entries and returned text must
 * remain valid through the call; the host copies returned bytes before the
 * next plugin call. Append fields only after a size/ABI check. */
typedef struct HearthTextPluginV1 {
    uint32_t abi_version;
    uint32_t size;
    const char* id;
    const char* revision;
    const char* capabilities_json;
    HearthStatus (*create)(const char* config_json, void** instance, HearthBytes* error);
    void (*destroy)(void* instance);
    HearthStatus (*translate)(void* instance, const char* source, size_t source_size,
                              const char* source_language, const char* target_language,
                              HearthBytes* translated, HearthBytes* error);
    /* Safe concurrently with translate. In-flight cancellation must be
     * advertised in capabilities_json; a v1 adapter may support only queued
     * cancellation. */
    void (*interrupt)(void* instance);
} HearthTextPluginV1;
typedef const HearthTextPluginV1* (*HearthTextEntryV1)(void);

HearthStatus hearth_text_describe(const char* library_path, const char* entry_symbol,
                                  HearthBytes* descriptor_json, HearthBytes* error);
HearthStatus hearth_text_open(const char* library_path, const char* entry_symbol,
                              const char* config_json, uint64_t* handle,
                              HearthBytes* error);
/* Result JSON includes segmentId and sourceRevision unchanged, so a caller
 * can discard work whose source caption was revised during inference. */
HearthStatus hearth_text_translate(uint64_t handle, const char* source,
                                   size_t source_size, const char* source_language,
                                   const char* target_language, uint64_t segment_id,
                                   uint64_t source_revision, HearthBytes* result_json,
                                   HearthBytes* error);
HearthStatus hearth_text_interrupt(uint64_t handle);
HearthStatus hearth_text_close(uint64_t handle);

#ifdef __cplusplus
}
#endif
#endif
