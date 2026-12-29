#include "hearth/asr.h"
#include <atomic>
#include <cstring>
#include <new>

namespace {
struct Instance {
    int64_t samples = 0;
    int emitted = 0;
    bool done = false, bad_utf8 = false, burst = false;
    std::atomic<bool> interrupted{false};
};
HearthStatus create(const char* config, void** output, HearthBytes*) {
    *output = new (std::nothrow) Instance();
    if (*output) static_cast<Instance*>(*output)->bad_utf8 =
        config && std::strstr(config, "badUtf8") != nullptr;
    if (*output) static_cast<Instance*>(*output)->burst =
        config && std::strstr(config, "burst") != nullptr;
    return *output ? HEARTH_OK : HEARTH_OUT_OF_MEMORY;
}
void destroy(void* p) { delete static_cast<Instance*>(p); }
HearthStatus push(void* p, const float*, size_t n, HearthBytes*) {
    auto& self = *static_cast<Instance*>(p);
    if (self.interrupted) return HEARTH_CANCELLED;
    self.samples += static_cast<int64_t>(n); return HEARTH_OK;
}
HearthStatus next(void* p, HearthAsrRawEvent* result, int* available, HearthBytes*) {
    auto& self = *static_cast<Instance*>(p);
    *available = self.emitted < (self.burst ? 70 : 2) && self.samples > 0 ? 1 : 0;
    if (*available) {
        ++self.emitted;
        const char* text = self.bad_utf8 ? "\xff" : "مرحبا";
        *result = HearthAsrRawEvent{sizeof(HearthAsrRawEvent),
            self.burst ? static_cast<uint64_t>(self.emitted) : 1, 1,
            text, self.bad_utf8 ? 1u : sizeof("مرحبا") - 1, "ar", 2, self.samples, 1};
    }
    return HEARTH_OK;
}
HearthStatus finish(void* p, HearthBytes*) { static_cast<Instance*>(p)->done = true; return HEARTH_OK; }
HearthStatus reset(void* p, HearthBytes*) {
    auto& self = *static_cast<Instance*>(p);
    self.samples = 0; self.emitted = 0; self.done = false; self.interrupted = false;
    return HEARTH_OK;
}
void interrupt(void* p) { static_cast<Instance*>(p)->interrupted = true; }
struct ExtendedPlugin {
    HearthAsrPluginV2 base;
    uint64_t reserved_for_future;
};
const ExtendedPlugin plugin{{HEARTH_ASR_PLUGIN_ABI, sizeof(ExtendedPlugin),
    "fixture.asr", "1", "{\"sampleRate\":16000,\"channels\":1,\"languages\":[\"ar\"],\"streaming\":\"windowed\"}",
    create, destroy, push, next, finish, reset, interrupt}, 0};
}
extern "C" const HearthAsrPluginV2* hearth_fixture_asr_v2() { return &plugin.base; }
