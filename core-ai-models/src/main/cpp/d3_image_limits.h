#pragma once

#include <cstddef>
#include <cstdint>

// Preflight the same encoded bytes later passed to mtmd. JPEG dimensions use mtmd's pinned stb
// header parser, not a complete JPEG integrity check. PNG has bounded zlib/CRC validation because
// stb's expanding PNG inflater is not bounded by its declared dimensions. Full decoder behavior
// and malformed-body handling still require verification.
void d3_validate_encoded_image(const unsigned char *bytes, size_t size, uint32_t max_side,
    uint64_t max_pixels, uint32_t expected_width = 0, uint32_t expected_height = 0);
