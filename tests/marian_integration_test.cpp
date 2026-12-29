#include "hearth/text_translation.h"
#include <cstdio>
#include <cstdlib>
#include <string>

#define CHECK(expr) do { if (!(expr)) { std::fprintf(stderr, "CHECK failed: %s at %s:%d\n", #expr, __FILE__, __LINE__); std::abort(); } } while (0)

int main(int argc, char** argv) {
    CHECK(argc == 6);
    const std::string config = std::string("{\"modelDir\":\"") + argv[2] +
        "\",\"sourceLanguage\":\"" + argv[3] +
        "\",\"targetLanguage\":\"" + argv[4] + "\","
        "\"numThreads\":2,\"maxTokens\":48,\"deadlineMs\":20000}";
    HearthBytes descriptor{}, result{}, error{};
    CHECK(hearth_text_describe(argv[1], "hearth_marian_text_v1", &descriptor, &error) == HEARTH_OK);
    CHECK(std::string(reinterpret_cast<char*>(descriptor.data), descriptor.length).find("marian-onnx") != std::string::npos);
    hearth_bytes_release(&descriptor);
    uint64_t handle = 0;
    CHECK(hearth_text_open(argv[1], "hearth_marian_text_v1",
        "{\"modelDir\":\"/missing-hearth-marian-model\",\"sourceLanguage\":\"ru\",\"targetLanguage\":\"en\"}",
        &handle, &error) == HEARTH_ENGINE_ERROR);
    CHECK(handle == 0);
    CHECK(error.data && error.length > 0);
    hearth_bytes_release(&error);
    const auto opened = hearth_text_open(argv[1], "hearth_marian_text_v1", config.c_str(), &handle, &error);
    if (opened != HEARTH_OK) std::fprintf(stderr, "Marian create: %.*s\n", static_cast<int>(error.length), error.data ? reinterpret_cast<const char*>(error.data) : "");
    CHECK(opened == HEARTH_OK);
    const std::string source = argv[5];
    const auto translated = hearth_text_translate(handle, source.data(), source.size(),
        argv[3], argv[4], 73, 2, &result, &error);
    if (translated != HEARTH_OK) std::fprintf(stderr, "Marian translate: %.*s\n", static_cast<int>(error.length), error.data ? reinterpret_cast<const char*>(error.data) : "");
    CHECK(translated == HEARTH_OK);
    const std::string response(reinterpret_cast<char*>(result.data), result.length);
    CHECK(response.find("\"sourceRevision\":2") != std::string::npos);
    CHECK(response.find("\"segmentId\":73") != std::string::npos);
    CHECK(response.find("translatedText") != std::string::npos);
    std::printf("Marian model response: %s\n", response.c_str());
    hearth_bytes_release(&result);
    CHECK(hearth_text_translate(handle, source.data(), source.size(),
        argv[3], "zz", 73, 3, &result, &error) == HEARTH_UNAVAILABLE);
    CHECK(std::string(reinterpret_cast<char*>(error.data), error.length).find("language direction") != std::string::npos);
    hearth_bytes_release(&error);
    CHECK(hearth_text_close(handle) == HEARTH_OK);
}
