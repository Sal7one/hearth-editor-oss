#include "hearth/text_translation.h"
#include "hearth/foundation_cpp.h"
#include "../legacy/common/json_utils.h"
#include "../legacy/marian/marian_engine.h"
#include <memory>
#include <new>
#include <stdexcept>
#include <string>

namespace {
using stt::JsonUtils;
using stt::JsonValue;
struct Instance {
    std::unique_ptr<stt::marian::MarianEngine> engine;
    std::string source_language;
    std::string target_language;
};
HearthStatus failure(HearthStatus status, HearthBytes* error, const std::string& message) {
    try { hearth::foundation::copy_bytes(error, message); }
    catch (...) { return HEARTH_OUT_OF_MEMORY; }
    return status;
}
std::string required(const JsonValue& root, const char* name) {
    std::string value;
    const auto* field = root.find(name);
    if (!field || !field->asString(value) || value.empty() || value.size() > 4096 ||
        value.find('\0') != std::string::npos)
        throw std::invalid_argument(std::string("Invalid Marian config field: ") + name);
    return value;
}
int number(const JsonValue& root, const char* name, int fallback, int minimum, int maximum) {
    const auto* field = root.find(name);
    if (!field) return fallback;
    int64_t value = 0;
    if (!field->asInt64(value) || value < minimum || value > maximum)
        throw std::invalid_argument(std::string("Invalid Marian config number: ") + name);
    return static_cast<int>(value);
}
HearthStatus create(const char* config, void** output, HearthBytes* error) {
    *output = nullptr;
    try {
        JsonValue root; std::string parse_error;
        if (!JsonUtils::parse(config, root, &parse_error) || !root.isObject())
            throw std::invalid_argument("Invalid Marian config JSON: " + parse_error);
        if (!JsonUtils::validateObjectKeys(root, {"modelDir", "sourceLanguage", "targetLanguage",
              "numThreads", "maxTokens", "deadlineMs"}, &parse_error))
            throw std::invalid_argument(parse_error);
        const auto dir = required(root, "modelDir");
        auto self = std::make_unique<Instance>();
        self->source_language = required(root, "sourceLanguage");
        self->target_language = required(root, "targetLanguage");
        if (self->source_language.size() > 32 || self->target_language.size() > 32)
            throw std::invalid_argument("Marian language tags exceed 32 bytes");
        const auto threads = number(root, "numThreads", 4, 1, 8);
        const auto max_tokens = number(root, "maxTokens", 128, 1, 128);
        const auto deadline = number(root, "deadlineMs", 20000, 1000, 60000);
        std::string engine_error;
        self->engine = stt::marian::MarianEngine::create(dir, threads, &engine_error,
                                                         max_tokens, deadline);
        if (!self->engine)
            return failure(HEARTH_ENGINE_ERROR, error,
                           engine_error.empty() ? "Marian engine creation failed" : engine_error);
        *output = self.release();
        return HEARTH_OK;
    } catch (const std::bad_alloc&) { return failure(HEARTH_OUT_OF_MEMORY, error, "Marian out of memory"); }
    catch (const std::invalid_argument& e) { return failure(HEARTH_INVALID_ARGUMENT, error, e.what()); }
    catch (const std::exception& e) { return failure(HEARTH_ENGINE_ERROR, error, e.what()); }
    catch (...) { return failure(HEARTH_INTERNAL_ERROR, error, "Unknown Marian creation error"); }
}
void destroy(void* instance) { delete static_cast<Instance*>(instance); }
HearthStatus translate(void* instance, const char* source, size_t source_size,
        const char* from, const char* to, HearthBytes* translated, HearthBytes* error) {
    auto& self = *static_cast<Instance*>(instance);
    if (self.source_language != from || self.target_language != to)
        return failure(HEARTH_UNAVAILABLE, error, "Marian model does not support the requested language direction");
    try {
        const auto result = self.engine->translate(std::string(source, source_size));
        if (!result.ok)
            return failure(HEARTH_ENGINE_ERROR, error,
                           result.error.empty() ? "Marian inference failed" : result.error);
        hearth::foundation::copy_bytes(translated, result.text);
        return HEARTH_OK;
    } catch (const std::bad_alloc&) { return failure(HEARTH_OUT_OF_MEMORY, error, "Marian out of memory"); }
    catch (const std::exception& e) { return failure(HEARTH_ENGINE_ERROR, error, e.what()); }
    catch (...) { return failure(HEARTH_INTERNAL_ERROR, error, "Unknown Marian inference error"); }
}
void interrupt(void* instance) { static_cast<Instance*>(instance)->engine->cancel(); }
const HearthTextPluginV1 plugin{HEARTH_TEXT_PLUGIN_ABI, sizeof(HearthTextPluginV1),
    "marian-onnx", "1", "{\"pairConfiguredAtCreate\":true,\"interruptInFlight\":true,\"runtime\":\"onnxruntime\"}",
    create, destroy, translate, interrupt};
}
extern "C" const HearthTextPluginV1* hearth_marian_text_v1() { return &plugin; }
