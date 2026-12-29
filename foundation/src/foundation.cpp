#include "hearth/foundation_cpp.h"
#include <cstdlib>
#include <cstring>
#include <new>
#include <stdexcept>

namespace hearth::foundation {
namespace {
void release_copy(void*, uint8_t* data) { std::free(data); }
}
void clear_bytes(HearthBytes* out) noexcept {
    if (out) {
        out->size = sizeof(HearthBytes);
        out->data = nullptr;
        out->length = 0;
        out->release = nullptr;
        out->context = nullptr;
    }
}
void copy_bytes(HearthBytes* out, const std::string& value) {
    if (!out) throw std::invalid_argument("Missing output buffer");
    auto* copy = static_cast<uint8_t*>(std::malloc(value.size() + 1));
    if (!copy) throw std::bad_alloc();
    std::memcpy(copy, value.data(), value.size());
    copy[value.size()] = 0;
    *out = HearthBytes{sizeof(HearthBytes), copy, value.size(), release_copy, nullptr};
}
void allocate_bytes(HearthBytes* out, size_t length) {
    if (!out) throw std::invalid_argument("Missing output buffer");
    if (length == SIZE_MAX) throw std::bad_alloc();
    auto* data = static_cast<uint8_t*>(std::malloc(length + 1));
    if (!data) throw std::bad_alloc();
    data[length] = 0;
    *out = HearthBytes{sizeof(HearthBytes), data, length, release_copy, nullptr};
}
}
