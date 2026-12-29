#include "hearth/asr.h"
#include "hearth/foundation_cpp.h"
#include "../compat/backend_abi.h"
#include "../legacy/common/json_utils.h"
#include <array>
#include <atomic>
#include <cmath>
#include <cstring>
#include <dlfcn.h>
#include <memory>
#include <mutex>
#include <new>
#include <stdexcept>
#include <string>
#include <unordered_map>

namespace {
using stt::JsonUtils;
using stt::JsonValue;
struct Runtime { void* library; const HearthSpeechBackend* api; };
struct Instance {
    std::shared_ptr<Runtime> runtime;
    void* session = nullptr;
    std::array<std::string, 6> fields;
    uint64_t segment = 1, revision = 0;
    std::atomic<bool> interrupted{false};
    ~Instance() { if (session) runtime->api->destroy(session); }
};
std::mutex load_mutex;
std::unordered_map<std::string, std::shared_ptr<Runtime>> cache;
std::string required(const JsonValue& root, const char* name) {
    std::string result;
    const auto* field = root.find(name);
    if (!field || !field->asString(result) || result.empty() || result.size() > 4096 ||
        result.find('\0') != std::string::npos)
        throw std::invalid_argument(std::string("Invalid legacy ASR field: ") + name);
    return result;
}
std::string optional(const JsonValue& root, const char* name) {
    const auto* field = root.find(name);
    if (!field) return {};
    std::string result;
    if (!field->asString(result) || result.size() > 4096 || result.find('\0') != std::string::npos)
        throw std::invalid_argument(std::string("Invalid legacy ASR field: ") + name);
    return result;
}
int integer(const JsonValue& root, const char* name, int fallback, int lo, int hi) {
    const auto* field = root.find(name);
    if (!field) return fallback;
    int64_t value = 0;
    if (!field->asInt64(value) || value < lo || value > hi)
        throw std::invalid_argument(std::string("Invalid legacy ASR number: ") + name);
    return static_cast<int>(value);
}
std::shared_ptr<Runtime> runtime_for(const std::string& path, const std::string& symbol,
                                     const std::string& id, const std::string& revision) {
    const std::string key = path + '\n' + symbol;
    std::lock_guard<std::mutex> lock(load_mutex);
    if (auto it = cache.find(key); it != cache.end()) {
        if (id != it->second->api->id || revision != it->second->api->revision)
            throw std::runtime_error("Legacy ASR identity/revision mismatch");
        return it->second;
    }
    void* library = dlopen(path.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!library) { const char* e = dlerror(); throw std::runtime_error(e ? e : "Legacy ASR dlopen failed"); }
    auto entry = reinterpret_cast<HearthSpeechEntry>(dlsym(library, symbol.c_str()));
    const auto* api = entry ? entry() : nullptr;
    if (!api || api->abi_version != HEARTH_SPEECH_ABI_VERSION ||
        api->size != sizeof(HearthSpeechBackend) || !api->id || !api->revision ||
        id != api->id || revision != api->revision || !api->create || !api->destroy ||
        !api->push || !api->next || !api->finish || !api->reset || !api->last_error) {
        dlclose(library); throw std::runtime_error("Legacy ASR ABI/identity/revision mismatch");
    }
    auto loaded = std::make_shared<Runtime>(Runtime{library, api});
    cache.emplace(key, loaded);
    return loaded;
}
HearthStatus error_from(Instance* self, int code, HearthBytes* error) {
    if (!code) return HEARTH_OK;
    const char* cause = self->runtime->api->last_error();
    try { hearth::foundation::copy_bytes(error, cause && *cause ? cause : "Legacy ASR backend failed"); }
    catch (...) { return HEARTH_OUT_OF_MEMORY; }
    return HEARTH_ENGINE_ERROR;
}
HearthStatus create(const char* json, void** out, HearthBytes* error) {
    *out = nullptr;
    try {
        JsonValue root; std::string parse_error;
        if (!JsonUtils::parse(json, root, &parse_error) || !root.isObject())
            throw std::invalid_argument("Invalid legacy ASR config: " + parse_error);
        if (!JsonUtils::validateObjectKeys(root, {"runtimePath", "entrySymbol", "backendId",
              "revision", "assets", "language", "numThreads", "rightContext",
              "maxUtteranceMs", "silenceMs", "silenceThresholdDb"}, &parse_error))
            throw std::invalid_argument(parse_error);
        const auto path = required(root, "runtimePath"), symbol = required(root, "entrySymbol");
        const auto id = required(root, "backendId"), revision = required(root, "revision");
        const auto* assets = root.find("assets");
        if (!assets || !assets->isObject() ||
            !JsonUtils::validateObjectKeys(*assets, {"model", "frontend", "encoder", "decoder", "tokenizer"}, &parse_error))
            throw std::invalid_argument("Invalid legacy ASR assets: " + parse_error);
        auto self = std::make_unique<Instance>();
        self->runtime = runtime_for(path, symbol, id, revision);
        const char* roles[] = {"model", "frontend", "encoder", "decoder", "tokenizer"};
        for (int i = 0; i < 5; ++i) self->fields[i] = optional(*assets, roles[i]);
        self->fields[5] = required(root, "language");
        double threshold = -45; const auto* db = root.find("silenceThresholdDb");
        if (db && (!db->asDouble(threshold) || !std::isfinite(threshold) ||
                   threshold < -100 || threshold > -10))
            throw std::invalid_argument("Invalid legacy ASR silenceThresholdDb");
        HearthSpeechConfig config{sizeof(HearthSpeechConfig), self->fields[0].c_str(),
            self->fields[1].c_str(), self->fields[2].c_str(), self->fields[3].c_str(),
            self->fields[4].c_str(), self->fields[5].c_str(),
            integer(root, "numThreads", 4, 1, 8), integer(root, "rightContext", 3, 0, 13),
            integer(root, "maxUtteranceMs", 4000, 1000, 15000),
            integer(root, "silenceMs", 600, 200, 2000), static_cast<float>(threshold)};
        const int status = self->runtime->api->create(&config, &self->session);
        if (status || !self->session) {
            if (status) return error_from(self.get(), status, error);
            hearth::foundation::copy_bytes(error, "Legacy ASR returned no session");
            return HEARTH_ENGINE_ERROR;
        }
        *out = self.release();
        return HEARTH_OK;
    } catch (const std::bad_alloc&) { return HEARTH_OUT_OF_MEMORY; }
    catch (const std::invalid_argument& e) {
        try { hearth::foundation::copy_bytes(error, e.what()); } catch (...) {}
        return HEARTH_INVALID_ARGUMENT;
    } catch (const std::exception& e) {
        try { hearth::foundation::copy_bytes(error, e.what()); } catch (...) {}
        return HEARTH_ENGINE_ERROR;
    }
}
void destroy(void* p) { delete static_cast<Instance*>(p); }
HearthStatus push(void* p, const float* samples, size_t count, HearthBytes* error) {
    auto* self = static_cast<Instance*>(p);
    if (self->interrupted) return HEARTH_CANCELLED;
    const int status = self->runtime->api->push(self->session, samples, count);
    return error_from(self, status, error);
}
HearthStatus next(void* p, HearthAsrRawEvent* out, int* available, HearthBytes* error) {
    auto* self = static_cast<Instance*>(p);
    HearthSpeechResult raw{}; raw.size = sizeof(raw);
    const int status = self->runtime->api->next(self->session, &raw, available);
    if (status) return error_from(self, status, error);
    if (!*available) return HEARTH_OK;
    if (raw.size != sizeof(raw) || !raw.text || !raw.language) {
        try { hearth::foundation::copy_bytes(error, "Legacy ASR returned invalid result"); } catch (...) {}
        return HEARTH_ENGINE_ERROR;
    }
    *out = HearthAsrRawEvent{sizeof(HearthAsrRawEvent), self->segment, ++self->revision,
        raw.text, strnlen(raw.text, 32769), raw.language, strnlen(raw.language, 129),
        raw.audio_end_samples, raw.is_final};
    if (raw.is_final) { ++self->segment; self->revision = 0; }
    return HEARTH_OK;
}
HearthStatus finish(void* p, HearthBytes* error) {
    auto* self = static_cast<Instance*>(p);
    return error_from(self, self->runtime->api->finish(self->session), error);
}
HearthStatus reset(void* p, HearthBytes* error) {
    auto* self = static_cast<Instance*>(p);
    const auto status = error_from(self, self->runtime->api->reset(self->session), error);
    if (status == HEARTH_OK) { self->segment = 1; self->revision = 0; self->interrupted = false; }
    return status;
}
void interrupt(void* p) { static_cast<Instance*>(p)->interrupted = true; }
const HearthAsrPluginV2 plugin{HEARTH_ASR_PLUGIN_ABI, sizeof(HearthAsrPluginV2),
    "legacy-asr-adapter", "1", "{\"capabilitiesKnown\":false,\"interruptInFlight\":false}",
    create, destroy, push, next, finish, reset, interrupt};
}
extern "C" const HearthAsrPluginV2* hearth_legacy_asr_v2() { return &plugin; }
