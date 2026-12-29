#pragma once

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <functional>
#include <utility>

namespace stt {

/**
 * Throttles a hot media loop into monotonic, bounded progress callbacks.
 *
 * The callback returns false to request cooperative cancellation. Repeated
 * polls are still delivered at a bounded cadence even when byte progress is
 * unavailable, so cancellation does not depend on a container exposing a
 * reliable duration or seekable input size.
 */
class ProgressReporter final {
public:
    using Callback = std::function<bool(float)>;

    explicit ProgressReporter(
        Callback callback = {},
        float minimumDelta = 0.0025F,
        std::size_t maximumSilentPolls = 32U
    ) : callback_(std::move(callback)),
        minimumDelta_(std::max(0.0F, minimumDelta)),
        maximumSilentPolls_(std::max<std::size_t>(1U, maximumSilentPolls)) {}

    bool start() { return deliver(0.0F); }

    bool poll(float progress) {
        if (!callback_) return true;

        ++silentPolls_;
        const float candidate = sanitize(progress);
        const bool advanced = candidate >= 1.0F || candidate - delivered_ >= minimumDelta_;
        if (!advanced && silentPolls_ < maximumSilentPolls_) return true;
        return deliver(candidate);
    }

    bool finish() { return deliver(1.0F); }

    float delivered() const noexcept { return delivered_; }

private:
    float sanitize(float progress) const noexcept {
        if (!std::isfinite(progress)) return delivered_;
        return std::max(delivered_, std::clamp(progress, 0.0F, 1.0F));
    }

    bool deliver(float progress) {
        const float candidate = sanitize(progress);
        delivered_ = candidate;
        silentPolls_ = 0U;
        if (!callback_) return true;
        // The pipeline's cleanup is not exception-safe (goto-based). A
        // throwing callback is treated as a cancellation request instead of
        // unwinding through native media state.
        try {
            return callback_(candidate);
        } catch (...) {
            return false;
        }
    }

    Callback callback_;
    float minimumDelta_;
    std::size_t maximumSilentPolls_;
    float delivered_ = 0.0F;
    std::size_t silentPolls_ = 0U;
};

} // namespace stt
