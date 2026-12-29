#ifndef STT_FFMPEG_PIPELINE_H
#define STT_FFMPEG_PIPELINE_H

#include <string>
#include <vector>
#include <cstdint>
#include <memory>
#include <functional>

namespace stt {

struct AudioFileInfo {
    int64_t durationMs = 0;
    int sampleRate = 0;
    int channels = 0;
    int bitrate = 0;
    std::string format;
};

// Existing static pipeline (Keep for small files / batch mode)
class FfmpegPipeline {
public:
    using ProgressCallback = std::function<bool(float)>;

    static bool isAvailable();
    
    // Full decode (loads entire file into memory) - KEEP FOR BATCH MODE
    static std::vector<int16_t> decodeFile(const std::string& filePath, int targetSampleRate = 16000);

    static int64_t getFileDuration(const std::string& filePath);
    static AudioFileInfo getFileInfo(const std::string& filePath);
    static std::string getLastError();
    
    // Audio extraction
    static bool extractAudio(
        const std::string& inputPath,
        const std::string& outputPath,
        const std::string& format,
        int bitrateKbps,
        const ProgressCallback& onProgress = {}
    );
    
    /**
     * Smart audio extraction - tries stream copy first, falls back to transcode.
     * 
     * This can be 10-50x faster than always transcoding.
     * 
     * Logic:
     * 1. If target format matches source AND no resample needed → stream copy
     * 2. Otherwise → decode + resample + encode
     * 
     * @param inputPath Input file path
     * @param outputPath Output file path
     * @param targetFormat Target format (mp3, wav, opus, etc.)
     * @param targetSampleRate Target sample rate (0 = keep original)
     * @param targetBitrateKbps Target bitrate (0 = default)
     * @return true on success
     */
    static bool extractAudioSmart(
        const std::string& inputPath,
        const std::string& outputPath,
        const std::string& targetFormat,
        int targetSampleRate = 0,
        int targetBitrateKbps = 0,
        const ProgressCallback& onProgress = {}
    );
    
    /**
     * Check if stream copy is possible for the given parameters.
     */
    static bool canStreamCopy(
        const std::string& inputPath,
        const std::string& targetFormat,
        int targetSampleRate = 0
    );
    
    // Encoder availability check
    static bool hasEncoder(const std::string& encoderName);
};

/**
 * High-performance stateful stream reader.
 * 
 * Improvements:
 * - Pre-allocated resample buffer (no per-frame allocations)
 * - Efficient leftover handling (swap instead of erase)
 * - Correct resampler flush calculation
 * - Better state machine for EOF handling
 */
class FfmpegStreamReader {
public:
    FfmpegStreamReader();
    ~FfmpegStreamReader();
    
    // Non-copyable
    FfmpegStreamReader(const FfmpegStreamReader&) = delete;
    FfmpegStreamReader& operator=(const FfmpegStreamReader&) = delete;
    
    // Movable
    FfmpegStreamReader(FfmpegStreamReader&&) noexcept;
    FfmpegStreamReader& operator=(FfmpegStreamReader&&) noexcept;

    /**
     * Open a file for streaming decode.
     * 
     * @param filePath Path to audio file
     * @param targetSampleRate Desired output sample rate (e.g., 16000)
     * @return true if file opened successfully
     */
    bool open(const std::string& filePath, int targetSampleRate = 16000);
    
    /**
     * Read decoded audio chunk.
     * 
     * @param maxSamples Maximum samples to return per call
     * @return PCM samples, empty vector on EOF or error
     */
    std::vector<int16_t> readChunk(int maxSamples);
    
    /**
     * Read directly into pre-allocated buffer (ZERO-COPY path).
     * 
     * @param buffer Destination buffer (must have space for maxSamples)
     * @param maxSamples Maximum samples to read
     * @return Number of samples actually read, 0 on EOF, -1 on error
     */
    int readChunkInto(int16_t* buffer, int maxSamples);
    
    /**
     * Close stream and release resources.
     */
    void close();
    
    /**
     * Check if stream reached end of file.
     */
    bool isEof() const;
    
    /**
     * Check if an error occurred.
     */
    bool hasError() const;
    
    /**
     * Get error message.
     */
    std::string getError() const;
    
    /**
     * Get current position in milliseconds.
     */
    int64_t getPositionMs() const;
    
    /**
     * Get total duration in milliseconds.
     */
    int64_t getDurationMs() const;

private:
    // Use void* to avoid namespace issues - cast in implementation
    void* formatCtx;
    void* codecCtx;
    void* swrCtx;
    void* frame;
    void* packet;
    
    int audioStreamIndex;
    int targetRate;
    std::string lastError;
    bool eofReached;
    bool decoderFlushed;
    bool resamplerFlushed;
    
    // Pre-allocated buffers (KEY OPTIMIZATION)
    std::vector<int16_t> resampleBuffer;  // Reused for resampling output
    std::vector<int16_t> leftoverBuffer;  // Samples that didn't fit in last readChunk
    size_t leftoverReadPos;               // Read position in leftover (avoids erase)
    
    int64_t durationMs;
    int64_t samplesRead;
    
    void setError(const std::string& msg);
    void processDecodedFrame(void* vFrame, int16_t* buffer, int maxSamples, int& written);
    
    // Efficient leftover management
    size_t drainLeftovers(int16_t* dest, size_t maxCount);
    void addToLeftovers(const int16_t* data, size_t count);
    bool hasLeftovers() const;
};

} // namespace stt

#endif // STT_FFMPEG_PIPELINE_H
