// Streaming SVG guards for quantized on-device MoE generation:
// 1. Exact UTF-8 codepoint boundary splitting so JNI callbacks never emit torn multi-byte chars.
// 2. Case-insensitive `</svg>` early-stop check.
// 3. Degenerate repetition-loop detector: catches runaway 4-bit/5-bit MoE cycles (identical
//    repeated `<path .../>` or attribute tails) and cleanly stops with all valid artwork preserved.
#pragma once

#include <algorithm>
#include <cctype>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

namespace hearth::ai {

inline size_t valid_utf8_prefix_len(const std::string &s) {
    const size_t n = s.size();
    if (n == 0) return 0;
    size_t i = n;
    while (i > 0 && (static_cast<unsigned char>(s[i - 1]) & 0xC0) == 0x80) {
        --i;
    }
    if (i == 0) return 0;
    const unsigned char lead = static_cast<unsigned char>(s[i - 1]);
    size_t expected = 1;
    if ((lead & 0x80) == 0x00) expected = 1;
    else if ((lead & 0xE0) == 0xC0) expected = 2;
    else if ((lead & 0xF0) == 0xE0) expected = 3;
    else if ((lead & 0xF8) == 0xF0) expected = 4;
    else return i - 1;
    const size_t available = n - (i - 1);
    return available >= expected ? n : (i - 1);
}

inline bool contains_closing_svg_tail_ci(const std::string &acc) {
    if (acc.size() < 6) return false;
    const size_t window = std::min<size_t>(acc.size(), 96);
    const size_t start = acc.size() - window;
    for (size_t i = start; i + 6 <= acc.size(); ++i) {
        if (acc[i] == '<' && acc[i + 1] == '/' &&
            (acc[i + 2] == 's' || acc[i + 2] == 'S') &&
            (acc[i + 3] == 'v' || acc[i + 3] == 'V') &&
            (acc[i + 4] == 'g' || acc[i + 4] == 'G') &&
            acc[i + 5] == '>') {
            return true;
        }
    }
    return false;
}

inline std::string trim_svg_prefix_for_continue(const std::string &raw) {
    // Strip any closing </svg> tag if present, then trim cleanly to the last complete '>'.
    std::string out = raw;
    if (out.size() >= 6) {
        std::string lower = out;
        std::transform(lower.begin(), lower.end(), lower.begin(),
                       [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
        const size_t close_pos = lower.rfind("</svg>");
        if (close_pos != std::string::npos) {
            out.resize(close_pos);
        }
    }
    const size_t last_gt = out.rfind('>');
    if (last_gt != std::string::npos) {
        out.resize(last_gt + 1);
    }
    return out;
}

class SvgRepetitionGuard {
public:
    // Positions the scanner at the end of an already-accepted SVG prefix so continuation passes
    // only check newly generated output.
    void reset_from_prefix(const std::string &prefix) {
        scan_pos_ = prefix.size();
        last_tag_hash_ = 0;
        last_tag_len_ = 0;
        consecutive_same_tag_ = 0;
        first_repeat_offset_ = prefix.size();
        last_tail_check_ = prefix.size();
    }

    // Checks whether the tail of `accumulated` has entered a degenerate exact-repeat cycle.
    // Returns true if a loop is detected and trims the redundant repeated tail from `accumulated`.
    bool check_and_trim(std::string &accumulated) {
        // 1. Check for identical consecutive XML elements (`<...>` repeated >= 16 times).
        while (scan_pos_ < accumulated.size()) {
            const size_t lt = accumulated.find('<', scan_pos_);
            if (lt == std::string::npos) {
                scan_pos_ = accumulated.size();
                break;
            }
            const size_t gt = accumulated.find('>', lt + 1);
            if (gt == std::string::npos) {
                scan_pos_ = lt;
                break;
            }
            const size_t len = gt - lt + 1;
            const uint64_t h = fnv1a(accumulated.data() + lt, len);
            if (len >= 16 && h == last_tag_hash_ && len == last_tag_len_) {
                ++consecutive_same_tag_;
                if (consecutive_same_tag_ >= kMaxIdenticalConsecutiveTags) {
                    // Trim back to the first occurrence so valid earlier artwork stays intact.
                    if (first_repeat_offset_ > 0 && first_repeat_offset_ < accumulated.size()) {
                        accumulated.resize(first_repeat_offset_);
                    }
                    return true;
                }
            } else {
                last_tag_hash_ = h;
                last_tag_len_ = len;
                consecutive_same_tag_ = 1;
                first_repeat_offset_ = gt + 1;
            }
            scan_pos_ = gt + 1;
        }

        // 2. Check for intra-path runaway coordinate loop (e.g. identical >= 12-byte cycle repeated >= 12x).
        // Avoids false positives on dense botanical/foliage SVGs while still stopping runaway cycles.
        if (accumulated.size() >= 512 && accumulated.size() - last_tail_check_ >= 160) {
            last_tail_check_ = accumulated.size();
            for (size_t period : {12u, 16u, 24u, 32u, 48u, 64u}) {
                const size_t repeats = 12;
                const size_t need = period * repeats;
                if (accumulated.size() < need) continue;
                const char *base = accumulated.data() + (accumulated.size() - need);
                bool all_match = true;
                for (size_t r = 1; r < repeats; ++r) {
                    if (std::memcmp(base, base + r * period, period) != 0) {
                        all_match = false;
                        break;
                    }
                }
                if (all_match) {
                    // Cut back to the last clean `>` before the runaway path attribute.
                    const size_t cut_limit = accumulated.size() - need;
                    const size_t prev_gt = accumulated.rfind('>', cut_limit);
                    if (prev_gt != std::string::npos) {
                        accumulated.resize(prev_gt + 1);
                    } else {
                        accumulated.resize(cut_limit);
                    }
                    return true;
                }
            }
        }
        return false;
    }

private:
    static constexpr int kMaxIdenticalConsecutiveTags = 16;

    static uint64_t fnv1a(const char *data, size_t len) {
        uint64_t h = 14695981039346656037ULL;
        for (size_t i = 0; i < len; ++i) {
            h ^= static_cast<unsigned char>(data[i]);
            h *= 1099511628211ULL;
        }
        return h;
    }

    size_t scan_pos_ = 0;
    uint64_t last_tag_hash_ = 0;
    size_t last_tag_len_ = 0;
    int consecutive_same_tag_ = 0;
    size_t first_repeat_offset_ = 0;
    size_t last_tail_check_ = 0;
};

} // namespace hearth::ai
