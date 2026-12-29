#ifndef HEARTH_FOUNDATION_CPP_H
#define HEARTH_FOUNDATION_CPP_H

#include "foundation.h"
#include <string>

namespace hearth::foundation {
/* Copies into producer-owned memory so no C++ object or borrowed pointer
 * crosses the C ABI. Throws std::bad_alloc before assigning the result. */
void copy_bytes(HearthBytes* out, const std::string& value);
void allocate_bytes(HearthBytes* out, size_t length);
void clear_bytes(HearthBytes* out) noexcept;
}
#endif
