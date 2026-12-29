#include "backend_abi.h"
#include <new>

namespace {
struct Instance { int64_t samples = 0; bool emitted = false; };
thread_local const char* last_error = "";
int create(const HearthSpeechConfig* config, void** output) {
    if (!config || !config->model || !*config->model) { last_error = "Missing model path"; return 1; }
    *output = new (std::nothrow) Instance();
    return *output ? 0 : 1;
}
void destroy(void* p) { delete static_cast<Instance*>(p); }
int push(void* p, const float*, size_t n) {
    static_cast<Instance*>(p)->samples += static_cast<int64_t>(n); return 0;
}
int next(void* p, HearthSpeechResult* out, int* available) {
    auto& self = *static_cast<Instance*>(p);
    *available = self.samples > 0 && !self.emitted;
    if (*available) { self.emitted = true; *out = HearthSpeechResult{sizeof(HearthSpeechResult),
        "legacy works", "en", 1, self.samples}; }
    return 0;
}
int finish(void*) { return 0; }
int reset(void* p) { *static_cast<Instance*>(p) = Instance{}; return 0; }
const char* error() { return last_error; }
const HearthSpeechBackend backend{HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend),
    "fixture.legacy", "1", create, destroy, push, next, finish, reset, error};
}
extern "C" const HearthSpeechBackend* hearth_fixture_v1() { return &backend; }
