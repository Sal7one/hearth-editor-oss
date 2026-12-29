// session_v2_test.cpp — regression: a COMPLETING runJsonV2 job (with BOTH
// progress and cancel fds) must return DONE and must not deadlock in the
// session destructor. The historical bug: the cancel poller only exited on a
// cancel byte, so a normal completion deadlocked stop()/join() after the DONE
// line was already written (device: forever-RUNNING job; cancel 'fixed' it by
// freeing the poller).
#include <fcntl.h>
#include <unistd.h>

#include <iostream>
#include <string>
#include <thread>

#include "media/media_engine.h"

static int failures = 0;
static int equivalenceChecks = 0;

static void expectContains(const std::string& haystack, const std::string& needle, const char* what) {
    if (haystack.find(needle) == std::string::npos) {
        ++failures;
        std::cerr << "FAIL " << what << ": result missing [" << needle << "]: " << haystack << std::endl;
    }
}

int main(int argc, char** argv) {
    if (argc < 3) {
        std::cerr << "usage: session_v2_test input output" << std::endl;
        return 2;
    }
    int pfd[2]; if (pipe(pfd) != 0) { perror("pipe"); return 2; }
    int cfd[2]; if (pipe(cfd) != 0) { perror("pipe2"); return 2; }
    fcntl(pfd[0], F_SETFL, O_NONBLOCK);
    fcntl(cfd[0], F_SETFL, O_NONBLOCK);

    std::string q(1, char(34));
    std::string req =
        "{" + q + "inputs" + q + ":[" + q + argv[1] + q + "]," +
        q + "output" + q + ":" + q + argv[2] + q + "," +
        q + "ops" + q + ":[]" + "," +
        q + "format" + q + ":" + q + "mp4" + q + "," +
        q + "preview" + q + ":false," +
        q + "progress_fd" + q + ":" + std::to_string(pfd[1]) + "," +
        q + "cancel_fd" + q + ":" + std::to_string(cfd[0]) + "}";

    // Drain the pipe in a background thread so the engine never blocks on a
    // full progress pipe while we await its return.
    std::thread reader([&]() {
        char buf[1024];
        while (read(pfd[0], buf, sizeof(buf)) > 0) {}
    });

    const std::string result = hearth::media::runJsonV2(req);
    close(pfd[0]);
    reader.join();

    expectContains(result, "DONE", "status DONE");
    expectContains(result, argv[2], "output path");

    // Byte-compat matrix (Phase 6): runJsonV2 with NO fd/hw fields must
    // return EXACTLY what legacy runJson returns for the same request.
    {
        // Strip the two V2 fields from the request built above.
        const std::string legacyReq = req
            .replace(req.find(",\"progress_fd\":"), std::string(",\"progress_fd\":").size() + std::to_string(pfd[1]).size(), "")
            .replace(req.find(",\"cancel_fd\":"), std::string(",\"cancel_fd\":").size() + std::to_string(cfd[0]).size(), "");
        // NOTE: req was mutated by replace; rebuild cleanly instead:
        std::string clean =
            "{" + q + "inputs" + q + ":[" + q + argv[1] + q + "]," +
            q + "output" + q + ":" + q + argv[2] + q + "," +
            q + "ops" + q + ":[]" + "," +
            q + "format" + q + ":" + q + "mp4" + q + "," +
            q + "preview" + q + ":false}";
        const std::string legacy = hearth::media::runJson(clean);
        const std::string v2plain = hearth::media::runJsonV2(clean);
        ++equivalenceChecks;
        if (legacy != v2plain) {
            ++failures;
            std::cerr << "FAIL runJson == runJsonV2(no fds):\n  legacy: " << legacy
                      << "\n  v2:     " << v2plain << std::endl;
        }
        (void)legacyReq;
    }

    if (failures == 0) {
        std::cout << "session_v2_test: ALL PASS (completion did not deadlock; "
                  << equivalenceChecks << " equivalence check)" << std::endl;
        return 0;
    }
    std::cout << "session_v2_test: " << failures << " FAILURES" << std::endl;
    return 1;
}
