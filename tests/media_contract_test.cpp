#include "hearth/media.h"
#include <cstdio>
#include <cstdlib>
#define CHECK(expr) do { if (!(expr)) { std::fprintf(stderr, "CHECK failed: %s at %s:%d\n", #expr, __FILE__, __LINE__); std::abort(); } } while (0)
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <string>
#include <dirent.h>
#include <unistd.h>

namespace {
int cancel_at_half(void*, double fraction) { return fraction < 0.5; }
}
int main() {
    char dir[] = "/tmp/hearth-media-contract-XXXXXX";
    CHECK(mkdtemp(dir));
    const std::string input = std::string(dir) + "/input.mp4";
    const std::string output = std::string(dir) + "/audio.m4a";
    const std::string edit_input = std::string(dir) + "/edit-input.mp4";
    const std::string edit_output = std::string(dir) + "/edit-output.mp4";
    const std::string command = "ffmpeg -hide_banner -loglevel error -y -f lavfi -i "
        "sine=frequency=440:sample_rate=44100 -t 2 -c:a aac -b:a 96k '" + input + "'";
    CHECK(std::system(command.c_str()) == 0);
    const std::string edit_command = "ffmpeg -hide_banner -loglevel error -y "
        "-f lavfi -i color=c=black:s=160x90:r=10 "
        "-f lavfi -i sine=frequency=440:sample_rate=44100 "
        "-t 1 -c:v mpeg4 -c:a aac '" + edit_input + "'";
    CHECK(std::system(edit_command.c_str()) == 0);
    HearthBytes result{}, error{};
    const std::string request = "{\"inputs\":[\"" + edit_input + "\"],\"output\":\"" +
        edit_output + "\",\"ops\":[],\"format\":\"mp4\",\"preview\":false}";
    CHECK(hearth_media_run(request.c_str(), &result, &error) == HEARTH_OK);
    CHECK(std::string(reinterpret_cast<char*>(result.data), result.length).find("\"status\":\"DONE\"") != std::string::npos);
    CHECK(std::ifstream(edit_output).good());
    hearth_bytes_release(&result);
    CHECK(hearth_media_probe(input.c_str(), &result, &error) == HEARTH_OK);
    CHECK(std::string(reinterpret_cast<char*>(result.data), result.length).find("\"ok\":true") != std::string::npos);
    hearth_bytes_release(&result);
    CHECK(hearth_media_extract_audio(input.c_str(), output.c_str(), "m4a", 0, 0,
        nullptr, nullptr, &error) == HEARTH_OK);
    CHECK(std::ifstream(output).good());
    CHECK(hearth_media_extract_audio(input.c_str(), output.c_str(), "m4a", 0, 0,
        cancel_at_half, nullptr, &error) == HEARTH_CANCELLED);
    hearth_bytes_release(&error);
    CHECK(std::ifstream(output).good());
    DIR* entries = opendir(dir);
    CHECK(entries != nullptr);
    while (auto* entry = readdir(entries))
        CHECK(std::string(entry->d_name).find(".hearth-part-") == std::string::npos);
    closedir(entries);
    CHECK(hearth_media_probe("/definitely/missing/hearth.mp4", &result, &error) == HEARTH_ENGINE_ERROR);
    CHECK(error.data && error.length);
    hearth_bytes_release(&error); hearth_bytes_release(&result);
    const std::string oversized(4097, 'x');
    CHECK(hearth_media_probe(oversized.c_str(), &result, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    CHECK(std::remove(output.c_str()) == 0);
    CHECK(std::remove(input.c_str()) == 0);
    CHECK(std::remove(edit_output.c_str()) == 0);
    CHECK(std::remove(edit_input.c_str()) == 0);
    CHECK(rmdir(dir) == 0);
}
