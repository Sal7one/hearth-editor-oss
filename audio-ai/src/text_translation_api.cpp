#include "hearth/text_translation.h"
#include "hearth/foundation_cpp.h"
#include "../legacy/common/json_utils.h"
#include "../legacy/common/utf8_utils.h"
#include <atomic>
#include <chrono>
#include <cstring>
#include <dlfcn.h>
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
struct Runtime { void* library; const HearthTextPluginV1* api; };
struct Session {
    std::shared_ptr<Runtime> runtime;
    void* instance = nullptr;
    std::mutex operations;
    explicit Session(std::shared_ptr<Runtime> r) : runtime(std::move(r)) {}
    ~Session() { if (instance) runtime->api->destroy(instance); }
};
std::mutex registry_mutex;
std::unordered_map<std::string, std::shared_ptr<Runtime>> runtimes;
std::unordered_map<uint64_t, std::shared_ptr<Session>> sessions;
std::atomic<uint64_t> next_handle{1};

HearthStatus fail(HearthStatus status, HearthBytes* error, const std::string& reason) {
    try { hearth::foundation::copy_bytes(error, reason); }
    catch (...) { return HEARTH_OUT_OF_MEMORY; }
    return status;
}
HearthStatus caught(HearthBytes* error) noexcept {
    try { throw; }
    catch (const std::bad_alloc&) { return fail(HEARTH_OUT_OF_MEMORY, error, "Native translation out of memory"); }
    catch (const std::invalid_argument& e) { return fail(HEARTH_INVALID_ARGUMENT, error, e.what()); }
    catch (const std::exception& e) { return fail(HEARTH_ENGINE_ERROR, error, e.what()); }
    catch (...) { return fail(HEARTH_INTERNAL_ERROR, error, "Unknown native translation error"); }
}
bool utf8(const std::string& value) {
    std::vector<uint16_t> ignored;
    return common_jni::text::utf8ToUtf16(value, ignored);
}
bool config_ok(const char* config) {
    if (!config || strnlen(config, JsonUtils::kMaxInputBytes + 1) > JsonUtils::kMaxInputBytes) return false;
    JsonValue parsed; std::string error;
    return JsonUtils::parse(config, parsed, &error) && parsed.isObject();
}
std::shared_ptr<Runtime> load(const char* path, const char* symbol) {
    if (!path || !*path || !symbol || !*symbol || strnlen(path, 4097) > 4096 ||
        strnlen(symbol, 129) > 128) throw std::invalid_argument("Invalid translation plugin path or entry symbol");
    const std::string key = std::string(path) + '\n' + symbol;
    std::lock_guard<std::mutex> lock(registry_mutex);
    if (auto it = runtimes.find(key); it != runtimes.end()) return it->second;
    void* library = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!library) { const char* e = dlerror(); throw std::runtime_error(e ? e : "Translation dlopen failed"); }
    auto entry = reinterpret_cast<HearthTextEntryV1>(dlsym(library, symbol));
    const auto* api = entry ? entry() : nullptr;
    if (!api || api->abi_version != HEARTH_TEXT_PLUGIN_ABI ||
        api->size < sizeof(HearthTextPluginV1) || !api->id || !*api->id ||
        !api->revision || !*api->revision || !api->capabilities_json ||
        !config_ok(api->capabilities_json) || !api->create || !api->destroy ||
        !api->translate || !api->interrupt) {
        dlclose(library);
        throw std::runtime_error("Translation plugin ABI or capabilities are invalid");
    }
    // Keep a valid runtime loaded for process lifetime: ORT/ggml threads and
    // thread-local destructors may outlive the last translation session.
    auto runtime = std::make_shared<Runtime>(Runtime{library, api});
    runtimes.emplace(key, runtime);
    return runtime;
}
std::shared_ptr<Session> lease(uint64_t handle) {
    std::lock_guard<std::mutex> lock(registry_mutex);
    if (auto it = sessions.find(handle); it != sessions.end()) return it->second;
    throw std::invalid_argument("Translation session handle is closed or unknown");
}
std::string reason(HearthBytes& error, const char* fallback) {
    std::string value = error.data ? std::string(reinterpret_cast<char*>(error.data), error.length) : fallback;
    hearth_bytes_release(&error);
    return value;
}
}

extern "C" HearthStatus hearth_text_describe(const char* path, const char* symbol,
        HearthBytes* descriptor, HearthBytes* error) {
    hearth::foundation::clear_bytes(descriptor); hearth::foundation::clear_bytes(error);
    if (!descriptor || !error) return fail(HEARTH_INVALID_ARGUMENT, error, "Translation describe requires outputs");
    try {
        const auto runtime = load(path, symbol);
        JsonValue caps; std::string parse_error;
        if (!JsonUtils::parse(runtime->api->capabilities_json, caps, &parse_error))
            throw std::runtime_error("Translation capabilities changed after load: " + parse_error);
        hearth::foundation::copy_bytes(descriptor, JsonUtils::stringify(JsonValue::object({
            {"id", runtime->api->id}, {"revision", runtime->api->revision},
            {"capabilities", std::move(caps)}})));
        return HEARTH_OK;
    } catch (...) { return caught(error); }
}

extern "C" HearthStatus hearth_text_open(const char* path, const char* symbol,
        const char* config, uint64_t* handle, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    if (handle) *handle = 0;
    if (!handle || !error || !config_ok(config))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Translation requires a strict object config and outputs");
    try {
        auto runtime = load(path, symbol);
        auto session = std::make_shared<Session>(runtime);
        HearthBytes plugin_error{};
        const auto status = runtime->api->create(config, &session->instance, &plugin_error);
        if (status != HEARTH_OK || !session->instance)
            return fail(status == HEARTH_OK ? HEARTH_ENGINE_ERROR : status, error,
                        reason(plugin_error, "Translation plugin did not create a session"));
        hearth_bytes_release(&plugin_error);
        const auto id = next_handle.fetch_add(1, std::memory_order_relaxed);
        if (!id) throw std::overflow_error("Translation handle space exhausted");
        { std::lock_guard<std::mutex> lock(registry_mutex); sessions.emplace(id, std::move(session)); }
        *handle = id;
        return HEARTH_OK;
    } catch (...) { return caught(error); }
}

extern "C" HearthStatus hearth_text_translate(uint64_t handle, const char* source,
        size_t source_size, const char* from, const char* to, uint64_t segment,
        uint64_t revision, HearthBytes* result, HearthBytes* error) {
    hearth::foundation::clear_bytes(result); hearth::foundation::clear_bytes(error);
    if (!result || !error || !source || source_size == 0 || source_size > 16384 ||
        !from || !to || !*to || strnlen(from, 33) > 32 || strnlen(to, 33) > 32 ||
        segment == 0 || revision == 0)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Invalid translation text, language or source revision");
    try {
        const std::string input(source, source_size);
        if (!utf8(input) || input.find('\0') != std::string::npos)
            return fail(HEARTH_INVALID_ARGUMENT, error, "Translation source is not valid UTF-8 text");
        auto session = lease(handle);
        std::lock_guard<std::mutex> lock(session->operations);
        HearthBytes translated{}, plugin_error{};
        const auto start = std::chrono::steady_clock::now();
        const auto status = session->runtime->api->translate(session->instance, source,
            source_size, from, to, &translated, &plugin_error);
        if (status != HEARTH_OK) {
            hearth_bytes_release(&translated);
            return fail(status, error, reason(plugin_error, "Translation plugin failed"));
        }
        hearth_bytes_release(&plugin_error);
        if (translated.length > 65536 || (translated.length && !translated.data)) {
            hearth_bytes_release(&translated);
            throw std::runtime_error("Translation plugin returned an invalid output buffer");
        }
        const std::string output = translated.data ?
            std::string(reinterpret_cast<char*>(translated.data), translated.length) : std::string();
        hearth_bytes_release(&translated);
        if (output.find_first_not_of(" \t\r\n") == std::string::npos ||
            !utf8(output) || output.find('\0') != std::string::npos)
            throw std::runtime_error("Translation plugin returned empty or invalid UTF-8 text");
        const auto elapsed = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - start).count();
        hearth::foundation::copy_bytes(result, JsonUtils::stringify(JsonValue::object({
            {"segmentId", segment}, {"sourceRevision", revision},
            {"translatedText", output}, {"latencyMs", static_cast<int64_t>(elapsed)}})));
        return HEARTH_OK;
    } catch (...) { return caught(error); }
}

extern "C" HearthStatus hearth_text_interrupt(uint64_t handle) {
    try { auto session = lease(handle); session->runtime->api->interrupt(session->instance); return HEARTH_OK; }
    catch (...) { return HEARTH_INVALID_ARGUMENT; }
}
extern "C" HearthStatus hearth_text_close(uint64_t handle) {
    std::shared_ptr<Session> session;
    { std::lock_guard<std::mutex> lock(registry_mutex);
      const auto it = sessions.find(handle);
      if (it == sessions.end()) return HEARTH_INVALID_ARGUMENT;
      session = std::move(it->second); sessions.erase(it); }
    session->runtime->api->interrupt(session->instance);
    return HEARTH_OK;
}
