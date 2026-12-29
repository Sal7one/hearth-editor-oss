#ifndef STT_FILTER_GRAPH_BUILDER_H
#define STT_FILTER_GRAPH_BUILDER_H

// Typed filter-chain accumulation replacing compileOps' raw string
// concatenation. The numeric formatter and append semantics are copied
// VERBATIM from media_engine.cpp (fmtNum %.6g; comma-join skipping empty)
// so op builders produce byte-identical filter strings — enforced by
// tests/golden_filters_test.cpp against the engine's literals.

#include <cmath>
#include <cstdio>
#include <string>
#include <vector>

namespace stt::media {

inline int toEven(int v) { return v - (v % 2); }

inline std::string fmtNum(double v) {
    char buf[64];
    std::snprintf(buf, sizeof(buf), "%.6g", v);
    return std::string(buf);
}

inline void appendFilter(std::string& chain, const std::string& piece) {
    if (!chain.empty()) chain += ",";
    chain += piece;
}

/** Video+audio chain pair an op builder accumulates fragments into. */
struct FilterChainPair {
    std::string video;
    std::string audio;
    bool anyVideoFilter = false;
    bool anyAudioFilter = false;

    void addVideo(const std::string& piece) {
        appendFilter(video, piece);
        anyVideoFilter = true;
    }
    void addAudio(const std::string& piece) {
        appendFilter(audio, piece);
        anyAudioFilter = true;
    }
};

/** atempo only supports 0.5–2.0; chain filters for wider ranges. */
inline std::string atempoChain(double factor) {
    std::string out;
    double remaining = factor;
    while (remaining > 2.0 + 1e-9) {
        appendFilter(out, "atempo=2");
        remaining /= 2.0;
    }
    while (remaining < 0.5 - 1e-9) {
        appendFilter(out, "atempo=0.5");
        remaining *= 2.0;
    }
    if (remaining > 0) appendFilter(out, "atempo=" + fmtNum(remaining));
    return out;
}

/**
 * Compose a single-input filtergraph description around a finished chain:
 * buffersrc → chain → buffersink. Empty chain yields an empty string
 * (caller skips the graph entirely, same as the engine does today).
 */
inline std::string composeSimpleGraph(const std::string& chain,
                                      const std::string& args = "") {
    if (chain.empty()) return {};
    std::string graph = args.empty() ? "buffer" : ("buffer=" + args);
    return graph + "," + chain + ",buffersink";
}

} // namespace stt::media

#endif // STT_FILTER_GRAPH_BUILDER_H
