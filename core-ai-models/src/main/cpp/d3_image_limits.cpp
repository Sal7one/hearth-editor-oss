#include "d3_image_limits.h"
#include "stb/stb_image.h"
#include <climits>
#include <cstring>
#include <stdexcept>
#include <zlib.h>

namespace {
uint32_t be32(const unsigned char *p) {
    return (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) | (uint32_t(p[2]) << 8) | p[3];
}

void validate_png(const unsigned char *bytes, size_t size, uint32_t width, uint32_t height) {
    if (size < 33 || be32(bytes + 8) != 13 || std::memcmp(bytes + 12, "IHDR", 4) != 0 ||
        be32(bytes + 16) != width || be32(bytes + 20) != height || bytes[24] != 8 ||
        bytes[26] != 0 || bytes[27] != 0 || bytes[28] != 0)
        throw std::runtime_error("Unsupported D3 PNG header");
    // Restrict to 8-bit, non-interlaced grayscale/RGB/grayscale-alpha/RGBA.
    const unsigned color = bytes[25];
    const unsigned channels = color == 0 ? 1 : color == 2 ? 3 : color == 4 ? 2 : color == 6 ? 4 : 0;
    if (!channels) throw std::runtime_error("Unsupported D3 PNG color format");
    const uint64_t expected = uint64_t(height) * (1 + uint64_t(width) * channels);
    z_stream stream{};
    if (inflateInit(&stream) != Z_OK) throw std::runtime_error("Could not validate D3 PNG");
    struct EndInflate { z_stream *stream; ~EndInflate() { inflateEnd(stream); } } end{&stream};
    uint64_t produced = 0;
    bool saw_idat = false, idat_closed = false, finished = false, saw_iend = false;
    size_t offset = 8;
    while (offset < size) {
        if (size - offset < 12) throw std::runtime_error("Truncated D3 PNG chunk");
        const uint32_t length = be32(bytes + offset);
        if (uint64_t(length) + 12 > size - offset) throw std::runtime_error("Invalid D3 PNG chunk length");
        const auto *type = bytes + offset + 4;
        const auto *data = type + 4;
        uLong crc = crc32(0L, Z_NULL, 0);
        crc = crc32(crc, type, 4);
        crc = crc32(crc, data, length);
        if (uint32_t(crc) != be32(data + length)) throw std::runtime_error("Invalid D3 PNG checksum");
        const bool ihdr = std::memcmp(type, "IHDR", 4) == 0;
        const bool idat = std::memcmp(type, "IDAT", 4) == 0;
        const bool iend = std::memcmp(type, "IEND", 4) == 0;
        if (ihdr && offset != 8) throw std::runtime_error("Duplicate D3 PNG header");
        if (idat) {
            if (idat_closed || finished) throw std::runtime_error("Invalid D3 PNG data sequence");
            saw_idat = true;
            stream.next_in = const_cast<Bytef *>(data);
            stream.avail_in = length;
            bool output_full = false;
            while (stream.avail_in > 0 || output_full) {
                unsigned char output[8192];
                stream.next_out = output;
                stream.avail_out = sizeof(output);
                const auto old_in = stream.avail_in;
                const int status = inflate(&stream, Z_NO_FLUSH);
                output_full = stream.avail_out == 0;
                produced += sizeof(output) - stream.avail_out;
                if (produced > expected) throw std::runtime_error("D3 PNG expands beyond its dimensions");
                if (status == Z_STREAM_END) {
                    if (stream.avail_in != 0) throw std::runtime_error("Extra D3 PNG compressed bytes");
                    finished = true;
                    break;
                }
                if (status == Z_BUF_ERROR && stream.avail_in == 0 && !output_full) break;
                if (status != Z_OK || (old_in == stream.avail_in && stream.avail_out == sizeof(output)))
                    throw std::runtime_error("Invalid D3 PNG compressed data");
            }
        } else if (saw_idat) idat_closed = true;
        offset += size_t(length) + 12;
        if (iend) {
            if (length != 0 || !finished || produced != expected || offset != size)
                throw std::runtime_error("Incomplete D3 PNG image");
            saw_iend = true;
            break;
        }
    }
    if (!saw_idat || !saw_iend) throw std::runtime_error("Incomplete D3 PNG image");
}
}

void d3_validate_encoded_image(const unsigned char *bytes, size_t size, uint32_t max_side,
    uint64_t max_pixels, uint32_t expected_width, uint32_t expected_height) {
    if (!bytes || size == 0 || size > size_t(INT_MAX) || !max_side || !max_pixels ||
        ((expected_width == 0) != (expected_height == 0))) throw std::runtime_error("Invalid D3 image input");
    const unsigned char png_signature[] = {0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
    const bool png = size >= sizeof(png_signature) && std::memcmp(bytes, png_signature, sizeof(png_signature)) == 0;
    const bool jpeg = size >= 3 && bytes[0] == 0xff && bytes[1] == 0xd8 && bytes[2] == 0xff;
    if (!png && !jpeg) throw std::runtime_error("D3 supports PNG and JPEG only");
    int width = 0, height = 0, channels = 0;
    if (!stbi_info_from_memory(bytes, static_cast<int>(size), &width, &height, &channels) ||
        width <= 0 || height <= 0 || channels < 1 || channels > 4 ||
        uint32_t(width) > max_side || uint32_t(height) > max_side ||
        uint64_t(width) * uint32_t(height) > max_pixels ||
        (expected_width && (uint32_t(width) != expected_width || uint32_t(height) != expected_height)))
        throw std::runtime_error("D3 image dimensions are unsupported");
    if (png) validate_png(bytes, size, uint32_t(width), uint32_t(height));
}
