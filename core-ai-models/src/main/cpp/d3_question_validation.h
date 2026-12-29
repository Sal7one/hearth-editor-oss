#pragma once

#include "json.h"
#include <cstddef>
#include <stdexcept>
#include <string>

// Match the Kotlin decision contract's UTF-16 length and reject malformed UTF-8.
inline bool d3_bounded_text(const std::string &text, size_t max_utf16) {
    size_t units = 0;
    bool visible = false;
    for (size_t i = 0; i < text.size();) {
        const auto first = static_cast<unsigned char>(text[i]);
        unsigned cp = 0;
        size_t count = 0;
        if (first < 0x80) { cp = first; count = 1; }
        else if (first >= 0xc2 && first <= 0xdf) { cp = first & 0x1f; count = 2; }
        else if (first >= 0xe0 && first <= 0xef) { cp = first & 0x0f; count = 3; }
        else if (first >= 0xf0 && first <= 0xf4) { cp = first & 0x07; count = 4; }
        else return false;
        if (count > text.size() - i) return false;
        for (size_t j = 1; j < count; ++j) {
            const auto c = static_cast<unsigned char>(text[i + j]);
            if ((c & 0xc0) != 0x80) return false;
            cp = (cp << 6) | (c & 0x3f);
        }
        if ((count == 2 && cp < 0x80) || (count == 3 && cp < 0x800) ||
            (count == 4 && cp < 0x10000) || cp > 0x10ffff || (cp >= 0xd800 && cp <= 0xdfff)) return false;
        units += cp >= 0x10000 ? 2 : 1;
        if (units > max_utf16) return false;
        const bool space = (cp >= 0x09 && cp <= 0x0d) || (cp >= 0x1c && cp <= 0x20) || cp == 0xa0 ||
            cp == 0x1680 || (cp >= 0x2000 && cp <= 0x200a) || cp == 0x2028 || cp == 0x2029 ||
            cp == 0x202f || cp == 0x205f || cp == 0x3000;
        visible = visible || !space;
        i += count;
    }
    return visible;
}

inline bool d3_candidate_id(const std::string &id) {
    if (id.empty() || id.size() > 128) return false;
    for (const unsigned char c : id) {
        if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') ||
              c == '.' || c == '_' || c == ':' || c == '-')) return false;
    }
    return true;
}

// No nested descriptions or extra question fields can bypass the app-owned choice codec.
inline void d3_validate_question(const common_json &questions) {
    if (!questions.is_object() || questions.size() != 1 || !questions.contains("hearth_edit"))
        throw std::runtime_error("Expected one Hearth edit question");
    const auto &q = questions.at("hearth_edit");
    if (!q.is_object() || q.size() != 3 || !q.contains("type") || !q.contains("instructions") || !q.contains("criteria") ||
        !q.at("type").is_string() || q.at("type").get<std::string>() != "choice" ||
        !q.at("instructions").is_string() || !d3_bounded_text(q.at("instructions").get<std::string>(), 4096))
        throw std::runtime_error("Invalid Hearth decision question");
    const auto &options = q.at("criteria");
    if (!options.is_object() || options.size() < 2 || options.size() > 20 || !options.contains("keep_current"))
        throw std::runtime_error("Invalid Hearth decision options");
    for (const auto &[id, value] : options.items()) {
        if (!d3_candidate_id(id) || !value.is_string()) throw std::runtime_error("Invalid Hearth candidate");
        const auto description = value.get<std::string>();
        if (description.size() > 384 || !d3_bounded_text(description, 384))
            throw std::runtime_error("Invalid Hearth candidate description");
    }
}
