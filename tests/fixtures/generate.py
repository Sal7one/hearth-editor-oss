"""Regenerate native-test PNGs with Python 3 alone, without device screenshots."""
from pathlib import Path
from struct import pack
from zlib import compress, crc32


def chunk(tag, data):
    return pack(">I", len(data)) + tag + data + pack(">I", crc32(tag + data))


def write_png(name, width, height, pixel):
    # Only IHDR, IDAT and IEND. No timestamps, profiles or device metadata.
    rows = bytearray()
    for y in range(height):
        rows.append(0)  # unfiltered RGB scanline
        for x in range(width):
            rows.extend(pixel(x, y))
    header = pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    Path(__file__).with_name(name).write_bytes(
        b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
        + chunk(b"IDAT", compress(rows, level=9)) + chunk(b"IEND", b"")
    )


def chart(x, y):
    # Hue and brightness gradients plus sharp edges for spatial operations.
    return 24 + 3 * x, 32 + 4 * y, 72 if (x // 8 + y // 8) % 2 else 180


def screen(name, width, height, position):
    # Editor mockup with a canvas, a slider and a row of controls.
    def pixel(x, y):
        u, v = 100 * x // width, 100 * y // height
        if 6 <= u < 94 and 10 <= v < 66:
            return chart((u - 6) * 64 // 88, (v - 10) * 48 // 56)
        if (x - width * position // 100)**2 + (y - height * 74 // 100)**2 < 100:
            return 255, 178, 104
        if 8 <= u < 92 and v == 74:
            return (246, 138, 64) if u < position else (116, 118, 124)
        if 84 <= v < 94 and 5 <= u % 25 < 20:
            return 66, 74, 82
        return 26, 28, 32

    write_png(name, width, height, pixel)


if __name__ == "__main__":
    write_png("chart.png", 64, 48, chart)
    screen("portrait.png", 360, 640, 49)
    screen("landscape.png", 640, 360, 76)
