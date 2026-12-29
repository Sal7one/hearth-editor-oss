#include "hearth/pcm.h"
#include <cmath>
#include <cstdio>
#include <cstdlib>

#define CHECK(expr) do { if (!(expr)) { std::fprintf(stderr, "CHECK failed: %s at %s:%d\n", #expr, __FILE__, __LINE__); std::abort(); } } while (0)

int main() {
    const int16_t source[] = {-32768, -16384, 0, 16384, 32767};
    float output[5] = {9, 9, 9, 9, 9};
    CHECK(hearth_pcm16_to_f32(source, 5, output, 4) == HEARTH_INVALID_ARGUMENT);
    for (float value : output) CHECK(value == 9);
    CHECK(hearth_pcm16_to_f32(source, 5, output, 5) == HEARTH_OK);
    CHECK(output[0] == -1.0f);
    CHECK(output[1] == -0.5f);
    CHECK(output[2] == 0.0f);
    CHECK(output[3] == 0.5f);
    CHECK(std::abs(output[4] - 32767.0f / 32768.0f) < 1e-7f);
    CHECK(hearth_pcm16_to_f32(source, 0, nullptr, 0) == HEARTH_OK);
    CHECK(hearth_pcm16_to_f32(source, 5, reinterpret_cast<float*>(const_cast<int16_t*>(source)), 5)
          == HEARTH_INVALID_ARGUMENT);
}
