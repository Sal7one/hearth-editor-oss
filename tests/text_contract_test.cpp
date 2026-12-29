#include "hearth/text_translation.h"
#include <cstdio>
#include <cstdlib>
#include <string>

#define CHECK(expr) do { if (!(expr)) { std::fprintf(stderr, "CHECK failed: %s at %s:%d\n", #expr, __FILE__, __LINE__); std::abort(); } } while (0)

int main(int argc, char** argv) {
    CHECK(argc == 2);
    HearthBytes descriptor{}, output{}, error{};
    CHECK(hearth_text_describe(argv[1], "hearth_fixture_text_v1", &descriptor, &error) == HEARTH_OK);
    CHECK(std::string(reinterpret_cast<char*>(descriptor.data), descriptor.length).find("fixture.russian-arabic") != std::string::npos);
    hearth_bytes_release(&descriptor);
    uint64_t handle = 0;
    CHECK(hearth_text_open(argv[1], "hearth_fixture_text_v1", "{}", &handle, &error) == HEARTH_OK);
    CHECK(handle != 0);
    CHECK(hearth_text_translate(handle, "privet", 6, "ru", "ar", 42, 3, &output, &error) == HEARTH_OK);
    const std::string translated(reinterpret_cast<char*>(output.data), output.length);
    CHECK(translated.find("\"segmentId\":42") != std::string::npos);
    CHECK(translated.find("\"sourceRevision\":3") != std::string::npos);
    CHECK(translated.find("\\u0645\\u0631\\u062d\\u0628\\u0627") != std::string::npos);
    hearth_bytes_release(&output);
    CHECK(hearth_text_translate(handle, "privet", 6, "ru", "en", 42, 4, &output, &error) == HEARTH_UNAVAILABLE);
    CHECK(std::string(reinterpret_cast<char*>(error.data), error.length) == "Fixture only supports Russian to Arabic");
    hearth_bytes_release(&error);
    CHECK(hearth_text_translate(handle, "spaces", 6, "ru", "ar", 42, 5, &output, &error) == HEARTH_ENGINE_ERROR);
    CHECK(std::string(reinterpret_cast<char*>(error.data), error.length).find("empty or invalid") != std::string::npos);
    hearth_bytes_release(&error);
    CHECK(hearth_text_translate(handle, "\xff", 1, "ru", "ar", 42, 4, &output, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(error.data && error.length);
    hearth_bytes_release(&error);
    CHECK(hearth_text_close(handle) == HEARTH_OK);
    CHECK(hearth_text_close(handle) == HEARTH_INVALID_ARGUMENT);
}
