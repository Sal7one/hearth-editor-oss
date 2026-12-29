// Resident D3 decision session using the upstream llama.cpp SystemOne implementation.
// Upstream MIT copyright and license: see the pinned checkout's LICENSE.
// Compiles in every build that opts into D3; device correctness and parity are not yet measured.
#include "d3_session.h"

#include <algorithm>
#include <cctype>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <mutex>
#include <regex>
#include <set>
#include <stdexcept>
#include <zlib.h>
#ifdef __ANDROID__
#include <android/log.h>
#endif
#include "llama.h"
#include "llama-ext.h"
#include "ggml-cpu.h"
#include "common.h"
#include "server-decision.h"
#include "mtmd-helper.h"
#include "d3_video_parts.h"
#include "d3_question_validation.h"
#include "d3_image_limits.h"
#include "common/cpu_topology.h"
#include "common/gpu_policy.h"
#include "common/llama_runtime.h"

namespace hearth::d3 {

void configure_cache_dir(const std::string &cache_dir) {
    hearth::ai::LlamaRuntime::configure_cache_dir(cache_dir);
}

namespace {
constexpr int kContext = 4096;
constexpr int kDeadlineSeconds = 120;
constexpr size_t kMaxRequestBytes = 65536;
constexpr size_t kMaxResponseBytes = 262144;
constexpr size_t kMaxStateBytes = 8192;
constexpr size_t kMaxImageBytes = 4u * 1024 * 1024;
constexpr size_t kMaxQuestions = 16;
constexpr size_t kMaxTools = 96;
constexpr size_t kMaxGroups = 16;
constexpr size_t kMaxOptions = 64;
constexpr int kMaxPlanPasses = 40;
constexpr int kMaxPlanSteps = 8;
constexpr double kStandaloneMin = 0.5;
constexpr size_t kMaxSuggestions = 2;
constexpr int kShortlist = 8; // tools kept for the picks after the first; 0 keeps all
constexpr double kAlsoMin = 0.2; // a first-pick runner-up rated this high is taken as well; 1 is off
const char *const kNextEdit = "Choose the next edit that the request still needs. Choose done when nothing else is needed.";
const char *const kNextKind = "Choose the kind of edit that the request still needs. Choose done when nothing else is needed.";
const char *const kPickEdit = "Choose the edit of this kind that the request needs. Choose none when no edit of this kind is needed.";
const char *const kPartEdit = "Choose the edit that this part of the request asks for. Choose done when it asks for no edit.";
const char *const kKeepPart = "No edit; this part of the request does not ask for a change";
const char *const kKeepSpan = "No edit; this part of the video stays as it is, in its normal colour and sound";
const char *const kKeep = "No edit is needed; keep everything unchanged";
const char *const kDone = "Nothing else; the planned edits already carry out the request";
const char *const kNone = "None of these; no edit of this kind is needed";
using Clock = std::chrono::steady_clock;

#ifndef HEARTH_LLAMA_REVISION
#define HEARTH_LLAMA_REVISION "unknown"
#endif

using ModelDeleter = hearth::ai::ModelDeleter;
using ContextDeleter = hearth::ai::ContextDeleter;
using MtmdDeleter = hearth::ai::MtmdDeleter;
using MtmdPtr = hearth::ai::MtmdPtr;

std::runtime_error failure(const std::string &operation) {
    return hearth::ai::LlamaRuntime::make_failure(operation);
}
void initialize_runtime() {
    hearth::ai::LlamaRuntime::ensure_initialized();
}

double elapsed_ms(Clock::time_point since) {
    return std::chrono::duration<double, std::milli>(Clock::now() - since).count();
}

uint64_t fnv1a_64_d3(const unsigned char *data, size_t len) {
    uint64_t h = 14695981039346656037ULL;
    for (size_t i = 0; i < len; ++i) {
        h ^= static_cast<uint64_t>(data[i]);
        h *= 1099511628211ULL;
    }
    return h;
}

int64_t d3_file_size_mib(const std::string &path) {
    std::error_code ec;
    const auto sz = std::filesystem::file_size(std::filesystem::u8path(path), ec);
    if (ec) return 0;
    return static_cast<int64_t>((sz + (1024u * 1024u - 1u)) / (1024u * 1024u));
}

// Encodes a minimal valid 8-bit RGB PNG in memory via zlib (already linked) for deterministic
// on-device D3 Edge vision + decision benchmarking with zero APK asset overhead.
std::vector<unsigned char> make_synthetic_benchmark_png(int w, int h) {
    auto put_be32 = [](std::vector<unsigned char> &out, uint32_t v) {
        out.push_back(static_cast<unsigned char>((v >> 24) & 0xff));
        out.push_back(static_cast<unsigned char>((v >> 16) & 0xff));
        out.push_back(static_cast<unsigned char>((v >> 8) & 0xff));
        out.push_back(static_cast<unsigned char>(v & 0xff));
    };
    auto append_chunk = [&](std::vector<unsigned char> &out, const char type[4], const unsigned char *data, size_t len) {
        put_be32(out, static_cast<uint32_t>(len));
        const size_t start = out.size();
        out.insert(out.end(), type, type + 4);
        if (len > 0) out.insert(out.end(), data, data + len);
        const uLong crc = crc32(0L, out.data() + start, static_cast<uInt>(4 + len));
        put_be32(out, static_cast<uint32_t>(crc));
    };

    const size_t stride = 1 + static_cast<size_t>(w) * 3u;
    std::vector<unsigned char> raw(stride * static_cast<size_t>(h), 0);
    for (int y = 0; y < h; ++y) {
        unsigned char *row = raw.data() + static_cast<size_t>(y) * stride;
        row[0] = 0; // filter None
        const float fy = static_cast<float>(y) / static_cast<float>(h);
        for (int x = 0; x < w; ++x) {
            const float fx = static_cast<float>(x) / static_cast<float>(w);
            const float dx = static_cast<float>(x - w / 2);
            const float dy = static_cast<float>(y - h / 2);
            const float r2 = dx * dx + dy * dy;
            unsigned char r = static_cast<unsigned char>(30 + 180 * fx);
            unsigned char g = static_cast<unsigned char>(40 + 140 * fy);
            unsigned char b = static_cast<unsigned char>(180 - 110 * fx);
            if (r2 < static_cast<float>((w / 4) * (w / 4))) {
                r = 242; g = 186; b = 72;
            }
            row[1 + x * 3] = r;
            row[1 + x * 3 + 1] = g;
            row[1 + x * 3 + 2] = b;
        }
    }

    uLongf zlen = compressBound(static_cast<uLong>(raw.size()));
    std::vector<unsigned char> zbuf(zlen);
    if (compress2(zbuf.data(), &zlen, raw.data(), static_cast<uLong>(raw.size()), 1) != Z_OK) {
        throw std::runtime_error("Failed compressing synthetic D3 benchmark PNG");
    }
    zbuf.resize(zlen);

    std::vector<unsigned char> png = {137, 80, 78, 71, 13, 10, 26, 10};
    std::vector<unsigned char> ihdr;
    put_be32(ihdr, static_cast<uint32_t>(w));
    put_be32(ihdr, static_cast<uint32_t>(h));
    ihdr.push_back(8); // bit depth
    ihdr.push_back(2); // RGB
    ihdr.push_back(0);
    ihdr.push_back(0);
    ihdr.push_back(0);
    append_chunk(png, "IHDR", ihdr.data(), ihdr.size());
    append_chunk(png, "IDAT", zbuf.data(), zbuf.size());
    append_chunk(png, "IEND", nullptr, 0);
    return png;
}

void require_fields(const json &object, const std::set<std::string> &allowed, const char *error) {
    if (!object.is_object()) throw std::runtime_error(error);
    for (const auto &[key, value] : object.items()) {
        (void) value;
        if (!allowed.count(key)) throw std::runtime_error(error);
    }
}

std::string text_field(const json &owner, const std::string &key, size_t max_utf16, const char *error) {
    if (!owner.contains(key) || !owner.at(key).is_string()) throw std::runtime_error(error);
    auto text = owner.at(key).get<std::string>();
    if (!d3_bounded_text(text, max_utf16)) throw std::runtime_error(error);
    return text;
}

void check_description(const json &value, const char *error) {
    if (!value.is_string()) throw std::runtime_error(error);
    const auto text = value.get<std::string>();
    if (text.size() > 384 || !d3_bounded_text(text, 384)) throw std::runtime_error(error);
}

void check_choice(const json &criteria, const char *error) {
    if (!criteria.is_object() || criteria.size() < 2 || criteria.size() > kMaxOptions) throw std::runtime_error(error);
    for (const auto &[key, value] : criteria.items()) {
        if (!d3_candidate_id(key)) throw std::runtime_error(error);
        check_description(value, error);
    }
}

void check_levels(const json &criteria, const char *error) {
    if (!criteria.is_array() || criteria.size() < 2 || criteria.size() > 10) throw std::runtime_error(error);
    for (size_t i = 0; i < criteria.size(); ++i) check_description(criteria.at(i), error);
}

// Only bounded text reaches the prompt: no nested descriptions, no extra fields.
void check_question(const std::string &id, const json &question) {
    if (!d3_candidate_id(id)) throw std::runtime_error("Invalid D3 question");
    require_fields(question, {"type", "instructions", "criteria", "when"}, "Unsupported D3 question field");
    text_field(question, "instructions", 4096, "Invalid D3 question instructions");
    const std::string type = question.value("type", "");
    if (type == "choice") {
        if (!question.contains("criteria")) throw std::runtime_error("Invalid D3 choice options");
        check_choice(question.at("criteria"), "Invalid D3 choice options");
    } else if (type == "score") {
        if (!question.contains("criteria")) throw std::runtime_error("Invalid D3 score levels");
        check_levels(question.at("criteria"), "Invalid D3 score levels");
    } else if (type == "noul") {
        if (question.contains("criteria")) {
            const auto &criteria = question.at("criteria");
            require_fields(criteria, {"true", "false"}, "Invalid D3 yes/no descriptions");
            for (const auto &[key, value] : criteria.items()) {
                (void) key;
                check_description(value, "Invalid D3 yes/no descriptions");
            }
        }
    } else {
        throw std::runtime_error("A D3 question must be a choice, score or noul");
    }
}

json parse_request(const std::string &request) {
    if (request.empty() || request.size() > kMaxRequestBytes) throw std::runtime_error("Invalid D3 request size");
    json body = json::parse(request);
    if (!body.is_object()) throw std::runtime_error("A D3 request must be a JSON object");
    return body;
}

// The caller decides which bounded facts describe the editor; none of them are commands.
json bounded_state(const json &body) {
    if (!body.contains("state") || body.at("state").is_null()) return json::object();
    const auto &state = body.at("state");
    if (!state.is_object() || state.dump().size() > kMaxStateBytes)
        throw std::runtime_error("D3 state must be a small JSON object");
    return state;
}

std::string bounded_response(const json &response) {
    auto text = response.dump();
    if (text.size() > kMaxResponseBytes) throw std::runtime_error("D3 response is too large");
    return text;
}

struct When {
    std::string question;
    std::string option;
    bool has_min = false;
    double min = 0.0;
};

When parse_when(const json &when) {
    require_fields(when, {"question", "option", "min"}, "Invalid D3 question condition");
    When out;
    out.question = text_field(when, "question", 128, "Invalid D3 question condition");
    if (!d3_candidate_id(out.question)) throw std::runtime_error("Invalid D3 question condition");
    if (when.contains("option")) {
        out.option = text_field(when, "option", 128, "Invalid D3 question condition");
        if (!d3_candidate_id(out.option)) throw std::runtime_error("Invalid D3 question condition");
    }
    if (when.contains("min")) {
        if (!when.at("min").is_number()) throw std::runtime_error("Invalid D3 question condition");
        out.min = when.at("min").get<double>();
        if (!(out.min >= 0.0 && out.min <= 1.0)) throw std::runtime_error("Invalid D3 question condition");
        out.has_min = true;
    }
    return out;
}

bool satisfied(const json &answer, const When &when) {
    const std::string type = answer.value("type", "");
    if (type == "choice") {
        if (when.option.empty()) throw std::runtime_error("A D3 choice condition needs an option");
        const auto &probabilities = answer.at("probabilities");
        if (!probabilities.contains(when.option)) throw std::runtime_error("Unknown option in a D3 condition");
        if (when.has_min) return probabilities.at(when.option).get<double>() >= when.min;
        return answer.at("choice").get<std::string>() == when.option;
    }
    if (type == "noul") return answer.at("noul").get<double>() >= (when.has_min ? when.min : 0.5);
    throw std::runtime_error("A D3 condition must refer to a choice or noul question");
}

struct Tool {
    std::string id;
    std::string description;
    std::string group;          // empty when the request has no groups
    std::string family;         // alternatives for the same job; a plan takes one of a family
    bool standalone = false;    // a whole request by itself, such as "fix it automatically"
    std::string parameter_type; // empty, "choice" or "score"
    std::string question;
    json criteria;
    // Where the edit acts, such as which clips. Asked before the parameter; empty when the
    // tool has only one place to act.
    std::string target_question;
    json targets;
    // "also": the tool can act on a stretch of time as well as on clips. "only": it is offered
    // just for a part of the request that names a stretch of time. "never": it is not offered
    // for such a part, because a stretch tool does that job.
    std::string span;
    // "seconds": a length of time stated in the request is used as it stands.
    std::string unit;
    // The tool needs words from the request, given in quotes, such as a title.
    bool needs_text = false;
};

struct Group {
    std::string id;
    std::string description;
    bool open = true;
};

// Optional kinds of edit. With them the planner routes to a kind before it picks a tool.
std::vector<Group> parse_groups(const json &body) {
    std::vector<Group> groups;
    if (!body.contains("groups")) return groups;
    const auto &list = body.at("groups");
    if (!list.is_array() || list.size() < 2 || list.size() > kMaxGroups) throw std::runtime_error("Offer 2 to 16 D3 tool groups");
    std::set<std::string> ids;
    for (size_t i = 0; i < list.size(); ++i) {
        const auto &item = list.at(i);
        require_fields(item, {"id", "description"}, "Invalid D3 tool group");
        Group group;
        group.id = text_field(item, "id", 128, "Invalid D3 tool group");
        if (!d3_candidate_id(group.id) || group.id == "done" || !ids.insert(group.id).second)
            throw std::runtime_error("Invalid D3 tool group");
        if (!item.contains("description")) throw std::runtime_error("Invalid D3 tool group");
        check_description(item.at("description"), "Invalid D3 tool group");
        group.description = item.at("description").get<std::string>();
        groups.push_back(std::move(group));
    }
    return groups;
}

std::vector<Tool> parse_tools(const json &body, const std::vector<Group> &groups) {
    if (!body.contains("tools") || !body.at("tools").is_array()) throw std::runtime_error("Invalid D3 tools");
    const auto &list = body.at("tools");
    if (list.empty() || list.size() > kMaxTools) throw std::runtime_error("Offer 1 to 96 D3 tools");
    std::vector<Tool> tools;
    std::set<std::string> ids;
    for (size_t i = 0; i < list.size(); ++i) {
        const auto &item = list.at(i);
        require_fields(item, {"id", "description", "group", "family", "standalone", "parameter", "target", "span", "text"}, "Invalid D3 tool");
        Tool tool;
        tool.id = text_field(item, "id", 128, "Invalid D3 tool");
        // "done" and "none" are the planner's own stop options.
        if (!d3_candidate_id(tool.id) || tool.id == "done" || tool.id == "none" || !ids.insert(tool.id).second)
            throw std::runtime_error("Invalid D3 tool");
        tool.family = tool.id;
        if (item.contains("family")) {
            tool.family = text_field(item, "family", 128, "Invalid D3 tool family");
            if (!d3_candidate_id(tool.family)) throw std::runtime_error("Invalid D3 tool family");
        }
        if (item.contains("standalone")) {
            if (!item.at("standalone").is_boolean()) throw std::runtime_error("Invalid D3 tool");
            tool.standalone = item.at("standalone").get<bool>();
        }
        if (!groups.empty()) {
            tool.group = text_field(item, "group", 128, "A grouped D3 tool needs its group");
            bool known = false;
            for (const auto &group : groups) known = known || group.id == tool.group;
            if (!known) throw std::runtime_error("A grouped D3 tool needs its group");
        } else if (item.contains("group")) {
            throw std::runtime_error("D3 tool groups were not offered");
        }
        if (!item.contains("description")) throw std::runtime_error("Invalid D3 tool description");
        check_description(item.at("description"), "Invalid D3 tool description");
        tool.description = item.at("description").get<std::string>();
        if (item.contains("parameter")) {
            const auto &parameter = item.at("parameter");
            require_fields(parameter, {"type", "question", "criteria", "unit"}, "Invalid D3 tool parameter");
            if (parameter.contains("unit")) {
                tool.unit = text_field(parameter, "unit", 16, "Invalid D3 tool unit");
                if (tool.unit != "seconds") throw std::runtime_error("Invalid D3 tool unit");
            }
            tool.parameter_type = parameter.value("type", "");
            tool.question = text_field(parameter, "question", 512, "Invalid D3 tool question");
            if (!parameter.contains("criteria")) throw std::runtime_error("Invalid D3 tool parameter");
            tool.criteria = parameter.at("criteria");
            if (tool.parameter_type == "choice") check_choice(tool.criteria, "Invalid D3 tool options");
            else if (tool.parameter_type == "score") check_levels(tool.criteria, "Invalid D3 tool levels");
            else throw std::runtime_error("A D3 tool parameter must be a choice or a score");
        }
        if (item.contains("text")) {
            if (!item.at("text").is_boolean()) throw std::runtime_error("Invalid D3 tool");
            tool.needs_text = item.at("text").get<bool>();
        }
        if (item.contains("span")) {
            tool.span = text_field(item, "span", 8, "Invalid D3 tool span");
            if (tool.span != "also" && tool.span != "only" && tool.span != "never") throw std::runtime_error("Invalid D3 tool span");
        }
        if (item.contains("target")) {
            const auto &target = item.at("target");
            require_fields(target, {"question", "criteria"}, "Invalid D3 tool target");
            tool.target_question = text_field(target, "question", 512, "Invalid D3 tool target");
            if (!target.contains("criteria")) throw std::runtime_error("Invalid D3 tool target");
            tool.targets = target.at("criteria");
            check_choice(tool.targets, "Invalid D3 tool targets");
        }
        tools.push_back(std::move(tool));
    }
    return tools;
}

// Words the request puts in quotes, such as a title: "…", “…”, «…», 「…」 or '…'. The first
// quoted run of at least one character, trimmed and at most 200 bytes; empty when there is none.
struct Quoted {
    size_t start = std::string::npos; // byte range of the whole quotation, quotes included
    size_t end = 0;
    std::string text;
};

Quoted find_quoted(const std::string &request) {
    static const std::vector<std::pair<std::string, std::string>> pairs = {
        {"\"", "\""}, {"\xE2\x80\x9C", "\xE2\x80\x9D"}, {"\xC2\xAB", "\xC2\xBB"}, {"\xE3\x80\x8C", "\xE3\x80\x8D"},
        {"\xE2\x80\x98", "\xE2\x80\x99"}, {"'", "'"},
    };
    Quoted best;
    for (const auto &[open, close] : pairs) {
        size_t from = 0;
        while (true) {
            const size_t a = request.find(open, from);
            if (a == std::string::npos) break;
            // A plain apostrophe inside a word (don't, it's) is not a quote.
            if (open == "'" && a > 0 && std::isalpha(static_cast<unsigned char>(request[a - 1]))) { from = a + 1; continue; }
            const size_t b = request.find(close, a + open.size());
            if (b == std::string::npos) break;
            std::string inner = request.substr(a + open.size(), b - a - open.size());
            while (!inner.empty() && std::isspace(static_cast<unsigned char>(inner.front()))) inner.erase(inner.begin());
            while (!inner.empty() && std::isspace(static_cast<unsigned char>(inner.back()))) inner.pop_back();
            if (!inner.empty() && inner.size() <= 200 && a < best.start) { best.start = a; best.end = b + close.size(); best.text = inner; }
            break;
        }
    }
    return best;
}

// The one option a request names word for word, such as "top" in "add the title at the top" or
// "square" in "crop to a square", or empty when it names none or several. The model then is not
// asked: measured, it put a title "at the top" at the bottom, choosing the option listed first.
std::string literal_option(const std::string &request, const json &criteria) {
    std::string lower = " " + request + " ";
    for (auto &c : lower) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    for (auto &c : lower) if (!std::isalnum(static_cast<unsigned char>(c)) && static_cast<unsigned char>(c) < 0x80) c = ' ';
    std::string found;
    for (const auto &[key, value] : criteria.items()) {
        (void) value;
        std::string word = key;
        for (auto &c : word) c = c == '_' ? ' ' : static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
        if (word.size() < 3 || lower.find(" " + word + " ") == std::string::npos) continue;
        if (!found.empty()) return std::string();
        found = key;
    }
    return found;
}

// The request with its quoted words replaced by an ellipsis, so the words of a title such as
// "Black and White Days" are not read as a request for black and white.
std::string without_quoted(const std::string &request) {
    const Quoted q = find_quoted(request);
    if (q.start == std::string::npos) return request;
    return request.substr(0, q.start) + "\xE2\x80\x9C\xE2\x80\xA6\xE2\x80\x9D" + request.substr(q.end);
}

// A stretch of the video named in words, in seconds from the start. end < 0 runs to the end of
// the video; last >= 0 means the final `last` seconds instead.
struct Span {
    bool found = false;
    double start = 0.0;
    double end = -1.0;
    double last = -1.0;
    bool fraction = false; // start and end are shares of the whole video, 0 to 1
    std::string text; // the request with the stretch replaced by "this part"
};

// Numbers must come from the request itself: a decision model chooses between options and
// cannot write "20 seconds". These read the plain ways a person names a time or a stretch.
double time_value(const std::smatch &match, size_t number, size_t unit) {
    const double value = std::stod(match[number].str());
    const std::string name = match[unit].str();
    return !name.empty() && name[0] == 'm' ? value * 60.0 : value;
}

Span find_span(const std::string &request, double previous_end) {
    static const std::string time = R"((\d+(?:\.\d+)?)\s*(seconds?|secs?|s|minutes?|mins?|m)\b)";
    static const std::string bare = R"((\d+(?:\.\d+)?)\s*(seconds?|secs?|s|minutes?|mins?|m)?)";
    // "the first 2 seconds of every clip" is a trim of each clip, not a stretch of the video.
    static const std::string not_clip = R"((?!\s+(?:of|from|in|on)\s+(?:\w+\s+){0,3}clips?\b))";
    const auto flags = std::regex::icase | std::regex::ECMAScript;
    static const std::regex range("(?:from\\s+|between\\s+)?" + bare + "\\s*(?:to|until|till|and|-)\\s*" + time + not_clip, flags);
    static const std::regex first("(?:the\\s+)?(?:first|opening|initial)\\s+" + time + not_clip, flags);
    static const std::regex last("(?:the\\s+)?(?:last|final|closing)\\s+" + time + not_clip, flags);
    static const std::regex after("(?:after|from|past)\\s+(?:the\\s+first\\s+)?" + time + "(?:\\s+(?:on|onwards?|to\\s+the\\s+end))?" + not_clip, flags);
    static const std::regex until("(?:until|up\\s+to|before|till)\\s+(?:the\\s+)?" + time + not_clip, flags);
    static const std::regex rest(R"((?:the\s+)?(?:rest|remainder|remaining\s+part)(?:\s+of\s+(?:it|the\s+video))?|everything\s+else)", flags);
    static const std::regex unit_only("(?:the\\s+)?(first|opening|last|final)\\s+(second|minute)\\b" + not_clip, flags);
    static const std::regex half("(?:the\\s+)?(first|second|last|other)\\s+half" + not_clip, flags);
    Span span;
    std::smatch match;
    auto word = [&](size_t group) {
        std::string value = match[group].str();
        for (auto &c : value) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
        return value;
    };
    if (std::regex_search(request, match, half)) {
        const bool opening = word(1) == "first";
        span.fraction = true;
        span.start = opening ? 0.0 : 0.5;
        span.end = opening ? 0.5 : 1.0;
    } else if (std::regex_search(request, match, unit_only)) {
        const double length = word(2) == "minute" ? 60.0 : 1.0;
        if (word(1) == "last" || word(1) == "final") span.last = length;
        else span.end = length;
    } else if (std::regex_search(request, match, range)) {
        span.start = time_value(match, 1, match[2].matched ? 2 : 4);
        span.end = time_value(match, 3, 4);
    } else if (std::regex_search(request, match, first)) {
        span.end = time_value(match, 1, 2);
    } else if (std::regex_search(request, match, last)) {
        span.last = time_value(match, 1, 2);
    } else if (std::regex_search(request, match, until)) {
        span.end = time_value(match, 1, 2);
    } else if (std::regex_search(request, match, after)) {
        span.start = time_value(match, 1, 2);
    } else if (previous_end > 0.0 && std::regex_search(request, match, rest)) {
        span.start = previous_end;
    } else {
        return span;
    }
    if (span.last < 0.0 && span.end >= 0.0 && span.end <= span.start) return span;
    span.found = true;
    span.text = request.substr(0, static_cast<size_t>(match.position(0))) + "this part" +
        request.substr(static_cast<size_t>(match.position(0) + match.length(0)));
    return span;
}

// A length of time stated outright, as in "trim 2 seconds off the start". Negative when none.
// `without` receives the request with that length left out: "2 seconds" beside "every clip"
// reads to the model like "the second clip".
double find_seconds(const std::string &request, std::string &without) {
    static const std::regex time(R"((?:the\s+)?(?:(?:first|last)\s+)?(\d+(?:\.\d+)?)\s*(seconds?|secs?|s|minutes?|mins?|m)\b)", std::regex::icase | std::regex::ECMAScript);
    std::smatch match;
    without = request;
    if (!std::regex_search(request, match, time)) return -1.0;
    without = request.substr(0, static_cast<size_t>(match.position(0))) + "some time" +
        request.substr(static_cast<size_t>(match.position(0) + match.length(0)));
    return time_value(match, 1, 2);
}

// Splits a request into the parts that each ask for one edit: "trim the start, add fades and
// mute it" is three. Parts end at punctuation and at joining words in English, Arabic and
// Chinese. Fixed phrases that contain a joining word, such as "black and white", stay whole.
// This is deliberately plain text handling; the model decides what each part means.
std::vector<std::string> split_clauses(const std::string &request) {
    std::string text = request;
    auto lowered = [](std::string value) {
        for (auto &c : value) if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
        return value;
    };
    // "fade in and out" names two edits but its second half is not a request by itself.
    for (const auto &rewrite : std::vector<std::pair<std::string, std::string>>{
             {"fade in and out", "fade in and fade out"}, {"fades in and out", "fade in and fade out"},
             {"fade it in and out", "fade in and fade out"}}) {
        for (size_t at = lowered(text).find(rewrite.first); at != std::string::npos; at = lowered(text).find(rewrite.first, at + rewrite.second.size()))
            text.replace(at, rewrite.first.size(), rewrite.second);
    }
    const std::string lower = lowered(text);
    std::vector<bool> whole(text.size(), false);
    for (const char *phrase : {"black and white", "black & white", "back and forth", "up and down", "left and right",
                               "more and more", "pan and zoom", "drag and drop", "cut and paste",
                               "\xD8\xA7\xD9\x84\xD8\xA3\xD8\xA8\xD9\x8A\xD8\xB6 \xD9\x88\xD8\xA7\xD9\x84\xD8\xA3\xD8\xB3\xD9\x88\xD8\xAF",   // الأبيض والأسود
                               "\xD8\xA7\xD9\x84\xD8\xA7\xD8\xA8\xD9\x8A\xD8\xB6 \xD9\x88\xD8\xA7\xD9\x84\xD8\xA7\xD8\xB3\xD9\x88\xD8\xAF",   // الابيض والاسود
                               "\xD8\xA3\xD8\xA8\xD9\x8A\xD8\xB6 \xD9\x88\xD8\xA3\xD8\xB3\xD9\x88\xD8\xAF",                                   // أبيض وأسود
                               "\xD8\xA7\xD8\xA8\xD9\x8A\xD8\xB6 \xD9\x88\xD8\xA7\xD8\xB3\xD9\x88\xD8\xAF"}) {                                // ابيض واسود
        const std::string needle(phrase);
        for (size_t at = lower.find(needle); at != std::string::npos; at = lower.find(needle, at + needle.size()))
            std::fill(whole.begin() + static_cast<std::ptrdiff_t>(at), whole.begin() + static_cast<std::ptrdiff_t>(at + needle.size()), true);
    }
    for (size_t from = 0; from < text.size();) {
        const Quoted q = find_quoted(text.substr(from));
        if (q.start == std::string::npos) break;
        std::fill(whole.begin() + static_cast<std::ptrdiff_t>(from + q.start), whole.begin() + static_cast<std::ptrdiff_t>(from + q.end), true);
        from += q.end;
    }
    {
        static const std::regex between(R"(between\s+\d[\w.:]*(?:\s+\w+)?\s+and\s+\d)", std::regex::icase | std::regex::ECMAScript);
        for (std::sregex_iterator it(lower.begin(), lower.end(), between), none; it != none; ++it)
            std::fill(whole.begin() + it->position(0), whole.begin() + it->position(0) + it->length(0), true);
    }
    static const std::vector<std::string> joins = {
        " and ", " then ", " also ", " plus ", " & ",
        " \xD8\xAB\xD9\x85 ",                                   // ثم
        "\xD8\x8C", "\xD8\x9B",                                 // ، ؛
        "\xEF\xBC\x8C", "\xE3\x80\x81", "\xEF\xBC\x9B", "\xE3\x80\x82", // ， 、 ； 。
        "\xE7\x84\xB6\xE5\x90\x8E", "\xE5\xB9\xB6\xE4\xB8\x94",  // 然后 并且
    };
    // Arabic joins with a one-letter prefix. These common words merely begin with that letter.
    static const std::vector<std::string> waw_words = {
        "\xD9\x88\xD8\xB3\xD8\xB7", "\xD9\x88\xD8\xA7\xD8\xAD\xD8\xAF", "\xD9\x88\xD9\x82\xD8\xAA", "\xD9\x88\xD8\xB6\xD9\x88\xD8\xAD",
        "\xD9\x88\xD8\xAC\xD9\x87", "\xD9\x88\xD8\xB1\xD8\xA7\xD8\xA1", "\xD9\x88\xD8\xB6\xD8\xB9", "\xD9\x88\xD8\xB5\xD9\x81",
    }; // وسط واحد وقت وضوح وجه وراء وضع وصف
    std::vector<std::string> clauses;
    auto digit = [&](size_t i) { return i < text.size() && text[i] >= '0' && text[i] <= '9'; };
    auto close = [&](size_t from, size_t to) {
        size_t a = from, b = to;
        while (a < b && static_cast<unsigned char>(text[a]) <= ' ') ++a;
        while (b > a && static_cast<unsigned char>(text[b - 1]) <= ' ') --b;
        size_t letters = 0;
        for (size_t i = a; i < b; ++i) if ((static_cast<unsigned char>(text[i]) & 0xC0) != 0x80) ++letters;
        if (letters >= 3) clauses.push_back(text.substr(a, b - a));
    };
    size_t start = 0;
    for (size_t i = 0; i < text.size();) {
        if (whole[i]) { ++i; continue; }
        size_t skip = 0;
        const char c = text[i];
        if (c == ',' || c == ';' || c == '\n' || c == '!' || c == '?') skip = 1;
        else if (c == ':' && !(i > 0 && digit(i - 1) && digit(i + 1))) skip = 1;
        else if (c == '.' && (i + 1 == text.size() || static_cast<unsigned char>(text[i + 1]) <= ' ')) skip = 1;
        else if (c == ' ' && lower.compare(i, 3, " \xD9\x88") == 0 && i + 3 < text.size() && text[i + 3] != ' ') {
            bool word = false;
            for (const auto &known : waw_words) word = word || lower.compare(i + 1, known.size(), known) == 0;
            if (!word && !whole[i + 1]) skip = 3;
        }
        if (!skip) {
            for (const auto &join : joins) {
                if (lower.compare(i, join.size(), join) != 0) continue;
                bool inside = false;
                for (size_t j = i; j < i + join.size(); ++j) inside = inside || whole[j];
                if (!inside) skip = join.size();
                break;
            }
        }
        if (!skip) { ++i; continue; }
        close(start, i);
        i += skip;
        start = i;
    }
    close(start, text.size());
    if (clauses.size() > static_cast<size_t>(kMaxPlanSteps)) clauses.resize(static_cast<size_t>(kMaxPlanSteps));
    return clauses;
}

// What the model was shown and how it answered, kept so a person can inspect the plan.
json round_record(const char *kind, const std::string &group, const json &answer) {
    json round = json::object();
    round["kind"] = std::string(kind);
    if (!group.empty()) round["group"] = group;
    round["choice"] = answer.at("choice");
    round["probabilities"] = answer.at("probabilities");
    round["confidence"] = answer.at("confidence");
    return round;
}
} // namespace

struct Session::Impl {
    struct CachedVisionChunk {
        std::vector<float> embeddings;
        size_t n_tokens = 0;
        llama_pos n_pos = 0;
        bool use_mrope = false;
        std::vector<mtmd_decoder_pos> rel_pos;
    };

    std::mutex run;
    std::atomic<uint64_t> active{0};
    std::atomic<uint64_t> cancelled{0};
    std::atomic<bool> stop{false};
    std::atomic<bool> closing{false};
    Clock::time_point deadline{};
    hearth::ai::CpuTopology topology;
    hearth::ai::ComputeMode requested_mode = hearth::ai::ComputeMode::AUTO;
    hearth::ai::ComputePlan active_plan;
    hearth::ai::OffloadTelemetry offload_telemetry;
    ggml_backend_dev_t active_gpu_dev = nullptr;
    bool vision_on_gpu = false;
    bool vision_gpu_fallback = false;
    std::string vision_backend_label = "CPU";
    int threads = 4;
    int vision_threads = 4;
    std::string model_path;
    std::string projector_path;
    std::unique_ptr<llama_model, ModelDeleter> model;
    // Declared before the context so the context is released first. Without an attached pool
    // the CPU backend starts and joins its workers for every graph, and a plan runs several.
    hearth::ai::ThreadPool workers;
    hearth::ai::ThreadPool workers_batch;
    std::unique_ptr<llama_context, ContextDeleter> context;
    MtmdPtr vision; // resident image projector, loaded on the first image
    server_decision_context decision;
    // Fast FNV-1a digest + size + verified zero-decode vision splice cache. On pass #1 we encode
    // the image and capture exact embeddings, M-RoPE relative positions, and wrapper tokens;
    // passes #2..#12 skip JPEG/PNG decode, pixel preprocessing, and mtmd_tokenize completely!
    uint64_t cached_image_hash = 0;
    size_t cached_image_size = 0;
    std::vector<std::vector<float>> cached_embeddings;
    std::vector<CachedVisionChunk> cached_vision_chunks;
    std::vector<llama_token> cached_fixed_prefix;
    std::vector<llama_token> cached_img_beg_tokens;
    std::vector<llama_token> cached_img_end_tokens;
    bool cached_fast_splice_verified = false;
    int passes = 0;
    size_t tokens = 0; // prompt tokens over every pass of the request; cost follows this number
    double image_ms = 0.0;

    ~Impl() {
        vision.reset();
        if (context) llama_detach_threadpool(context.get());
        context.reset();
        workers_batch.reset();
        workers.reset();
    }

    void clear_vision_cache() {
        cached_image_hash = 0;
        cached_image_size = 0;
        cached_embeddings.clear();
        cached_vision_chunks.clear();
        cached_fixed_prefix.clear();
        cached_img_beg_tokens.clear();
        cached_img_end_tokens.clear();
        cached_fast_splice_verified = false;
    }

    bool aborted() const { return stop.load() || closing.load() || Clock::now() >= deadline; }

    void check() const {
        if (stop.load() || closing.load()) throw std::runtime_error("D3 decision cancelled");
        if (Clock::now() >= deadline) throw std::runtime_error("D3 decision exceeded 120 seconds");
    }

    // One request at a time; a cancel for another request never stops this one.
    struct Scope {
        Impl &session;
        hearth::ai::ScopedBackgroundNice bg_nice;
        hearth::ai::ScopedBigCoreAffinity affinity;
        hearth::ai::ThreadPool::ScopedActive active_pool;
        hearth::ai::ThreadPool::ScopedActive active_batch_pool;
        Scope(Impl &owner, uint64_t id)
            : session(owner),
              bg_nice(4),
              affinity(owner.topology.perf_cores),
              active_pool(owner.workers),
              active_batch_pool(owner.workers_batch) {
            session.deadline = Clock::now() + std::chrono::seconds(kDeadlineSeconds);
            session.passes = 0;
            session.tokens = 0;
            session.image_ms = 0.0;
            hearth::ai::LlamaRuntime::clear_thread_error();
            session.stop.store(false);
            session.active.store(id);
            if (session.cancelled.load() == id) session.stop.store(true);
            // A constructor that throws gets no destructor; leave no request marked active.
            if (session.aborted()) {
                session.active.store(0);
                session.check();
            }
        }
        ~Scope() { session.active.store(0); }
    };

    bool try_open_for_plan(const hearth::ai::ComputePlan &plan, std::string &err_out) {
        vision.reset();
        if (context) llama_detach_threadpool(context.get());
        context.reset();
        model.reset();
        active_gpu_dev = nullptr;
        offload_telemetry = {};

        auto model_params = llama_model_default_params();
        model_params.n_gpu_layers = plan.n_gpu_layers;
        model_params.load_mode =
            (plan.backend == hearth::ai::BackendKind::CPU)
                ? LLAMA_LOAD_MODE_MMAP
                : LLAMA_LOAD_MODE_NONE;

        ggml_backend_dev_t device_list[3] = { nullptr, nullptr, nullptr };
        ggml_backend_dev_t cpu_dev = hearth::ai::LlamaRuntime::cpu_device();
        ggml_backend_dev_t gpu_dev = nullptr;

        if (plan.backend != hearth::ai::BackendKind::CPU) {
            gpu_dev = hearth::ai::LlamaRuntime::device_for_backend(plan.backend);
            if (!gpu_dev) {
                err_out = std::string("Selected D3 GPU backend ") + plan.backend_label() + " has no device";
                return false;
            }
            device_list[0] = gpu_dev;
            device_list[1] = cpu_dev;
            device_list[2] = nullptr;
            model_params.devices = device_list;
        } else {
            device_list[0] = cpu_dev;
            device_list[1] = nullptr;
            model_params.devices = device_list;
        }

        hearth::ai::LlamaRuntime::clear_thread_error();
        std::string loader_logs;
        try {
            hearth::ai::LlamaRuntime::ScopedLoaderLogCapture capture;
            model.reset(llama_model_load_from_file(model_path.c_str(), model_params));
            loader_logs = capture.logs();
        } catch (const std::exception &e) {
            err_out = e.what();
            model.reset();
            return false;
        } catch (...) {
            err_out = "Unknown error loading D3 model on " + std::string(plan.backend_label());
            model.reset();
            return false;
        }

        if (!model) {
            err_out = failure("Could not load the D3 model").what();
            return false;
        }
        if (common_get_decision_type(model.get()) != COMMON_DECISION_TYPE_VLLM_D3) {
            model.reset();
            throw std::runtime_error("Model is not a D3 decision model");
        }

        const std::string buf_prefix =
            (plan.backend == hearth::ai::BackendKind::VULKAN) ? "Vulkan"
            : (plan.backend == hearth::ai::BackendKind::OPENCL) ? "OpenCL"
            : "";
        offload_telemetry = hearth::ai::parse_offload_telemetry(loader_logs, buf_prefix);

        auto context_params = llama_context_default_params();
        context_params.n_ctx = context_params.n_batch = context_params.n_ubatch = kContext;
        context_params.n_seq_max = 1;
        context_params.n_threads = threads;
        context_params.n_threads_batch = vision_threads;
        context_params.attention_type = LLAMA_ATTENTION_TYPE_NON_CAUSAL;
        context_params.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;

        hearth::ai::LlamaRuntime::clear_thread_error();
        try {
            context.reset(llama_init_from_model(model.get(), context_params));
        } catch (const std::exception &e) {
            err_out = e.what();
            context.reset();
            model.reset();
            return false;
        } catch (...) {
            err_out = "Unknown D3 context init error on " + std::string(plan.backend_label());
            context.reset();
            model.reset();
            return false;
        }

        if (!context) {
            err_out = failure("Could not initialize D3 inference").what();
            model.reset();
            return false;
        }
        if (llama_get_causal_attn(context.get())) {
            context.reset();
            model.reset();
            err_out = "D3 requires non-causal attention";
            return false;
        }

        // Verify lazy GPU compute pipelines inside open() so any driver shader rejection
        // automatically fails over (Vulkan <-> Adreno OpenCL -> ARM64 CPU) without failing the user.
        if (plan.backend != hearth::ai::BackendKind::CPU) {
            std::string verify_err;
            if (!hearth::ai::LlamaRuntime::verify_gpu_compute_pipelines(
                    model.get(), context.get(), verify_err)) {
                err_out = verify_err;
#ifdef __ANDROID__
                __android_log_print(
                    ANDROID_LOG_WARN,
                    "HearthD3",
                    "D3 GPU pipeline verification failed on %s: %s",
                    plan.backend_label(),
                    verify_err.c_str());
#endif
                context.reset();
                model.reset();
                return false;
            }
        }

        active_plan = plan;
        active_gpu_dev = gpu_dev;
        vision_on_gpu = plan.vision_on_gpu && (gpu_dev != nullptr);
        vision_gpu_fallback = false;
        vision_backend_label = vision_on_gpu
            ? (std::string(plan.backend_label()) + " GPU")
            : "CPU";
        return true;
    }

    mtmd_context *ensure_vision(bool force_cpu = false) {
        const bool want_gpu = (!force_cpu) && vision_on_gpu && !vision_gpu_fallback && (active_gpu_dev != nullptr);
        if (vision && !force_cpu) return vision.get();
        vision.reset();

        auto try_load = [&](bool use_gpu) -> MtmdPtr {
            auto params = mtmd_context_params_default();
            params.use_gpu = use_gpu;
            params.device = use_gpu ? active_gpu_dev : nullptr;
            params.n_threads = vision_threads;
            params.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
            params.warmup = false;
            // The decision template writes this marker where the image goes.
            params.media_marker = get_media_marker();
            params.progress_callback = [](float, void *user) { return !static_cast<Impl *>(user)->aborted(); };
            params.progress_callback_user_data = this;
            hearth::ai::LlamaRuntime::clear_thread_error();
            return MtmdPtr(mtmd_init_from_file(projector_path.c_str(), model.get(), params));
        };

        if (want_gpu) {
            try {
                vision = try_load(true);
            } catch (...) {
                vision.reset();
            }
            if (vision && mtmd_support_vision(vision.get())) {
                vision_backend_label = std::string(active_plan.backend_label()) + " GPU";
                return vision.get();
            }
            vision_gpu_fallback = true;
            vision.reset();
        }

        vision = try_load(false);
        if (!vision || !mtmd_support_vision(vision.get())) {
            vision.reset();
            check();
            throw failure("Could not load the D3 image projector");
        }
        vision_backend_label = vision_gpu_fallback ? "CPU (GPU fallback)" : "CPU";
        return vision.get();
    }

    // Validates the encoded bytes before any decoder sees them and keys the embedding/splice cache.
    std::vector<raw_buffer> use_image(const unsigned char *image, size_t size) {
        std::vector<raw_buffer> files;
        if (!image) return files;
        if (size == 0 || size > kMaxImageBytes) throw std::runtime_error("The local preview is too large");
        const uint64_t digest = fnv1a_64_d3(image, size);
        if (cached_image_size != size || cached_image_hash != digest) {
            d3_validate_encoded_image(image, size, 1024, 1024u * 1024u);
            clear_vision_cache();
            cached_image_hash = digest;
            cached_image_size = size;
        }
        files.emplace_back(image, image + size);
        ensure_vision();
        return files;
    }

    // Experimental: replace the template's single media region with timestamped temporal pairs.
    void splice_video(server_task &task, const VideoInput &video, mtmd_context *mctx) {
        if (!task.decision.order.empty()) throw std::runtime_error("Unsupported D3 video token metadata");
        size_t first = 0;
        while (first < task.tokens.size() && task.tokens[first] != LLAMA_TOKEN_NULL) ++first;
        if (first == 0 || first >= task.tokens.size()) throw std::runtime_error("Missing D3 video template marker");
        const auto &chunk = task.tokens.find_chunk(first);
        if (!chunk) throw std::runtime_error("Missing D3 video template chunk");
        const size_t count = mtmd_input_chunk_get_n_tokens(chunk.get());
        if (!count || count >= task.tokens.size() - first) throw std::runtime_error("Invalid D3 video template chunk");
        const auto vocab = llama_model_get_vocab(model.get());
        const auto start = common_tokenize(vocab, "<|vision_start|>", false, true);
        const auto end = common_tokenize(vocab, "<|vision_end|>", false, true);
        if (start.size() != 1 || end.size() != 1 || task.tokens[first - 1] != start[0] || task.tokens[first + count] != end[0])
            throw std::runtime_error("Unsupported D3 video template delimiters");
        server_tokens replacement;
        replacement.has_mtmd = true;
        for (size_t i = 0; i < first - 1; ++i) {
            if (task.tokens[i] == LLAMA_TOKEN_NULL) throw std::runtime_error("Unexpected D3 media");
            replacement.push_back(task.tokens[i]);
        }
        auto temporal = d3_video_temporal_parts(mctx, video.frames, video.source_indices, video.source_fps,
            video.width, video.height, stop);
        for (size_t i = 0; i < temporal.size();) {
            if (temporal[i] != LLAMA_TOKEN_NULL) { replacement.push_back(temporal[i++]); continue; }
            const auto &video_chunk = temporal.find_chunk(i);
            if (!video_chunk) throw std::runtime_error("Missing D3 temporal chunk");
            const auto length = mtmd_input_chunk_get_n_tokens(video_chunk.get());
            if (!length || length > temporal.size() - i) throw std::runtime_error("Invalid D3 temporal chunk");
            replacement.push_back(video_chunk.get());
            i += length;
        }
        for (size_t i = first + count + 1; i < task.tokens.size(); ++i) {
            if (task.tokens[i] == LLAMA_TOKEN_NULL) throw std::runtime_error("Unexpected D3 media");
            replacement.push_back(task.tokens[i]);
        }
        task.tokens = std::move(replacement);
    }

    // One forward pass for one question. Nothing is generated: the answer is read from the
    // option labels' logits at the last prompt token.
    // On passes #2..#N over the same image, uses the verified zero-decode vision splice cache
    // to skip JPEG/PNG decoding, float32 RGB normalization, and mtmd_tokenize completely!
    json evaluate(const json &state, const std::vector<server_decision_question> &questions,
                  const server_decision_question &question, const std::vector<raw_buffer> &files,
                  mtmd_context *mctx, const VideoInput *video) {
        check();
        if (decision.n_variants(question) != 1) throw std::runtime_error("Unsupported D3 question");

        const auto *vocab = llama_model_get_vocab(model.get());
        const auto n_embd = llama_model_n_embd_inp(model.get());
        const int32_t n_vocab = llama_vocab_n_tokens(vocab);

        // --- Fast zero-decode cached-vision splice path (passes #2..#12 on same image) ---
        // Uses ONLY public decision.fill_task(..., no_files, nullptr) (~0.05 ms, zero stb_image/mtmd)
        // and splices verified [img_beg + cached_vision_chunks + img_end] at the verified fixed header!
        if (video == nullptr && files.size() == 1 && cached_fast_splice_verified &&
            !cached_vision_chunks.empty()) {
            const std::vector<raw_buffer> no_files;
            server_task text_task(SERVER_TASK_TYPE_DECISION);
            decision.fill_task(state, questions, question, 0, no_files, nullptr, mtmd_helper_init_opt_default(), text_task);
            const size_t t_size = text_task.tokens.size();
            const size_t split = cached_fixed_prefix.size();
            bool prefix_matches = (text_task.decision.order.empty() &&
                                   text_task.decision.labels.size() == question.options.size() &&
                                   t_size > split);
            for (size_t k = 0; k < split && prefix_matches; ++k) {
                if (text_task.tokens[k] != cached_fixed_prefix[k]) prefix_matches = false;
            }
            if (prefix_matches) {
                size_t total_len = t_size + cached_img_beg_tokens.size() + cached_img_end_tokens.size();
                for (const auto &ch : cached_vision_chunks) total_len += ch.n_tokens;

                if (total_len > 0 && total_len <= static_cast<size_t>(kContext)) {
                    if (auto memory = llama_get_memory(context.get())) llama_memory_clear(memory, true);
                    common_batch batch(context.get());
                    llama_pos pos = 0;

                    for (size_t k = 0; k < split; ++k) {
                        if (batch.add(text_task.tokens[k], pos++, 0, false) < 0)
                            throw std::runtime_error("Invalid D3 prefix batch");
                    }
                    for (llama_token tok : cached_img_beg_tokens) {
                        if (batch.add(tok, pos++, 0, false) < 0)
                            throw std::runtime_error("Invalid D3 img_beg batch");
                    }
                    for (const auto &ch : cached_vision_chunks) {
                        const llama_pos pos0 = pos;
                        for (size_t j = 0; j < ch.n_tokens; ++j) {
                            llama_pos position[GGML_MROPE_SECTIONS] = {
                                pos0 + static_cast<llama_pos>(j),
                                pos0 + static_cast<llama_pos>(j),
                                pos0 + static_cast<llama_pos>(j),
                                pos0 + static_cast<llama_pos>(j),
                            };
                            if (ch.use_mrope && j < ch.rel_pos.size()) {
                                const auto &rel = ch.rel_pos[j];
                                position[0] = pos0 + rel.t;
                                position[1] = pos0 + rel.y;
                                position[2] = pos0 + rel.x;
                                position[3] = rel.z;
                            }
                            if (batch.add_embd({ch.embeddings.data() + j * static_cast<size_t>(n_embd), 1, static_cast<size_t>(n_embd)}, position, 0, false) < 0)
                                throw std::runtime_error("Invalid D3 cached vision batch");
                        }
                        pos = pos0 + ch.n_pos;
                    }
                    for (llama_token tok : cached_img_end_tokens) {
                        if (batch.add(tok, pos++, 0, false) < 0)
                            throw std::runtime_error("Invalid D3 img_end batch");
                    }
                    for (size_t k = split; k < t_size; ++k) {
                        if (batch.add(text_task.tokens[k], pos++, 0, false) < 0)
                            throw std::runtime_error("Invalid D3 suffix batch");
                    }

                    if (batch.size() == static_cast<int32_t>(total_len) && batch.set_output(batch.size() - 1, true)) {
                        if (llama_process(context.get(), LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
                            check();
                            throw failure("D3 cached-vision inference failed");
                        }
                        check();
                        const float *logits = llama_get_logits_ith(context.get(), -1);
                        if (!logits) throw std::runtime_error("D3 answer logits unavailable");
                        std::vector<float> scores;
                        scores.reserve(text_task.decision.labels.size());
                        for (const auto label : text_task.decision.labels) {
                            if (label < 0 || label >= n_vocab || !std::isfinite(logits[label]))
                                throw std::runtime_error("Invalid D3 answer score");
                            scores.push_back(logits[label]);
                        }
                        ++passes;
                        tokens += total_len;
                        return decision.format_answer(question, {scores}, true);
                    }
                }
            }
        }

        server_task task(SERVER_TASK_TYPE_DECISION);
        decision.fill_task(state, questions, question, 0, files, mctx, mtmd_helper_init_opt_default(), task);
        if (video) splice_video(task, *video, mctx);
        const size_t input_size = task.tokens.size();
        if (input_size == 0 || input_size > static_cast<size_t>(kContext) || task.tokens[input_size - 1] == LLAMA_TOKEN_NULL ||
            task.tokens.has_mtmd != !files.empty() || task.decision.labels.size() != question.options.size())
            throw std::runtime_error("Decision prompt is unsupported or exceeds the context");
        if (!task.decision.order.empty() && task.decision.order.size() != input_size)
            throw std::runtime_error("Invalid decision token metadata");
        check();
        if (auto memory = llama_get_memory(context.get())) llama_memory_clear(memory, true);
        // Derived from upstream server-context.cpp add_prompt_mixed/add_mtmd_chunk (MIT).
        // Image embeddings must stay alive until the single full non-causal batch has executed.
        common_batch batch(context.get());
        server_tokens processed;
        processed.has_mtmd = task.tokens.has_mtmd;
        std::vector<std::vector<float>> scratch;
        size_t image_chunks = 0;
        if (n_embd <= 0 || n_embd > 4096 || input_size * static_cast<size_t>(n_embd) > 16 * 1024 * 1024)
            throw std::runtime_error("D3 multimodal batch exceeds its memory bound");
        const bool record_splice = (video == nullptr && files.size() == 1 && !cached_fast_splice_verified && task.decision.order.empty());
        std::vector<CachedVisionChunk> recorded_chunks;
        for (size_t i = 0; i < input_size;) {
            check();
            if (task.tokens[i] != LLAMA_TOKEN_NULL) {
                const auto index = batch.add(task.tokens[i], processed.pos_next(), 0, false);
                if (index < 0) throw std::runtime_error("Invalid D3 text batch");
                if (!task.decision.order.empty()) {
                    const auto order = task.decision.order[i];
                    if (order < LLAMA_DECISION_ORDER_NONE || order > LLAMA_DECISION_ORDER_OPTION)
                        throw std::runtime_error("Unsupported decision token metadata");
                    batch.tokens[static_cast<size_t>(index)].decision_order = order;
                }
                processed.push_back(task.tokens[i++]);
                continue;
            }
            if (!mctx) throw std::runtime_error("Missing D3 image projector");
            const auto &chunk = task.tokens.find_chunk(i);
            if (!chunk || mtmd_input_chunk_get_type(chunk.get()) != MTMD_INPUT_CHUNK_TYPE_IMAGE)
                throw std::runtime_error("Unexpected D3 media chunk");
            const size_t count = mtmd_input_chunk_get_n_tokens(chunk.get());
            if (!count || count > input_size - i) throw std::runtime_error("Invalid D3 image chunk");
            if (!task.decision.order.empty()) {
                for (size_t j = 0; j < count; ++j)
                    if (task.decision.order[i + j] != LLAMA_DECISION_ORDER_NONE)
                        throw std::runtime_error("Unsupported image decision metadata");
            }
            const size_t wanted = count * static_cast<size_t>(n_embd);
            float *rows = nullptr;
            const bool cacheable = video == nullptr;
            if (cacheable && image_chunks < cached_embeddings.size() && cached_embeddings[image_chunks].size() == wanted) {
                rows = cached_embeddings[image_chunks].data();
            } else {
                const auto started = Clock::now();
                int32_t enc_rc = mtmd_encode_chunk(mctx, chunk.get());
                if (enc_rc != 0 && vision_on_gpu && !vision_gpu_fallback && video == nullptr && !aborted()) {
                    // Safe GPU -> CPU vision recovery: keep LLM on GPU, move vision tower to CPU!
                    vision_gpu_fallback = true;
                    mctx = ensure_vision(true);
                    enc_rc = mtmd_encode_chunk(mctx, chunk.get());
                }
                if (enc_rc != 0) {
                    check();
                    throw std::runtime_error("D3 image encoding failed");
                }
                check();
                const float *encoded = mtmd_get_output_embd(mctx);
                if (!encoded) throw std::runtime_error("D3 image embeddings unavailable");
                std::vector<float> copy(encoded, encoded + wanted);
                image_ms += elapsed_ms(started);
                if (!cacheable) {
                    scratch.push_back(std::move(copy));
                    rows = scratch.back().data();
                } else {
                    if (image_chunks < cached_embeddings.size()) cached_embeddings[image_chunks] = std::move(copy);
                    else cached_embeddings.push_back(std::move(copy));
                    rows = cached_embeddings[image_chunks].data();
                }
            }
            ++image_chunks;
            const auto *image_tokens = mtmd_input_chunk_get_tokens_image(chunk.get());
            const llama_pos pos0 = processed.pos_next();
            const bool use_mrope = mtmd_decode_use_mrope(mctx) && image_tokens != nullptr;
            CachedVisionChunk rec;
            if (record_splice && image_tokens != nullptr) {
                rec.embeddings.assign(rows, rows + wanted);
                rec.n_tokens = count;
                rec.n_pos = mtmd_image_tokens_get_n_pos(image_tokens);
                rec.use_mrope = use_mrope;
                if (use_mrope) rec.rel_pos.reserve(count);
            }
            for (size_t j = 0; j < count; ++j) {
                const llama_pos p = pos0 + static_cast<llama_pos>(j);
                llama_pos position[GGML_MROPE_SECTIONS] = {p, p, p, p};
                if (use_mrope) {
                    const auto rel = mtmd_image_tokens_get_decoder_pos(image_tokens, pos0, j);
                    position[0] = rel.t; position[1] = rel.y; position[2] = rel.x; position[3] = rel.z;
                    if (record_splice) {
                        rec.rel_pos.push_back(mtmd_image_tokens_get_decoder_pos(image_tokens, 0, j));
                    }
                }
                if (batch.add_embd({rows + j * static_cast<size_t>(n_embd), 1, static_cast<size_t>(n_embd)}, position, 0, false) < 0)
                    throw std::runtime_error("Invalid D3 image batch");
            }
            if (record_splice && image_tokens != nullptr) {
                recorded_chunks.push_back(std::move(rec));
            }
            processed.push_back_placeholder(chunk.get());
            i += count;
        }

        // Self-verify bit-exact prompt token structure against public text-only fill_task so
        // passes #2..#12 can splice cached vision directly without calling stb_image or mtmd again.
        if (record_splice && !recorded_chunks.empty()) {
            size_t first_null = 0;
            while (first_null < input_size && task.tokens[first_null] != LLAMA_TOKEN_NULL) ++first_null;
            size_t last_null = input_size;
            while (last_null > first_null && task.tokens[last_null - 1] != LLAMA_TOKEN_NULL) --last_null;
            bool contiguous_media = (first_null < last_null);
            for (size_t k = first_null; k < last_null && contiguous_media; ++k) {
                if (task.tokens[k] != LLAMA_TOKEN_NULL) contiguous_media = false;
            }
            if (contiguous_media) {
                const std::vector<raw_buffer> no_files;
                server_task text_task(SERVER_TASK_TYPE_DECISION);
                decision.fill_task(state, questions, question, 0, no_files, nullptr, mtmd_helper_init_opt_default(), text_task);
                const size_t t_size = text_task.tokens.size();
                // Longest common prefix before first_null and longest common suffix after last_null.
                size_t lcp = 0;
                while (lcp < first_null && lcp < t_size && task.tokens[lcp] == text_task.tokens[lcp]) {
                    ++lcp;
                }
                const size_t after_null = input_size - last_null;
                size_t lcs = 0;
                while (lcs < after_null && lcs < (t_size - lcp) &&
                       task.tokens[input_size - 1 - lcs] == text_task.tokens[t_size - 1 - lcs]) {
                    ++lcs;
                }
                if (lcp > 0 && lcs > 0 && (lcp + lcs == t_size)) {
                    cached_fixed_prefix.clear();
                    cached_fixed_prefix.reserve(lcp);
                    for (size_t k = 0; k < lcp; ++k) cached_fixed_prefix.push_back(text_task.tokens[k]);
                    cached_img_beg_tokens.clear();
                    for (size_t k = lcp; k < first_null; ++k) cached_img_beg_tokens.push_back(task.tokens[k]);
                    cached_img_end_tokens.clear();
                    for (size_t k = last_null; k < input_size - lcs; ++k) cached_img_end_tokens.push_back(task.tokens[k]);
                    cached_vision_chunks = std::move(recorded_chunks);
                    cached_fast_splice_verified = true;
                }
            }
        }

        if ((!files.empty() && image_chunks == 0) || batch.size() != static_cast<int32_t>(input_size) ||
            !batch.set_output(batch.size() - 1, true))
            throw std::runtime_error("Invalid D3 batch output");
        if (llama_process(context.get(), LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            check();
            throw failure("D3 inference failed");
        }
        check();
        const float *logits = llama_get_logits_ith(context.get(), -1);
        if (!logits) throw std::runtime_error("D3 answer logits unavailable");
        std::vector<float> scores;
        for (const auto label : task.decision.labels) {
            if (label < 0 || label >= n_vocab || !std::isfinite(logits[label])) throw std::runtime_error("Invalid D3 answer score");
            scores.push_back(logits[label]);
        }
        ++passes;
        tokens += input_size;
        return decision.format_answer(question, {scores}, !files.empty());
    }

    // The cost of a finished request. It also goes to logcat, without any of the request's
    // text, so a phone run can be timed without watching the screen.
    json timing(const char *what, const Clock::time_point &started) const {
        const double total = elapsed_ms(started);
#ifdef __ANDROID__
        __android_log_print(ANDROID_LOG_INFO, "HearthD3", "%s: %d passes, %zu tokens, %.0f ms, image encode %.0f ms",
            what, passes, tokens, total, image_ms);
#else
        (void) what;
#endif
        return json{{"passes", passes}, {"tokens", tokens}, {"elapsedMs", total}, {"imageEncodeMs", image_ms}};
    }

    // A choice asked in its given order and again in reverse, with the two answers averaged. The
    // model prefers whichever option comes first: asked which part to keep for "crop to a square",
    // it gave the first-listed "left half" 0.46 and "a centred square" 0.13.
    json ask_balanced(const json &state, const std::string &id, const std::string &instructions, const json &criteria,
                      const std::vector<raw_buffer> &files, mtmd_context *mctx) {
        const json first = ask(state, id, "choice", instructions, criteria, files, mctx);
        std::vector<std::pair<std::string, json>> items;
        for (const auto &[key, value] : criteria.items()) items.emplace_back(key, value);
        json reversed = json::object();
        for (auto it = items.rbegin(); it != items.rend(); ++it) reversed[it->first] = it->second;
        const json second = ask(state, id, "choice", instructions, reversed, files, mctx);
        json probabilities = json::object();
        std::string best;
        double top = -1.0;
        for (const auto &item : items) {
            const double p = (first.at("probabilities").at(item.first).get<double>() +
                              second.at("probabilities").at(item.first).get<double>()) / 2.0;
            probabilities[item.first] = p;
            if (p > top) { top = p; best = item.first; }
        }
        json answer = json::object();
        answer["choice"] = best;
        answer["probabilities"] = probabilities;
        answer["confidence"] = top;
        return answer;
    }

    // Builds one bounded question and evaluates it.
    json ask(const json &state, const std::string &id, const std::string &type, const std::string &instructions,
             const json &criteria, const std::vector<raw_buffer> &files, mtmd_context *mctx) {
        json question = json{{"type", type}, {"instructions", instructions}};
        question["criteria"] = criteria;
        json questions = json::object();
        questions[id] = question;
        json body = json::object();
        body["state"] = state;
        body["questions"] = questions;
        const auto parsed = decision.parse_questions(body);
        if (parsed.size() != 1) throw std::runtime_error("Invalid D3 question");
        return evaluate(state, parsed, parsed[0], files, mctx, nullptr);
    }
};

Session::Session(const std::string &model_path,
                 const std::string &projector_path,
                 int threads,
                 hearth::ai::ComputeMode compute_mode)
    : impl_(std::make_unique<Impl>()) {
    if (model_path.empty() || projector_path.empty() || model_path.find('\0') != std::string::npos ||
        projector_path.find('\0') != std::string::npos)
        throw std::runtime_error("Invalid D3 model path");
    if (threads < 0 || threads > 16) throw std::runtime_error("D3 threads must be 0 (auto) to 16");
    initialize_runtime();
    hearth::ai::LlamaRuntime::clear_thread_error();
    impl_->topology = hearth::ai::detect_cpu_topology();
    impl_->threads = hearth::ai::recommended_perf_threads(impl_->topology, threads);
    impl_->vision_threads = hearth::ai::recommended_vision_threads(impl_->topology, threads);
    impl_->model_path = model_path;
    impl_->projector_path = projector_path;
    impl_->requested_mode = compute_mode;
    impl_->deadline = Clock::now() + std::chrono::seconds(kDeadlineSeconds);

    // D3 Edge is a compact dense 806 MB Q8_0 model + 116 MB Q8_0 vision tower (not MoE).
    // Prefers Adreno OpenCL Q8_0 DP4A on Adreno (zero Vulkan UI lag), then Vulkan 1.4 on
    // non-Adreno GPUs, then ARM64 Multi-ISA CPU + KleidiAI.
    hearth::ai::ComputePlanInput plan_in;
    plan_in.requested = compute_mode;
    plan_in.model_mib = d3_file_size_mib(model_path);
    plan_in.projector_mib = d3_file_size_mib(projector_path);
    plan_in.sys_avail_mib = hearth::ai::read_mem_available_mib();
    plan_in.is_moe_model = false;
    plan_in.uses_iq_quant = hearth::ai::filename_uses_iq_quant(model_path);
    plan_in.uses_q8_or_q4_0_quant = hearth::ai::filename_uses_q8_or_q4_0_quant(model_path);

    if (compute_mode == hearth::ai::ComputeMode::AUTO) {
        if (!plan_in.uses_iq_quant) {
            const auto ocl_info = hearth::ai::LlamaRuntime::probe_opencl_info();
            if (ocl_info.available && ocl_info.is_adreno) {
                plan_in.opencl = hearth::ai::LlamaRuntime::probe_opencl();
            }
        }
        if (!plan_in.opencl.available) {
            plan_in.vulkan = hearth::ai::LlamaRuntime::probe_vulkan();
        }
    } else if (compute_mode == hearth::ai::ComputeMode::OPENCL_ADRENO) {
        if (plan_in.uses_iq_quant) {
            plan_in.vulkan = hearth::ai::LlamaRuntime::probe_vulkan();
        } else {
            plan_in.opencl = hearth::ai::LlamaRuntime::probe_opencl();
            if (!plan_in.opencl.available) {
                plan_in.vulkan = hearth::ai::LlamaRuntime::probe_vulkan();
            }
        }
    } else if (compute_mode == hearth::ai::ComputeMode::VULKAN_FULL ||
               compute_mode == hearth::ai::ComputeMode::VULKAN_HYBRID) {
        plan_in.vulkan = hearth::ai::LlamaRuntime::probe_vulkan();
    }

    hearth::ai::ComputePlan primary = hearth::ai::plan_compute_offload(plan_in);
    std::string last_err;
    bool opened = impl_->try_open_for_plan(primary, last_err);
    const std::string primary_err = last_err;

    // Cross-GPU failover (Vulkan <-> Adreno OpenCL) before falling back to CPU.
    if (!opened && primary.backend == hearth::ai::BackendKind::VULKAN && !plan_in.uses_iq_quant) {
        plan_in.opencl = hearth::ai::LlamaRuntime::probe_opencl();
        if (plan_in.opencl.available && plan_in.opencl.is_adreno) {
            auto alt_in = plan_in;
            alt_in.requested = hearth::ai::ComputeMode::OPENCL_ADRENO;
            alt_in.vulkan.available = false;
            hearth::ai::ComputePlan alt = hearth::ai::plan_compute_offload(alt_in);
            if (alt.backend == hearth::ai::BackendKind::OPENCL) {
                alt.reason = "Auto-switched to Adreno OpenCL after Vulkan error (" +
                             primary_err.substr(0, 120) + ") · " + alt.reason;
                opened = impl_->try_open_for_plan(alt, last_err);
            }
        }
    } else if (!opened && primary.backend == hearth::ai::BackendKind::OPENCL) {
        plan_in.vulkan = hearth::ai::LlamaRuntime::probe_vulkan();
        if (plan_in.vulkan.available) {
            auto alt_in = plan_in;
            alt_in.requested = hearth::ai::ComputeMode::VULKAN_FULL;
            alt_in.opencl.available = false;
            hearth::ai::ComputePlan alt = hearth::ai::plan_compute_offload(alt_in);
            if (alt.backend == hearth::ai::BackendKind::VULKAN) {
                alt.reason = "Auto-switched to Vulkan after OpenCL error (" +
                             primary_err.substr(0, 120) + ") · " + alt.reason;
                opened = impl_->try_open_for_plan(alt, last_err);
            }
        }
    }

    if (!opened && primary.backend != hearth::ai::BackendKind::CPU) {
        hearth::ai::ComputePlan cpu_fallback;
        cpu_fallback.backend = hearth::ai::BackendKind::CPU;
        cpu_fallback.tier = hearth::ai::OffloadTier::CPU_MULTI_ISA;
        cpu_fallback.n_gpu_layers = 0;
        cpu_fallback.vision_on_gpu = false;
        const std::string &why = !primary_err.empty() ? primary_err : last_err;
        cpu_fallback.reason = "Fell back to ARM64 CPU after D3 GPU error (" + why.substr(0, 140) + ")";
        opened = impl_->try_open_for_plan(cpu_fallback, last_err);
    }

    if (!opened || !impl_->model || !impl_->context) {
        throw std::runtime_error(last_err.empty() ? "Could not load the D3 model" : last_err);
    }

    // Keep worker threads on Prime + Big cores at normal priority with poll=0 (zero UI starvation)
    // and automatic 0.0% idle pause between requests via ThreadPool::ScopedActive.
    const auto pool = hearth::ai::make_perf_threadpool_params(
        impl_->topology, impl_->threads, /*active_poll=*/0, /*start_paused=*/true);
    if (!impl_->workers.init(pool)) throw failure("Could not start the D3 worker pool");
    if (impl_->vision_threads != impl_->threads) {
        const auto batch_pool = hearth::ai::make_perf_threadpool_params(
            impl_->topology, impl_->vision_threads, /*active_poll=*/0, /*start_paused=*/true);
        impl_->workers_batch.init(batch_pool);
    }
    llama_attach_threadpool(
        impl_->context.get(),
        impl_->workers.get(),
        impl_->workers_batch ? impl_->workers_batch.get() : impl_->workers.get());
    llama_set_abort_callback(impl_->context.get(),
        [](void *user) { return static_cast<Impl *>(user)->aborted(); }, impl_.get());
    impl_->decision.init(impl_->model.get());
}

Session::~Session() = default;

std::string Session::info() const {
    const auto &backend = hearth::ai::LlamaRuntime::ensure_initialized();
    json out = json{
        {"backend", impl_->active_plan.backend_label()},
        {"tier", impl_->active_plan.tier_label()},
        {"gpuDevice", impl_->active_plan.device_description},
        {"visionBackend", impl_->vision_backend_label},
        {"layersOffloaded", impl_->offload_telemetry.layers_offloaded},
        {"layersTotal", impl_->offload_telemetry.layers_total},
        {"gpuModelMiB", impl_->offload_telemetry.gpu_model_mib},
        {"cpuModelMiB", impl_->offload_telemetry.cpu_model_mib},
        {"planReason", impl_->active_plan.reason},
        {"runtime", "llama.cpp " HEARTH_LLAMA_REVISION},
        {"cpuVariant", backend.cpu_variant},
        {"armIsa", impl_->topology.isa.summary()},
        {"kleidiai", backend.kleidiai_compiled},
        {"repack", backend.repack_compiled},
        {"threads", impl_->threads},
        {"contextTokens", kContext},
        {"memAvailableMiB", hearth::ai::read_mem_available_mib()},
    };
    out["system"] = std::string(llama_print_system_info());
    return out.dump();
}

std::string Session::benchmark(uint64_t request_id) {
    std::lock_guard<std::mutex> lock(impl_->run);
    Impl::Scope scope(*impl_, request_id);
    impl_->clear_vision_cache();

    const auto png = make_synthetic_benchmark_png(512, 512);
    const auto files = impl_->use_image(png.data(), png.size());
    mtmd_context *vision = impl_->vision.get();

    const json bench_criteria = json{
        {"keep_current", "No edit is needed; keep the photo unchanged"},
        {"black_white", "Convert the photo to crisp high-contrast monochrome"},
        {"warm_cinematic", "Add warm golden highlights and gentle contrast"},
        {"crop_square", "Crop the centered subject to a balanced 1:1 square"},
    };
    const json state = json{{"request", "Make this photo warm and cinematic"}};

    // Pass 1: Cold vision encode + non-causal decision pass
    const auto t1 = Clock::now();
    impl_->ask(state, "bench_v1", "choice",
        "Choose the edit that best matches the request.", bench_criteria, files, vision);
    const double vision_pass_ms = elapsed_ms(t1);
    const double vision_encode_ms = impl_->image_ms;

    // Pass 2: Cached-vision zero-decode splice follow-up pass (proves zero JPEG/preprocess overhead)
    const auto t2 = Clock::now();
    impl_->ask(json{{"request", "Crop this centered emblem to a square"}}, "bench_v2", "choice",
        "Choose the edit that best matches the request.", bench_criteria, files, vision);
    const double cached_vision_pass_ms = elapsed_ms(t2);

    // Pass 3: Text-only decision pass
    const auto t3 = Clock::now();
    const std::vector<raw_buffer> no_files;
    impl_->ask(state, "bench_txt", "choice",
        "Choose the edit that best matches the request.", bench_criteria, no_files, nullptr);
    const double text_pass_ms = elapsed_ms(t3);

    const bool fast_splice_used = impl_->cached_fast_splice_verified;
    impl_->clear_vision_cache();

    const double total_ms = vision_pass_ms + cached_vision_pass_ms + text_pass_ms;
    const double tok_per_sec = total_ms > 1.0 ? (impl_->tokens * 1000.0 / total_ms) : 0.0;
    const auto &backend = hearth::ai::LlamaRuntime::ensure_initialized();

    json out = json{
        {"backend", impl_->active_plan.backend_label()},
        {"tier", impl_->active_plan.tier_label()},
        {"gpuDevice", impl_->active_plan.device_description},
        {"visionBackend", impl_->vision_backend_label},
        {"layersOffloaded", impl_->offload_telemetry.layers_offloaded},
        {"layersTotal", impl_->offload_telemetry.layers_total},
        {"gpuModelMiB", impl_->offload_telemetry.gpu_model_mib},
        {"cpuModelMiB", impl_->offload_telemetry.cpu_model_mib},
        {"visionEncodeMs", vision_encode_ms},
        {"visionPassMs", vision_pass_ms},
        {"cachedVisionPassMs", cached_vision_pass_ms},
        {"textPassMs", text_pass_ms},
        {"fastSpliceActive", fast_splice_used},
        {"totalTokens", impl_->tokens},
        {"tokPerSec", tok_per_sec},
        {"cpuVariant", backend.cpu_variant},
        {"armIsa", impl_->topology.isa.summary()},
        {"kleidiai", backend.kleidiai_compiled},
        {"threads", impl_->threads},
        {"memAvailableMiB", hearth::ai::read_mem_available_mib()},
    };
    return out.dump();
}

void Session::cancel(uint64_t request_id) {
    if (request_id == 0) return;
    impl_->cancelled.store(request_id);
    if (impl_->active.load() == request_id) impl_->stop.store(true);
}

void Session::shutdown() { impl_->closing.store(true); }

std::string Session::answer(uint64_t request_id, const std::string &request,
                            const unsigned char *image, size_t image_size) {
    std::lock_guard<std::mutex> lock(impl_->run);
    Impl::Scope scope(*impl_, request_id);
    const auto started = Clock::now();
    const json body = parse_request(request);
    require_fields(body, {"state", "questions"}, "Unsupported D3 request field");
    const json state = bounded_state(body);
    if (!body.contains("questions") || !body.at("questions").is_object()) throw std::runtime_error("Invalid D3 questions");
    const auto &asked = body.at("questions");
    if (asked.empty() || asked.size() > kMaxQuestions) throw std::runtime_error("Ask 1 to 16 D3 questions");

    // Conditions are Hearth's, not the model's: strip them before upstream parsing.
    struct Item { std::string id; bool conditional = false; When when; bool resolved = false; };
    std::vector<Item> items;
    json stripped = json::object();
    for (const auto &[id, question] : asked.items()) {
        check_question(id, question);
        Item item;
        item.id = id;
        json copy = json::object();
        for (const auto &[key, value] : question.items()) {
            if (key == "when") { item.conditional = true; item.when = parse_when(value); }
            else copy[key] = value;
        }
        stripped[id] = copy;
        items.push_back(std::move(item));
    }
    json upstream = json::object();
    upstream["state"] = state;
    upstream["questions"] = stripped;
    const auto questions = impl_->decision.parse_questions(upstream);
    if (questions.size() != items.size()) throw std::runtime_error("Invalid D3 questions");

    const auto files = impl_->use_image(image, image_size);
    mtmd_context *vision = files.empty() ? nullptr : impl_->vision.get();
    json answers = json::object();
    json skipped = json::array();
    std::set<std::string> skipped_ids;
    size_t resolved = 0;
    for (bool progress = true; progress && resolved < items.size();) {
        progress = false;
        for (size_t i = 0; i < items.size(); ++i) {
            auto &item = items[i];
            if (item.resolved) continue;
            bool run = true;
            if (item.conditional) {
                if (answers.contains(item.when.question)) run = satisfied(answers.at(item.when.question), item.when);
                else if (skipped_ids.count(item.when.question)) run = false;
                else continue; // its condition is not answered yet
            }
            if (run) {
                answers[item.id] = impl_->evaluate(state, questions, questions[i], files, vision, nullptr);
            } else {
                skipped.push_back(item.id);
                skipped_ids.insert(item.id);
            }
            item.resolved = true;
            ++resolved;
            progress = true;
        }
    }
    if (resolved != items.size()) throw std::runtime_error("D3 question conditions cannot be resolved");

    json response = impl_->timing("answer", started);
    response["answers"] = answers;
    response["skipped"] = skipped;
    return bounded_response(response);
}

std::string Session::plan(uint64_t request_id, const std::string &request,
                          const unsigned char *image, size_t image_size) {
    std::lock_guard<std::mutex> lock(impl_->run);
    Impl::Scope scope(*impl_, request_id);
    const auto started = Clock::now();
    const json body = parse_request(request);
    require_fields(body, {"instruction", "state", "groups", "tools", "maxSteps", "lookahead", "suggest", "shortlist", "also", "clauses", "balanced"},
        "Unsupported D3 plan field");
    const auto instruction = text_field(body, "instruction", 4096, "Invalid D3 instruction");
    json base = bounded_state(body);
    base["request"] = instruction;
    auto groups = parse_groups(body);
    const auto tools = parse_tools(body, groups);
    const bool grouped = !groups.empty();
    int max_steps = 4;
    if (body.contains("maxSteps")) {
        if (!body.at("maxSteps").is_number_integer()) throw std::runtime_error("Invalid D3 plan length");
        max_steps = body.at("maxSteps").get<int>();
        if (max_steps < 1 || max_steps > kMaxPlanSteps) throw std::runtime_error("A D3 plan has 1 to 8 steps");
    }
    double lookahead = 0.2;
    if (body.contains("lookahead")) {
        if (!body.at("lookahead").is_number()) throw std::runtime_error("Invalid D3 plan lookahead");
        lookahead = body.at("lookahead").get<double>();
        if (!(lookahead > 0.0 && lookahead <= 1.0)) throw std::runtime_error("Invalid D3 plan lookahead");
    }
    // An edit that loses to "stop" but still gets this much probability is returned as a
    // suggestion. 1 turns suggestions off.
    double suggest = 0.15;
    if (body.contains("suggest")) {
        if (!body.at("suggest").is_number()) throw std::runtime_error("Invalid D3 plan suggestion threshold");
        suggest = body.at("suggest").get<double>();
        if (!(suggest > 0.0 && suggest <= 1.0)) throw std::runtime_error("Invalid D3 plan suggestion threshold");
    }

    // Both defaults were measured, see docs/research/d3-agent-plans-2026-11-15.md.
    int shortlist = kShortlist;
    if (body.contains("shortlist")) {
        if (!body.at("shortlist").is_number_integer()) throw std::runtime_error("Invalid D3 plan shortlist");
        shortlist = body.at("shortlist").get<int>();
        if (shortlist < 0 || shortlist > static_cast<int>(kMaxTools)) throw std::runtime_error("Invalid D3 plan shortlist");
    }
    double also = kAlsoMin;
    if (body.contains("also")) {
        if (!body.at("also").is_number()) throw std::runtime_error("Invalid D3 plan runner-up threshold");
        also = body.at("also").get<double>();
        if (!(also > 0.0 && also <= 1.0)) throw std::runtime_error("Invalid D3 plan runner-up threshold");
    }

    // Ask each choice in both orders and average; see ask_balanced. A measurement knob.
    bool balanced = false;
    if (body.contains("balanced")) {
        if (!body.at("balanced").is_boolean()) throw std::runtime_error("Invalid D3 plan balance choice");
        balanced = body.at("balanced").get<bool>();
    }
    // Plan each part of the request on its own; see split_clauses.
    bool by_clause = false;
    if (body.contains("clauses")) {
        if (!body.at("clauses").is_boolean()) throw std::runtime_error("Invalid D3 plan clause choice");
        by_clause = body.at("clauses").get<bool>();
    }

    const auto files = impl_->use_image(image, image_size);
    mtmd_context *vision = files.empty() ? nullptr : impl_->vision.get();
    const std::vector<raw_buffer> no_files;
    json steps = json::array();
    json rounds = json::array();
    json planned = json::array();
    std::vector<bool> used(tools.size(), false);
    // Ungrouped tools all carry the empty group, so the same helpers serve both shapes.
    auto unused_in = [&](const std::string &group) {
        size_t count = 0;
        for (size_t i = 0; i < tools.size(); ++i)
            if (!used[i] && tools[i].group == group) ++count;
        return count;
    };
    auto group_open = [&](const std::string &id) {
        for (const auto &group : groups)
            if (group.id == id) return group.open && unused_in(id) > 0;
        return false;
    };
    auto anything_left = [&]() {
        if (!grouped) return unused_in("") > 0;
        for (const auto &group : groups)
            if (group.open && unused_in(group.id) > 0) return true;
        return false;
    };

    auto close_group = [&](const std::string &id) {
        for (auto &group : groups)
            if (group.id == id) group.open = false;
    };

    // Kinds the last router answer also rated highly. They are tried next without asking the
    // router again; each still has to win its own pick question against "none".
    std::vector<std::string> ahead;
    bool any_confident = false;
    size_t suggestions = 0;
    // Every pass costs time in proportion to its prompt, and on a phone that is seconds. The
    // first pick sees every tool; later picks see only the tools that pick rated highest.
    std::vector<bool> listed(tools.size(), true);
    bool first_pick = true;

    // The same tool may act in two places, but not twice in one place.
    std::set<std::string> placed;

    // Sets the tool's place and its amount or option, then records the step. False when the
    // plan already has this tool in this place.
    auto add_step = [&](const json &about, size_t index, double probability, bool confident,
                        const Span *span = nullptr, double seconds = -1.0, const std::string *unnumbered = nullptr,
                        const std::string &words = std::string()) {
        const Tool &tool = tools[index];
        json step = json::object();
        step["tool"] = tool.id;
        step["probability"] = probability;
        step["confident"] = confident;
        std::string summary = tool.description;
        json detail_state = about;
        std::string place_id;
        if (span) {
            // The request named a stretch of time; that is the place, and nothing is asked.
            json where = json::object();
            where["start"] = span->start;
            if (span->end >= 0.0) where["end"] = span->end;
            if (span->last >= 0.0) where["last"] = span->last;
            if (span->fraction) where["fraction"] = true;
            step["span"] = where;
            place_id = "span:" + where.dump();
            detail_state["where"] = std::string("this part of the video");
            summary += " (part of the video)";
        } else if (!tool.target_question.empty()) {
            // The place comes from the request's words alone: not from the picture, and
            // measured better without the chosen edit in view (25 of 26 against 22).
            json asked = about;
            if (unnumbered && seconds > 0.0) asked["request"] = *unnumbered;
            const json where = balanced ? impl_->ask_balanced(asked, "target", tool.target_question, tool.targets, no_files, nullptr)
                                        : impl_->ask(asked, "target", "choice", tool.target_question, tool.targets, no_files, nullptr);
            step["target"] = where;
            place_id = where.at("choice").get<std::string>();
            const auto place = tool.targets.at(place_id).get<std::string>();
            detail_state["where"] = place;
            summary += " (" + place + ")";
        }
        if (!placed.insert(tool.id + "@" + place_id + "@" + words).second) return false;
        if (!words.empty()) {
            step["text"] = words;
            summary += " \xE2\x80\x9C" + words + "\xE2\x80\x9D";
        }
        detail_state["edit"] = tool.description;
        if (!tool.parameter_type.empty() && tool.unit == "seconds" && seconds > 0.0) {
            json exact = json::object();
            exact["type"] = std::string("exact");
            exact["value"] = seconds;
            step["parameter"] = exact;
        } else if (!tool.parameter_type.empty()) {
            // Measured: with the edit's own description or the photo in view, "crop to a square"
            // chose the left half or a portrait shape; from the words alone it chose the square.
            // A choice is named in the request; an amount may depend on the photo, so it keeps both.
            json choice_state = detail_state;
            choice_state.erase("edit");
            const std::string named = tool.parameter_type == "choice"
                ? literal_option(choice_state.value("request", std::string()), tool.criteria) : std::string();
            json detail;
            if (!named.empty()) {
                json probabilities = json::object();
                for (const auto &[key, value] : tool.criteria.items()) { (void) value; probabilities[key] = key == named ? 1.0 : 0.0; }
                detail = json::object();
                detail["choice"] = named;
                detail["probabilities"] = probabilities;
                detail["confidence"] = 1.0;
                detail["named"] = true;
            } else {
                detail = tool.parameter_type != "choice"
                    ? impl_->ask(detail_state, "parameter", tool.parameter_type, tool.question, tool.criteria, files, vision)
                    : balanced ? impl_->ask_balanced(choice_state, "parameter", tool.question, tool.criteria, no_files, nullptr)
                               : impl_->ask(choice_state, "parameter", "choice", tool.question, tool.criteria, no_files, nullptr);
            }
            step["parameter"] = detail;
            if (tool.parameter_type == "choice") {
                summary += ": " + tool.criteria.at(detail.at("choice").get<std::string>()).get<std::string>();
            } else {
                const double score = detail.at("score").get<double>();
                const double last = static_cast<double>(tool.criteria.size() - 1);
                const auto level = static_cast<size_t>(std::lround(std::fmin(std::fmax(score, 0.0), last)));
                summary += ": " + tool.criteria.at(level).get<std::string>();
            }
        }
        steps.push_back(step);
        // Only an edit the plan will make is part of the state the next question sees.
        if (confident) planned.push_back(summary);
        // One of a family is enough: the others are different ways to do the same job. A tool
        // with places stays available for another place.
        for (size_t i = 0; i < tools.size(); ++i)
            if (tools[i].family == tool.family && tools[i].target_question.empty()) used[i] = true;
        return true;
    };

    // A decision model names the main edit of a request well and then stops, so a request
    // for several edits is planned part by part: one pick for each part, each a request
    // with one main edit. Measured on 14 timeline requests: 6 right as a whole, 14 by part.
    const auto clauses = by_clause && !grouped ? split_clauses(instruction) : std::vector<std::string>();
    bool any_span_tool = false;
    for (const auto &tool : tools) any_span_tool = any_span_tool || !tool.span.empty();
    json parts = json::array();
    double previous_end = -1.0;
    for (size_t c = 0; c < clauses.size() && steps.size() < static_cast<size_t>(max_steps) && impl_->passes < kMaxPlanPasses; ++c) {
        // A stretch of time is taken out of the words before the model reads them: "the first
        // 20 seconds" pulls it towards trimming, whatever the rest of the sentence asks for.
        Span span = any_span_tool ? find_span(clauses[c], previous_end) : Span();
        if (span.found) previous_end = span.last < 0.0 && !span.fraction ? span.end : -1.0;
        std::string unnumbered = clauses[c];
        const double seconds = span.found ? -1.0 : find_seconds(clauses[c], unnumbered);
        json part = json::object();
        part["text"] = clauses[c];
        json state = base;
        state["request"] = without_quoted(span.found ? span.text : clauses[c]);
        std::vector<size_t> offered;
        for (size_t i = 0; i < tools.size(); ++i) {
            if (used[i] || (tools[i].standalone && (clauses.size() > 1 || !steps.empty()))) continue;
            // "Cut this part" is the stretch tool's job, so tools marked "never" step aside. Every
            // other tool stays on offer, so that a wish this stretch cannot have is recognised
            // and reported instead of being bent into something else.
            if (span.found ? tools[i].span == "never" : tools[i].span == "only") continue;
            offered.push_back(i);
        }
        if (offered.empty()) { parts.push_back(part); continue; }
        json criteria = json::object();
        criteria["done"] = span.found ? kKeepSpan : kKeepPart;
        for (const size_t i : offered) criteria[tools[i].id] = tools[i].description;
        const json next = impl_->ask(state, "next", "choice", kPartEdit, criteria, files, vision);
        rounds.push_back(round_record("pick", "", next));
        const auto &probabilities = next.at("probabilities");
        size_t best = tools.size();
        double rating = -1.0;
        for (const size_t i : offered) {
            const double probability = probabilities.at(tools[i].id).get<double>();
            if (tools[i].standalone && probability < kStandaloneMin) continue;
            if (probability > rating) { rating = probability; best = i; }
        }
        // Quoted words are meant to be shown: when this part has some and the model is not sure of
        // another edit, the tool that writes words takes it.
        if (best == tools.size() || rating < probabilities.at("done").get<double>()) {
            if (!find_quoted(clauses[c]).text.empty()) {
                for (const size_t i : offered) if (tools[i].needs_text) { best = i; rating = probabilities.at(tools[i].id).get<double>(); break; }
                if (best != tools.size() && tools[best].needs_text) rating = std::max(rating, probabilities.at("done").get<double>());
            }
        }
        const bool confident = best != tools.size() && rating >= probabilities.at("done").get<double>();
        if (best == tools.size() || (!confident && (rating < suggest || suggestions == kMaxSuggestions))) {
            parts.push_back(part);
            continue;
        }
        part["tool"] = tools[best].id;
        // A title needs its words; they may sit in this part or, quoted, anywhere in the request.
        std::string words;
        if (tools[best].needs_text) {
            words = find_quoted(clauses[c]).text;
            if (words.empty()) words = find_quoted(instruction).text;
            if (words.empty()) {
                part["needsText"] = true;
                parts.push_back(part);
                continue;
            }
        }
        if (span.found && tools[best].span != "also" && tools[best].span != "only") {
            part["unsupported"] = true;
            parts.push_back(part);
            continue;
        }
        if (add_step(state, best, rating, confident, span.found ? &span : nullptr, seconds, &unnumbered, words)) {
            steps.back()["clause"] = c;
            if (confident) any_confident = true;
            else ++suggestions;
        }
        parts.push_back(part);
    }

    while (clauses.empty() && steps.size() < static_cast<size_t>(max_steps) && anything_left() && impl_->passes < kMaxPlanPasses) {
        // Edits already planned are part of the state, so a request for two changes is
        // answered in two rounds.
        json state = base;
        if (!planned.empty()) state["planned"] = planned;
        std::string kind;
        if (grouped) {
            if (!ahead.empty()) {
                kind = ahead.front();
                ahead.erase(ahead.begin());
                if (!group_open(kind)) continue;
            } else {
                json kinds = json::object();
                kinds["done"] = steps.empty() ? kKeep : kDone;
                for (const auto &group : groups)
                    if (group_open(group.id)) kinds[group.id] = group.description;
                const json route = impl_->ask(state, "kind", "choice", kNextKind, kinds, files, vision);
                rounds.push_back(round_record("route", "", route));
                kind = route.at("choice").get<std::string>();
                if (kind == "done") break;
                std::vector<std::pair<double, std::string>> others;
                for (const auto &group : groups) {
                    if (group.id == kind || !group_open(group.id)) continue;
                    const double probability = route.at("probabilities").at(group.id).get<double>();
                    if (probability >= lookahead) others.emplace_back(probability, group.id);
                }
                std::sort(others.begin(), others.end(),
                    [](const std::pair<double, std::string> &a, const std::pair<double, std::string> &b) { return a.first > b.first; });
                for (const auto &other : others) ahead.push_back(other.second);
            }
        }
        // A standalone tool is a whole request by itself, so it is only offered first.
        std::vector<size_t> offered;
        for (size_t i = 0; i < tools.size(); ++i)
            if (!used[i] && listed[i] && tools[i].group == kind && !(tools[i].standalone && !steps.empty())) offered.push_back(i);
        if (offered.empty()) {
            if (!grouped) break;
            close_group(kind);
            continue;
        }
        const char *stop = grouped ? "none" : "done";
        json criteria = json::object();
        criteria[stop] = grouped ? kNone : (steps.empty() ? kKeep : kDone);
        for (const size_t i : offered) criteria[tools[i].id] = tools[i].description;
        const json next = impl_->ask(state, "next", "choice", grouped ? kPickEdit : kNextEdit, criteria, files, vision);
        rounds.push_back(round_record("pick", kind, next));
        const auto &probabilities = next.at("probabilities");
        const double stop_probability = probabilities.at(stop).get<double>();
        // Best first. "Fix it automatically" attracts every vague request, so a standalone tool
        // counts only on a clear win.
        std::vector<std::pair<double, size_t>> rated;
        for (const size_t i : offered) {
            const double probability = probabilities.at(tools[i].id).get<double>();
            if (tools[i].standalone && probability < kStandaloneMin) continue;
            rated.emplace_back(probability, i);
        }
        std::sort(rated.begin(), rated.end(),
            [](const std::pair<double, size_t> &a, const std::pair<double, size_t> &b) { return a.first > b.first; });
        const bool was_first = first_pick;
        if (first_pick && !grouped && shortlist > 0) {
            std::fill(listed.begin(), listed.end(), false);
            size_t kept = 0;
            for (const auto &entry : rated) {
                if (tools[entry.second].standalone) continue;
                listed[entry.second] = true;
                if (++kept == static_cast<size_t>(shortlist)) break;
            }
        }
        first_pick = false;
        if (rated.empty() || rated.front().first < stop_probability) {
            // Measured with the real model: it names the main edit of a request reliably and
            // sets amounts well, but it stops early on a request with several edits. So the
            // edits it still rates in the answer where it chose to stop are returned as
            // suggestions for the person to switch on, without another question about them.
            for (const auto &entry : rated) {
                if (entry.first < suggest || suggestions == kMaxSuggestions ||
                    steps.size() == static_cast<size_t>(max_steps)) break;
                if (used[entry.second]) continue; // its family was suggested a moment ago
                if (add_step(base, entry.second, entry.first, false)) ++suggestions;
            }
            if (!grouped) break;
            close_group(kind);
            continue;
        }
        if (add_step(base, rated.front().second, rated.front().first, true)) any_confident = true;
        // A request for two edits splits the first answer between them. A runner-up it rates
        // this high, and above stopping, is taken at once instead of being asked about again.
        if (was_first && !grouped && !tools[rated.front().second].standalone) {
            for (size_t i = 1; i < rated.size() && steps.size() < static_cast<size_t>(max_steps); ++i) {
                const auto &entry = rated[i];
                if (entry.first < also || entry.first < stop_probability) break;
                if (used[entry.second] || tools[entry.second].standalone) continue;
                add_step(base, entry.second, entry.first, true);
            }
        }
    }

    json response = impl_->timing("plan", started);
    response["abstained"] = !any_confident;
    response["steps"] = steps;
    response["rounds"] = rounds;
    // Every part of the request and the tool it led to, so a part that led to nothing can be shown.
    if (!clauses.empty()) response["parts"] = parts;
    return bounded_response(response);
}

std::string Session::warm(uint64_t request_id, const unsigned char *image, size_t image_size) {
    std::lock_guard<std::mutex> lock(impl_->run);
    Impl::Scope scope(*impl_, request_id);
    const auto started = Clock::now();
    const auto files = impl_->use_image(image, image_size);
    mtmd_context *vision = files.empty() ? nullptr : impl_->vision.get();
    // A throwaway yes/no question. Its answer is discarded; the paged-in weights and the cached
    // image embeddings are what the next request reuses.
    impl_->ask(json::object(), "ready", "noul", "Is the editor ready?", json(), files, vision);
    json response = impl_->timing("warm", started);
    return bounded_response(response);
}

std::string Session::answer_video(uint64_t request_id, const std::string &request, const VideoInput &video) {
    std::lock_guard<std::mutex> lock(impl_->run);
    Impl::Scope scope(*impl_, request_id);
    const auto started = Clock::now();
    const json body = parse_request(request);
    require_fields(body, {"state", "questions"}, "Unsupported D3 request field");
    const json state = bounded_state(body);
    if (!body.contains("questions") || !body.at("questions").is_object() || body.at("questions").size() != 1)
        throw std::runtime_error("Exactly one D3 video question is supported");
    for (const auto &[id, question] : body.at("questions").items()) {
        check_question(id, question);
        if (question.contains("when")) throw std::runtime_error("A D3 video question cannot be conditional");
    }
    json upstream = json::object();
    upstream["state"] = state;
    upstream["questions"] = body.at("questions");
    const auto questions = impl_->decision.parse_questions(upstream);
    if (questions.size() != 1) throw std::runtime_error("Exactly one D3 video question is supported");

    const uint64_t pixels = static_cast<uint64_t>(video.width) * video.height;
    if (video.width == 0 || video.height == 0 || video.width % 32 || video.height % 32 || pixels < 4096 || pixels > 200704)
        throw std::runtime_error("Invalid D3 video input");
    const size_t count = video.frames.size();
    if (count < 2 || count > 32 || count % 2 || video.source_indices.size() != count)
        throw std::runtime_error("Invalid D3 frame count");
    size_t total_bytes = 0;
    for (const auto &frame : video.frames) {
        if (frame.empty() || frame.size() > 2u * 1024 * 1024 || frame.size() > 16u * 1024 * 1024 - total_bytes)
            throw std::runtime_error("D3 frame byte limit exceeded");
        d3_validate_encoded_image(frame.data(), frame.size(), 1024, 200704, video.width, video.height);
        total_bytes += frame.size();
    }

    // The temporal path needs its own token bounds, so it does not share the resident projector.
    auto params = mtmd_context_params_default();
    const bool try_gpu_video = impl_->vision_on_gpu && !impl_->vision_gpu_fallback && impl_->active_gpu_dev != nullptr;
    params.use_gpu = try_gpu_video;
    params.device = try_gpu_video ? impl_->active_gpu_dev : nullptr;
    params.n_threads = impl_->vision_threads;
    params.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
    params.warmup = false;
    params.image_min_tokens = 4;
    params.image_max_tokens = 196;
    params.media_marker = get_media_marker();
    params.progress_callback = [](float, void *user) { return !static_cast<Impl *>(user)->aborted(); };
    params.progress_callback_user_data = impl_.get();
    MtmdPtr temporal(mtmd_init_from_file(impl_->projector_path.c_str(), impl_->model.get(), params));
    if ((!temporal || !mtmd_support_vision(temporal.get())) && try_gpu_video) {
        params.use_gpu = false;
        params.device = nullptr;
        temporal.reset(mtmd_init_from_file(impl_->projector_path.c_str(), impl_->model.get(), params));
    }
    if (!temporal || !mtmd_support_vision(temporal.get())) {
        impl_->check();
        throw std::runtime_error("Could not load the D3 image projector");
    }
    // The first frame only gives the pinned template its media position.
    std::vector<raw_buffer> files;
    files.push_back(video.frames.front());
    json answers = json::object();
    answers[questions[0].id] = impl_->evaluate(state, questions, questions[0], files, temporal.get(), &video);
    json response = impl_->timing("video", started);
    response["answers"] = answers;
    response["skipped"] = json::array();
    return bounded_response(response);
}

} // namespace hearth::d3
