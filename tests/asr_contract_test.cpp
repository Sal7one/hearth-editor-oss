#include "hearth/asr.h"
#include <cstdio>
#include <cstdlib>
#define CHECK(expr) do { if (!(expr)) { std::fprintf(stderr, "CHECK failed: %s at %s:%d\n", #expr, __FILE__, __LINE__); std::abort(); } } while (0)
#include <cstring>
#include <string>

int main(int argc, char** argv) {
    CHECK(argc == 4);
    HearthBytes desc{}, error{}, events{};
    CHECK(hearth_asr_describe(argv[1], "hearth_fixture_asr_v2", &desc, &error) == HEARTH_OK);
    CHECK(std::string(reinterpret_cast<char*>(desc.data), desc.length).find("fixture.asr") != std::string::npos);
    hearth_bytes_release(&desc);
    uint64_t handle = 0;
    CHECK(hearth_asr_open(argv[1], "hearth_fixture_asr_v2", "{}", &handle, &error) == HEARTH_OK);
    CHECK(handle != 0);
    float samples[800]{};
    CHECK(hearth_asr_push(handle, samples, 0, 0, &events, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    samples[0] = 2.0f;
    CHECK(hearth_asr_push(handle, samples, 800, 0, &events, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    samples[0] = 0.0f;
    CHECK(hearth_asr_push(handle, samples, 800, 0, &events, &error) == HEARTH_OK);
    auto output = std::string(reinterpret_cast<char*>(events.data), events.length);
    // Native JSON escapes non-ASCII code points; Kotlin/JVM decoders recover
    // the original Arabic text without relying on locale-sensitive bytes.
    CHECK(output.find("\\u0645\\u0631\\u062d\\u0628\\u0627") != std::string::npos);
    CHECK(output.find("\"final\":true") != std::string::npos);
    CHECK(output.find("\"final\":true", output.find("\"final\":true") + 1) == std::string::npos);
    hearth_bytes_release(&events);
    CHECK(hearth_asr_push(handle, samples, 800, 0, &events, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(error.data && error.length);
    hearth_bytes_release(&error);
    CHECK(hearth_asr_finish(handle, &events, &error) == HEARTH_OK);
    CHECK(std::string(reinterpret_cast<char*>(events.data), events.length).find("\"events\":[]") != std::string::npos);
    hearth_bytes_release(&events);
    CHECK(hearth_asr_reset(handle, &error) == HEARTH_OK);
    int16_t pcm16[800]{};
    CHECK(hearth_asr_push_pcm16(handle, pcm16, 800, 0, &events, &error) == HEARTH_OK);
    CHECK(std::string(reinterpret_cast<char*>(events.data), events.length).find("\"final\":true") != std::string::npos);
    hearth_bytes_release(&events);
    CHECK(hearth_asr_close(handle) == HEARTH_OK);

    CHECK(hearth_asr_open(argv[1], "hearth_fixture_asr_v2", "{\"burst\":true}", &handle, &error) == HEARTH_OK);
    CHECK(hearth_asr_push(handle, samples, 800, 0, &events, &error) == HEARTH_OK);
    output.assign(reinterpret_cast<char*>(events.data), events.length);
    CHECK(output.find("\"mayHaveMore\":true") != std::string::npos);
    CHECK(output.find("\"segmentId\":64") != std::string::npos);
    CHECK(output.find("\"segmentId\":65") == std::string::npos);
    hearth_bytes_release(&events);
    CHECK(hearth_asr_poll(handle, &events, &error) == HEARTH_OK);
    output.assign(reinterpret_cast<char*>(events.data), events.length);
    CHECK(output.find("\"mayHaveMore\":false") != std::string::npos);
    CHECK(output.find("\"segmentId\":65") != std::string::npos);
    CHECK(output.find("\"segmentId\":70") != std::string::npos);
    hearth_bytes_release(&events);
    CHECK(hearth_asr_close(handle) == HEARTH_OK);
    CHECK(hearth_asr_close(handle) == HEARTH_INVALID_ARGUMENT);
    CHECK(hearth_asr_interrupt(handle) == HEARTH_INVALID_ARGUMENT);

    CHECK(hearth_asr_open(argv[1], "hearth_fixture_asr_v2", "{", &handle, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(error.data && error.length);
    hearth_bytes_release(&error);

    CHECK(hearth_asr_open(argv[1], "hearth_fixture_asr_v2", "{\"badUtf8\":true}", &handle, &error) == HEARTH_OK);
    CHECK(hearth_asr_push(handle, samples, 800, 0, &events, &error) == HEARTH_ENGINE_ERROR);
    CHECK(std::string(reinterpret_cast<char*>(error.data), error.length).find("invalid UTF-8") != std::string::npos);
    hearth_bytes_release(&error);
    CHECK(hearth_asr_close(handle) == HEARTH_OK);

    const std::string legacy_config = std::string("{\"runtimePath\":\"") + argv[3] +
        "\",\"entrySymbol\":\"hearth_fixture_v1\",\"backendId\":\"fixture.legacy\","
        "\"revision\":\"1\",\"assets\":{\"model\":\"fixture-model\"},\"language\":\"en\"}";
    CHECK(hearth_asr_open(argv[2], "hearth_legacy_asr_v2", legacy_config.c_str(), &handle, &error) == HEARTH_OK);
    CHECK(hearth_asr_push(handle, samples, 800, 0, &events, &error) == HEARTH_OK);
    CHECK(std::string(reinterpret_cast<char*>(events.data), events.length).find("legacy works") != std::string::npos);
    hearth_bytes_release(&events);
    CHECK(hearth_asr_close(handle) == HEARTH_OK);
}
