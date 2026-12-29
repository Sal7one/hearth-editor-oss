#ifndef HEARTH_FOUNDATION_H
#define HEARTH_FOUNDATION_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define HEARTH_FOUNDATION_ABI 1u

typedef enum HearthStatus {
    HEARTH_OK = 0,
    HEARTH_INVALID_ARGUMENT = 1,
    HEARTH_UNAVAILABLE = 2,
    HEARTH_ENGINE_ERROR = 3,
    HEARTH_CANCELLED = 4,
    HEARTH_ABI_MISMATCH = 5,
    HEARTH_OUT_OF_MEMORY = 6,
    HEARTH_INTERNAL_ERROR = 7
} HearthStatus;

/* Bytes belong to their producing library. Call hearth_bytes_release exactly once.
 * Length excludes an optional trailing NUL; embedded NULs are permitted.
 * Output arguments must be zero-initialized or previously released before reuse. */
typedef struct HearthBytes {
    uint32_t size;
    uint8_t* data;
    size_t length;
    void (*release)(void* context, uint8_t* data);
    void* context;
} HearthBytes;

static inline void hearth_bytes_release(HearthBytes* bytes) {
    if (!bytes) return;
    if (bytes->release && bytes->data) bytes->release(bytes->context, bytes->data);
    bytes->data = NULL;
    bytes->length = 0;
    bytes->release = NULL;
    bytes->context = NULL;
}

typedef int (*HearthProgressCallback)(void* context, double fraction);

#ifdef __cplusplus
}
#endif
#endif
