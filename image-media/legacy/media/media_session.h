#ifndef HEARTH_MEDIA_SESSION_H
#define HEARTH_MEDIA_SESSION_H

// Thin glue for ONE media job, composing the Tier A utils:
//   stt::CancelToken  — cooperative cancellation for every engine loop
//   stt::PipeProgress — JSON progress lines on a caller-owned pipe fd
//
// fd ownership rules (documented, enforced by construction):
// - The engine NEVER closes an fd it did not open. progress_fd is the
//   WRITE end and cancel_fd the READ end of pipes the Kotlin caller
//   created via ParcelFileDescriptor; the caller closes both ends.
// - The cancel poller only POLLs and reads at most one byte; it never
//   blocks the engine and stops as soon as the token fires.
// - With no fds (legacy runJson) the session is inert: no threads, no
//   writes — byte-compatible behavior.
//
// Engine wiring: runJsonV2 installs the session as the thread-local
// "current" session for the duration of the call. ProgressWriter routes
// update/done/error into the session pipe when one is active, and the
// runJsonImpl progress callback returns false once the token fires,
// which every decode/encode loop already treats as cooperative
// cancellation ("remux cancelled" / early-exit paths).

#include <atomic>
#include <cerrno>
#include <poll.h>
#include <thread>
#include <unistd.h>

#include "../common/cancel_token.h"
#include "../common/pipe_progress.h"

namespace hearth {
namespace media {

class MediaSession {
public:
    MediaSession(int progressFd, int cancelFd, bool hwEncode)
        : progressFd_(progressFd), cancelFd_(cancelFd), hwEncode_(hwEncode),
          pipe_(progressFd), token_() {}

    ~MediaSession() { stop(); }

    MediaSession(const MediaSession&) = delete;
    MediaSession& operator=(const MediaSession&) = delete;

    /** Start the cancel-fd poller. No-op without a cancel fd. */
    void start() {
        if (cancelFd_ < 0 || poller_.joinable()) return;
        poller_ = std::thread([this] { pollCancelFd(); });
    }

    void stop() {
        // The poller only exits on a cancel byte or a poll error; a job that
        // COMPLETES normally must not deadlock its own destructor. Set the
        // stop flag first — the poller wakes from its 25 ms poll timeout,
        // sees the flag, and exits; join then returns within one poll tick.
        pollerStop_.store(true, std::memory_order_release);
        if (poller_.joinable()) poller_.join();
    }

    bool hwEncode() const { return hwEncode_; }
    stt::CancelToken& token() { return token_; }
    stt::PipeProgress& pipe() { return pipe_; }

    bool cancelled() const { return token_.shouldStop(); }

    // ── thread-local current session (engine hooks read these) ─────────

    /** RAII installer: makes this session current on the calling thread. */
    class Current {
    public:
        explicit Current(MediaSession* session)
            : previous_(current_), restore_(session != nullptr) {
            current_ = session;
        }
        ~Current() {
            if (restore_) current_ = previous_;
        }
        Current(const Current&) = delete;
        Current& operator=(const Current&) = delete;

    private:
        MediaSession* previous_;
        bool restore_;
    };

    /** True when the current thread's session has been cancelled. */
    static bool currentCancelled() {
        const MediaSession* session = current_;
        return session != nullptr && session->cancelled();
    }

    /** True when the current thread's session requested hardware encode. */
    static bool currentHwEncode() {
        const MediaSession* session = current_;
        return session != nullptr && session->hwEncode_;
    }

    /** The current thread's progress pipe, or null for legacy calls. */
    static stt::PipeProgress* currentPipe() {
        return current_ != nullptr ? &current_->pipe_ : nullptr;
    }

private:
    void pollCancelFd() {
        struct pollfd pfd{};
        pfd.fd = cancelFd_;
        pfd.events = POLLIN;
        while (true) {
            if (pollerStop_.load(std::memory_order_acquire)) return;
            const int rc = ::poll(&pfd, 1, 25);
            if (rc > 0 && (pfd.revents & (POLLIN | POLLHUP | POLLERR)) != 0) {
                char byte = 0;
                (void)::read(cancelFd_, &byte, 1);  // drain the signal byte
                token_.request();
                return;
            }
            if (rc < 0 && errno != EINTR) return;
        }
    }

    int progressFd_;
    int cancelFd_;
    bool hwEncode_;
    std::atomic<bool> pollerStop_{false};
    stt::PipeProgress pipe_;
    stt::CancelToken token_;
    std::thread poller_;

    static thread_local MediaSession* current_;
};

}  // namespace media
}  // namespace hearth

inline thread_local hearth::media::MediaSession* hearth::media::MediaSession::current_ = nullptr;

#endif  // HEARTH_MEDIA_SESSION_H
