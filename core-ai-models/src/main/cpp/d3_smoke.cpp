// Command-line check for the D3 session: runs request files against a local model and prints
// each response. It links the same session code as the Android library.
//   d3_smoke <model.gguf> <projector.gguf> answer <request.json> [image.png|jpg]
//   d3_smoke <model.gguf> <projector.gguf> plan   <request.json> [image.png|jpg]
//   d3_smoke <model.gguf> <projector.gguf> plans  <image|-> <request.json>...
//   d3_smoke <model.gguf> <projector.gguf> warm   [image.png|jpg]
// "plans" keeps one session for every request, as the app does, so the later lines show what a
// loaded model and a cached image cost. HEARTH_D3_THREADS overrides the 4 worker threads.
#include "d3_session.h"

#include <cstdlib>
#include <fstream>
#include <iostream>
#include <iterator>
#include <stdexcept>
#include <string>

namespace {
std::string read_file(const char *path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) throw std::runtime_error(std::string("Cannot read ") + path);
    return std::string((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>());
}

int usage() {
    std::cerr << "usage: d3_smoke <model.gguf> <projector.gguf> answer|plan <request.json> [image]\n"
                 "       d3_smoke <model.gguf> <projector.gguf> plans <image|-> <request.json>...\n"
                 "       d3_smoke <model.gguf> <projector.gguf> warm [image]\n";
    return 2;
}

int threads() {
    const char *wanted = std::getenv("HEARTH_D3_THREADS");
    return wanted ? std::atoi(wanted) : 4;
}
} // namespace

int main(int argc, char **argv) {
    if (argc < 4) return usage();
    try {
        const std::string mode = argv[3];
        std::string request;
        std::string image;
        if (mode == "warm") {
            if (argc > 4) image = read_file(argv[4]);
        } else if (mode == "answer" || mode == "plan") {
            if (argc < 5) return usage();
            request = read_file(argv[4]);
            if (argc > 5) image = read_file(argv[5]);
        } else if (mode == "plans") {
            if (argc < 6) return usage();
            if (std::string(argv[4]) != "-") image = read_file(argv[4]);
        } else {
            return usage();
        }
        hearth::d3::Session session(argv[1], argv[2], threads());
        const auto *encoded = image.empty() ? nullptr : reinterpret_cast<const unsigned char *>(image.data());
        if (mode == "plans") {
            for (int i = 5; i < argc; ++i)
                std::cout << session.plan(static_cast<uint64_t>(i), read_file(argv[i]), encoded, image.size()) << std::endl;
            return 0;
        }
        std::string response;
        if (mode == "answer") response = session.answer(1, request, encoded, image.size());
        else if (mode == "plan") response = session.plan(1, request, encoded, image.size());
        else response = session.warm(1, encoded, image.size());
        std::cout << response << std::endl;
        return 0;
    } catch (const std::exception &e) {
        std::cerr << "d3_smoke: " << e.what() << std::endl;
        return 1;
    }
}
