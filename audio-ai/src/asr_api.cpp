#include "hearth/asr.h"
#include "hearth/foundation_cpp.h"
#include "hearth/pcm.h"
#include "../legacy/common/json_utils.h"
#include "../legacy/common/utf8_utils.h"
#include <atomic>
#include <cmath>
#include <cstring>
#include <dlfcn.h>
#include <limits>
#include <memory>
#include <mutex>
#include <new>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <vector>

namespace {
using stt::JsonUtils;
using stt::JsonValue;
struct Runtime {
    void* library;
    const HearthAsrPluginV2* api;
};
struct Session {
    std::shared_ptr<Runtime> runtime;
    void* instance = nullptr;
    std::mutex operations;
    int64_t accepted = 0;
    uint64_t segment = 0, revision = 0;
    bool segment_final = false, finished = false;
    explicit Session(std::shared_ptr<Runtime> r) : runtime(std::move(r)) {}
    ~Session() { if (instance) runtime->api->destroy(instance); }
};
std::mutex registry_mutex;
std::unordered_map<std::string, std::shared_ptr<Runtime>> runtimes;
std::unordered_map<uint64_t, std::shared_ptr<Session>> sessions;
std::atomic<uint64_t> next_handle{1};

void copy(HearthBytes* out, const std::string& value) {
    hearth::foundation::copy_bytes(out, value);
}
HearthStatus fail(HearthStatus status, HearthBytes* error, const std::string& reason) {
    try { copy(error, reason); } catch (...) { return HEARTH_OUT_OF_MEMORY; }
    return status;
}
HearthStatus caught(HearthBytes* error) noexcept {
    try { throw; }
    catch (const std::bad_alloc&) { return fail(HEARTH_OUT_OF_MEMORY, error, "Native ASR out of memory"); }
    catch (const std::invalid_argument& e) { return fail(HEARTH_INVALID_ARGUMENT, error, e.what()); }
    catch (const std::exception& e) { return fail(HEARTH_ENGINE_ERROR, error, e.what()); }
    catch (...) { return fail(HEARTH_INTERNAL_ERROR, error, "Unknown native ASR error"); }
}
bool valid_json(const char* json) {
    if (!json || strnlen(json, JsonUtils::kMaxInputBytes + 1) > JsonUtils::kMaxInputBytes) return false;
    JsonValue value; std::string error;
    return JsonUtils::parse(json, value, &error) && value.isObject();
}
bool valid_utf8(const std::string& value) {
    std::vector<uint16_t> ignored;
    return common_jni::text::utf8ToUtf16(value, ignored);
}
std::shared_ptr<Runtime> load(const char* path, const char* symbol) {
    if (!path || !*path || !symbol || !*symbol || strnlen(path, 4097) > 4096 ||
        strnlen(symbol, 129) > 128) throw std::invalid_argument("Invalid ASR plugin path or entry symbol");
    const std::string key = std::string(path) + '\n' + symbol;
    std::lock_guard<std::mutex> lock(registry_mutex);
    if (auto it = runtimes.find(key); it != runtimes.end()) return it->second;
    void* library = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!library) { const char* e = dlerror(); throw std::runtime_error(e ? e : "ASR dlopen failed"); }
    auto entry = reinterpret_cast<HearthAsrEntryV2>(dlsym(library, symbol));
    const auto* api = entry ? entry() : nullptr;
    if (!api || api->abi_version != HEARTH_ASR_PLUGIN_ABI ||
        api->size < sizeof(HearthAsrPluginV2) || !api->id || !*api->id ||
        !api->revision || !*api->revision || !api->capabilities_json ||
        !valid_json(api->capabilities_json) || !api->create || !api->destroy ||
        !api->push || !api->next || !api->finish || !api->reset || !api->interrupt) {
        dlclose(library);
        throw std::runtime_error("ASR plugin ABI or capability descriptor is invalid");
    }
    // Successful plugins stay loaded for process lifetime. ORT/ggml plugins
    // can retain worker and thread-local state beyond the last session.
    auto runtime = std::make_shared<Runtime>(Runtime{library, api});
    runtimes.emplace(key, runtime);
    return runtime;
}
std::shared_ptr<Session> lease(uint64_t handle) {
    std::lock_guard<std::mutex> lock(registry_mutex);
    if (auto it = sessions.find(handle); it != sessions.end()) return it->second;
    throw std::invalid_argument("ASR session handle is closed or unknown");
}
std::string plugin_error(HearthBytes& error, const char* fallback) {
    std::string result = error.data ? std::string(reinterpret_cast<char*>(error.data), error.length) : fallback;
    hearth_bytes_release(&error);
    return result;
}
std::string drain(Session& session) {
    JsonValue::Array events;
    auto response = [&](bool may_have_more) {
        return JsonUtils::stringify(JsonValue::object({
            {"events", JsonValue::array(std::move(events))},
            {"acceptedSamples", session.accepted}, {"mayHaveMore", may_have_more}}));
    };
    for (int i = 0; i < 64; ++i) {
        HearthAsrRawEvent raw{}; raw.size = sizeof(raw);
        int available = 0; HearthBytes error{};
        const auto status = session.runtime->api->next(session.instance, &raw, &available, &error);
        if (status != HEARTH_OK) throw std::runtime_error(plugin_error(error, "ASR plugin next failed"));
        hearth_bytes_release(&error);
        if (!available) return response(false);
        if (raw.size != sizeof(raw) || !raw.text || !raw.source_language ||
            raw.text_size > 32768 || raw.source_language_size > 128 ||
            raw.segment_id == 0 || raw.revision == 0 ||
            raw.audio_end_samples < 0 ||
            (raw.audio_end_samples > session.accepted &&
             raw.audio_end_samples - session.accepted > 16000))
            throw std::runtime_error("ASR plugin returned an invalid event");
        const std::string text(raw.text, raw.text_size), language(raw.source_language, raw.source_language_size);
        if (!valid_utf8(text) || !valid_utf8(language)) throw std::runtime_error("ASR plugin returned invalid UTF-8");
        if (raw.segment_id < session.segment ||
            (raw.segment_id == session.segment && raw.revision <= session.revision)) continue;
        if (raw.segment_id == session.segment && session.segment_final)
            throw std::runtime_error("ASR plugin revised a finalized segment");
        session.segment = raw.segment_id;
        session.revision = raw.revision;
        session.segment_final = raw.is_final != 0;
        events.push_back(JsonValue::object({{"segmentId", raw.segment_id},
            {"revision", raw.revision}, {"text", text}, {"sourceLanguage", language},
            {"final", raw.is_final != 0}, {"audioEndSamples", raw.audio_end_samples}}));
    }
    return response(true);
}
}

extern "C" HearthStatus hearth_asr_open(const char* path, const char* symbol,
        const char* config, uint64_t* handle, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    if (handle) *handle = 0;
    if (!handle || !error || !valid_json(config))
        return fail(HEARTH_INVALID_ARGUMENT, error, "ASR requires a strict object config and outputs");
    try {
        auto runtime = load(path, symbol);
        auto session = std::make_shared<Session>(runtime);
        HearthBytes plugin_error_bytes{};
        const auto status = runtime->api->create(config, &session->instance, &plugin_error_bytes);
        if (status != HEARTH_OK || !session->instance) {
            const auto reason = plugin_error(plugin_error_bytes, "ASR plugin did not create a session");
            return fail(status == HEARTH_OK ? HEARTH_ENGINE_ERROR : status, error, reason);
        }
        hearth_bytes_release(&plugin_error_bytes);
        const uint64_t id = next_handle.fetch_add(1, std::memory_order_relaxed);
        if (!id) throw std::overflow_error("ASR handle space exhausted");
        { std::lock_guard<std::mutex> lock(registry_mutex); sessions.emplace(id, std::move(session)); }
        *handle = id;
        return HEARTH_OK;
    } catch (...) { return caught(error); }
}

extern "C" HearthStatus hearth_asr_describe(const char* path, const char* symbol,
        HearthBytes* descriptor, HearthBytes* error) {
    hearth::foundation::clear_bytes(descriptor); hearth::foundation::clear_bytes(error);
    if (!descriptor || !error) return fail(HEARTH_INVALID_ARGUMENT, error, "ASR describe requires outputs");
    try {
        const auto runtime = load(path, symbol);
        JsonValue caps; std::string parse_error;
        if (!JsonUtils::parse(runtime->api->capabilities_json, caps, &parse_error))
            throw std::runtime_error("ASR capability JSON changed after load: " + parse_error);
        copy(descriptor, JsonUtils::stringify(JsonValue::object({
            {"id", runtime->api->id}, {"revision", runtime->api->revision},
            {"capabilities", std::move(caps)}})));
        return HEARTH_OK;
    } catch (...) { return caught(error); }
}

extern "C" HearthStatus hearth_asr_push(uint64_t handle, const float* samples,
        size_t count, int64_t first_sample, HearthBytes* events, HearthBytes* error) {
    hearth::foundation::clear_bytes(events); hearth::foundation::clear_bytes(error);
    if (!events || !error || !samples || count == 0 || count > 16000)
        return fail(HEARTH_INVALID_ARGUMENT, error, "ASR push requires 1..16000 float samples and outputs");
    try {
        auto session = lease(handle);
        std::lock_guard<std::mutex> lock(session->operations);
        if (session->finished || first_sample != session->accepted ||
            session->accepted > std::numeric_limits<int64_t>::max() - static_cast<int64_t>(count))
            return fail(HEARTH_INVALID_ARGUMENT, error, "ASR audio is finished, discontinuous or overflowing");
        for (size_t i = 0; i < count; ++i)
            if (!std::isfinite(samples[i]) || std::abs(samples[i]) > 1.0f)
                return fail(HEARTH_INVALID_ARGUMENT, error, "ASR samples must be finite normalized float PCM");
        HearthBytes plugin_error_bytes{};
        const auto status = session->runtime->api->push(session->instance, samples, count, &plugin_error_bytes);
        if (status != HEARTH_OK)
            return fail(status, error, plugin_error(plugin_error_bytes, "ASR plugin push failed"));
        hearth_bytes_release(&plugin_error_bytes);
        session->accepted += static_cast<int64_t>(count);
        copy(events, drain(*session));
        return HEARTH_OK;
    } catch (...) { return caught(error); }
}

extern "C" HearthStatus hearth_asr_finish(uint64_t handle, HearthBytes* events, HearthBytes* error) {
    hearth::foundation::clear_bytes(events); hearth::foundation::clear_bytes(error);
    if (!events || !error) return fail(HEARTH_INVALID_ARGUMENT, error, "ASR finish requires outputs");
    try {
        auto session = lease(handle);
        std::lock_guard<std::mutex> lock(session->operations);
        if (session->finished) return fail(HEARTH_INVALID_ARGUMENT, error, "ASR session already finished");
        HearthBytes plugin_error_bytes{};
        const auto status = session->runtime->api->finish(session->instance, &plugin_error_bytes);
        if (status != HEARTH_OK)
            return fail(status, error, plugin_error(plugin_error_bytes, "ASR plugin finish failed"));
        hearth_bytes_release(&plugin_error_bytes);
        session->finished = true;
        copy(events, drain(*session));
        return HEARTH_OK;
    } catch (...) { return caught(error); }
}

extern "C" HearthStatus hearth_asr_push_pcm16(uint64_t handle, const int16_t* samples,
        size_t count, int64_t first_sample, HearthBytes* events, HearthBytes* error) {
    hearth::foundation::clear_bytes(events); hearth::foundation::clear_bytes(error);
    if (!events || !error || !samples || count == 0 || count > 16000)
        return fail(HEARTH_INVALID_ARGUMENT, error, "ASR PCM16 push requires 1..16000 samples and outputs");
    try {
        std::vector<float> converted(count);
        if (hearth_pcm16_to_f32(samples, count, converted.data(), converted.size()) != HEARTH_OK)
            return fail(HEARTH_INVALID_ARGUMENT, error, "ASR PCM16 buffer is invalid or overlapping");
        return hearth_asr_push(handle, converted.data(), converted.size(), first_sample, events, error);
    } catch (...) { return caught(error); }
}

extern "C" HearthStatus hearth_asr_poll(uint64_t handle, HearthBytes* events, HearthBytes* error) {
    hearth::foundation::clear_bytes(events); hearth::foundation::clear_bytes(error);
    if (!events || !error) return fail(HEARTH_INVALID_ARGUMENT, error, "ASR poll requires outputs");
    try {
        auto session = lease(handle);
        std::lock_guard<std::mutex> lock(session->operations);
        copy(events, drain(*session));
        return HEARTH_OK;
    } catch (...) { return caught(error); }
}

extern "C" HearthStatus hearth_asr_reset(uint64_t handle, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    if (!error) return HEARTH_INVALID_ARGUMENT;
    try {
        auto session = lease(handle);
        std::lock_guard<std::mutex> lock(session->operations);
        HearthBytes plugin_error_bytes{};
        const auto status = session->runtime->api->reset(session->instance, &plugin_error_bytes);
        if (status != HEARTH_OK)
            return fail(status, error, plugin_error(plugin_error_bytes, "ASR plugin reset failed"));
        hearth_bytes_release(&plugin_error_bytes);
        session->accepted = 0; session->segment = 0; session->revision = 0;
        session->segment_final = false; session->finished = false;
        return HEARTH_OK;
    } catch (...) { return caught(error); }
}
extern "C" HearthStatus hearth_asr_interrupt(uint64_t handle) {
    try { auto session = lease(handle); session->runtime->api->interrupt(session->instance); return HEARTH_OK; }
    catch (...) { return HEARTH_INVALID_ARGUMENT; }
}
extern "C" HearthStatus hearth_asr_close(uint64_t handle) {
    std::shared_ptr<Session> session;
    { std::lock_guard<std::mutex> lock(registry_mutex);
      const auto it = sessions.find(handle);
      if (it == sessions.end()) return HEARTH_INVALID_ARGUMENT;
      session = std::move(it->second); sessions.erase(it); }
    session->runtime->api->interrupt(session->instance);
    // A push/finish lease keeps the instance alive until that call returns.
    return HEARTH_OK;
}
