#include "d3_image_limits.h"
#include <cstdint>
#include <stdexcept>
#include <vector>
#include <zlib.h>

using Bytes = std::vector<unsigned char>;
static void put32(Bytes &out, uint32_t n) {
    out.push_back(n >> 24); out.push_back(n >> 16); out.push_back(n >> 8); out.push_back(n);
}
static void chunk(Bytes &out, const char *type, const Bytes &data) {
    put32(out, static_cast<uint32_t>(data.size()));
    const size_t start = out.size();
    for (int i = 0; i < 4; ++i) out.push_back(static_cast<unsigned char>(type[i]));
    out.insert(out.end(), data.begin(), data.end());
    uLong checksum = crc32(0L, Z_NULL, 0);
    checksum = crc32(checksum, out.data() + start, static_cast<uInt>(data.size() + 4));
    put32(out, static_cast<uint32_t>(checksum));
}
static Bytes png(uint32_t width, uint32_t height, const Bytes &expanded, unsigned char depth = 8, unsigned char interlace = 0) {
    Bytes out{0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
    Bytes header; put32(header, width); put32(header, height);
    header.insert(header.end(), {depth, 6, 0, 0, interlace});
    chunk(out, "IHDR", header);
    uLongf length = compressBound(static_cast<uLong>(expanded.size()));
    Bytes compressed(length);
    if (compress2(compressed.data(), &length, expanded.data(), static_cast<uLong>(expanded.size()), Z_BEST_COMPRESSION) != Z_OK)
        throw std::runtime_error("fixture compression failed");
    compressed.resize(length);
    chunk(out, "IDAT", compressed);
    chunk(out, "IEND", {});
    return out;
}
static void rejects(const Bytes &bytes, uint32_t expected_width = 0, uint32_t expected_height = 0) {
    try { d3_validate_encoded_image(bytes.data(), bytes.size(), 1024, 1024u * 1024u, expected_width, expected_height); }
    catch (const std::exception &) { return; }
    throw std::runtime_error("Unsafe or unsupported image accepted");
}
int main() {
    const auto valid = png(1, 1, Bytes{0, 12, 34, 56, 255});
    d3_validate_encoded_image(valid.data(), valid.size(), 1024, 1024u * 1024u, 1, 1);
    rejects(valid, 2, 1);
    rejects(png(1, 1, Bytes(1u << 20, 0))); // Small compressed input, oversized inflate.
    rejects(png(1, 1, Bytes{0, 12, 34, 56, 255}, 16));
    rejects(png(1, 1, Bytes{0, 12, 34, 56, 255}, 8, 1));
    auto bad_crc = valid; bad_crc[29] ^= 1; rejects(bad_crc);
    auto truncated = valid; truncated.pop_back(); rejects(truncated);
    rejects(png(2048, 1, Bytes(2048 * 4 + 1, 0)));
    // Header-only JPEG exercises the pinned stb dimension parser; full decode is not asserted.
    Bytes jpeg{0xff,0xd8,0xff,0xc0,0x00,0x0b,0x08,0x00,0x01,0x00,0x01,0x01,0x01,0x11,0x00};
    d3_validate_encoded_image(jpeg.data(), jpeg.size(), 1024, 1024u * 1024u, 1, 1);
    jpeg[7] = 0x08; jpeg[8] = 0x00; // Height 2048.
    rejects(jpeg);
    return 0;
}
