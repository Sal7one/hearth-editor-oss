#include "hearth/media.h"
#include "hearth/foundation_cpp.h"
#include "../legacy/media/media_engine.h"
#include "../legacy/ffmpeg/ffmpeg_pipeline.h"
#include "../legacy/common/json_utils.h"
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <cerrno>
#include <exception>
#include <new>
#include <stdexcept>
#include <string>
#include <unistd.h>

namespace {
bool bounded(const char* s, size_t limit) { return s && *s && strnlen(s, limit + 1) <= limit; }
void fail(HearthBytes* out, const std::string& message) {
    hearth::foundation::copy_bytes(out, message);
}
struct TempOutput {
    std::string path;
    bool committed = false;
    explicit TempOutput(const std::string& output) {
        const auto slash = output.find_last_of('/');
        const auto dot = output.find_last_of('.');
        const auto at = dot != std::string::npos && (slash == std::string::npos || dot > slash)
            ? dot : output.size();
        const auto suffix = output.size() - at;
        path = output.substr(0, at) + ".hearth-part-XXXXXX" + output.substr(at);
        const int fd = mkstemps(path.data(), static_cast<int>(suffix));
        if (fd < 0) throw std::runtime_error(std::string("Cannot create audio extraction staging file: ") +
                                             std::strerror(errno));
        if (close(fd) != 0) {
            const int cause = errno;
            std::remove(path.c_str());
            throw std::runtime_error(std::string("Cannot close audio extraction staging file: ") +
                                     std::strerror(cause));
        }
    }
    ~TempOutput() { if (!committed) std::remove(path.c_str()); }
};
HearthStatus exception_status(HearthBytes* error) noexcept {
    try { throw; }
    catch (const std::bad_alloc&) { try { fail(error, "Native media out of memory"); } catch (...) {} return HEARTH_OUT_OF_MEMORY; }
    catch (const std::invalid_argument& e) { try { fail(error, e.what()); } catch (...) {} return HEARTH_INVALID_ARGUMENT; }
    catch (const std::exception& e) { try { fail(error, e.what()); } catch (...) {} return HEARTH_ENGINE_ERROR; }
    catch (...) { try { fail(error, "Unknown native media error"); } catch (...) {} return HEARTH_INTERNAL_ERROR; }
}
}

extern "C" HearthStatus hearth_media_probe(const char* path, HearthBytes* result, HearthBytes* error) {
    hearth::foundation::clear_bytes(result);
    hearth::foundation::clear_bytes(error);
    if (!result || !error || !bounded(path, 4096)) {
        if (error) try { fail(error, "Media probe requires a non-empty path and outputs"); } catch (...) {}
        return HEARTH_INVALID_ARGUMENT;
    }
    try {
        const std::string json = hearth::media::probeJson(path);
        hearth::foundation::copy_bytes(result, json);
        stt::JsonValue parsed; std::string parse_error; bool ok = false;
        if (!stt::JsonUtils::parse(json, parsed, &parse_error) ||
            !parsed.find("ok") || !parsed.find("ok")->asBool(ok))
            throw std::runtime_error("Media probe returned invalid JSON: " + parse_error);
        if (ok) return HEARTH_OK;
        std::string cause;
        if (auto* field = parsed.find("error")) field->asString(cause);
        fail(error, cause.empty() ? json : cause);
        return HEARTH_ENGINE_ERROR;
    } catch (...) { return exception_status(error); }
}

extern "C" HearthStatus hearth_media_run(const char* request, HearthBytes* result, HearthBytes* error) {
    hearth::foundation::clear_bytes(result);
    hearth::foundation::clear_bytes(error);
    if (!result || !error || !bounded(request, stt::JsonUtils::kMaxInputBytes)) {
        if (error) try { fail(error, "Media run requires a request and outputs"); } catch (...) {}
        return HEARTH_INVALID_ARGUMENT;
    }
    try {
        const std::string json = hearth::media::runJsonV2(request);
        hearth::foundation::copy_bytes(result, json);
        stt::JsonValue parsed; std::string parse_error, status;
        if (!stt::JsonUtils::parse(json, parsed, &parse_error) ||
            !parsed.find("status") || !parsed.find("status")->asString(status))
            throw std::runtime_error("Media run returned invalid JSON: " + parse_error);
        if (status == "DONE") return HEARTH_OK;
        std::string cause;
        if (auto* field = parsed.find("message")) field->asString(cause);
        fail(error, cause.empty() ? json : cause);
        return status == "CANCELLED" ? HEARTH_CANCELLED : HEARTH_ENGINE_ERROR;
    } catch (...) { return exception_status(error); }
}

extern "C" HearthStatus hearth_media_extract_audio(const char* input, const char* output,
        const char* format, int rate, int bitrate, HearthProgressCallback progress,
        void* context, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    if (!error || !bounded(input, 4096) || !bounded(output, 4096) ||
        !bounded(format, 32) ||
        rate < 0 || bitrate < 0) {
        if (error) try { fail(error, "Invalid audio extraction arguments"); } catch (...) {}
        return HEARTH_INVALID_ARGUMENT;
    }
    try {
        TempOutput temp(output);
        bool cancelled = false;
        auto report = [&](float fraction) {
            if (!progress) return true;
            if (progress(context, fraction) != 0) return true;
            cancelled = true;
            return false;
        };
        if (!stt::FfmpegPipeline::extractAudioSmart(input, temp.path, format, rate, bitrate, report)) {
            const auto cause = stt::FfmpegPipeline::getLastError();
            fail(error, cause.empty() ? "FFmpeg audio extraction failed without an engine error" : cause);
            return cancelled ? HEARTH_CANCELLED : HEARTH_ENGINE_ERROR;
        }
        if (std::rename(temp.path.c_str(), output) != 0) {
            fail(error, "Audio extraction completed, but publishing output failed");
            return HEARTH_ENGINE_ERROR;
        }
        temp.committed = true;
        return HEARTH_OK;
    } catch (...) { return exception_status(error); }
}
