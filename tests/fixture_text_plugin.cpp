#include "hearth/text_translation.h"
#include <cstdlib>
#include <cstring>
#include <new>

namespace {
struct Instance {};
void release(void*, uint8_t* bytes) { std::free(bytes); }
HearthStatus bytes(HearthBytes* output, const char* text) {
    const size_t length = std::strlen(text);
    auto* copy = static_cast<uint8_t*>(std::malloc(length + 1));
    if (!copy) return HEARTH_OUT_OF_MEMORY;
    std::memcpy(copy, text, length + 1);
    *output = HearthBytes{sizeof(HearthBytes), copy, length, release, nullptr};
    return HEARTH_OK;
}
HearthStatus create(const char*, void** output, HearthBytes*) {
    *output = new (std::nothrow) Instance();
    return *output ? HEARTH_OK : HEARTH_OUT_OF_MEMORY;
}
void destroy(void* instance) { delete static_cast<Instance*>(instance); }
HearthStatus translate(void*, const char* source, size_t size, const char* from,
                       const char* to, HearthBytes* output, HearthBytes* error) {
    if (std::strcmp(from, "ru") != 0 || std::strcmp(to, "ar") != 0) {
        bytes(error, "Fixture only supports Russian to Arabic");
        return HEARTH_UNAVAILABLE;
    }
    if (size == 6 && std::memcmp(source, "spaces", 6) == 0)
        return bytes(output, "  ");
    if (size != 6 || std::memcmp(source, "privet", 6) != 0) {
        bytes(error, "Fixture source text is unsupported");
        return HEARTH_ENGINE_ERROR;
    }
    return bytes(output, "مرحبا");
}
void interrupt(void*) {}
const HearthTextPluginV1 plugin{HEARTH_TEXT_PLUGIN_ABI, sizeof(HearthTextPluginV1),
    "fixture.russian-arabic", "1", "{\"sourceLanguages\":[\"ru\"],\"targetLanguages\":[\"ar\"],\"interruptInFlight\":false}",
    create, destroy, translate, interrupt};
}
extern "C" const HearthTextPluginV1* hearth_fixture_text_v1() { return &plugin; }
