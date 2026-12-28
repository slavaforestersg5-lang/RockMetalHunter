#include <jni.h>
#include <lame.h>
#include <cstdio>
#include <cstdint>
#include <cstring>
#include <vector>

static uint16_t read_u16(const unsigned char* p) {
    return static_cast<uint16_t>(p[0] | (static_cast<uint16_t>(p[1]) << 8));
}
static uint32_t read_u32(const unsigned char* p) {
    return static_cast<uint32_t>(p[0]) |
           (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) |
           (static_cast<uint32_t>(p[3]) << 24);
}
static jstring result(JNIEnv* env, const char* message) {
    return env->NewStringUTF(message ? message : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_rockmetalhunter_LameMp3Encoder_nativeEncodeWav(
        JNIEnv* env, jclass, jstring inputPath, jstring outputPath, jint bitrateKbps) {
    const char* inPath = env->GetStringUTFChars(inputPath, nullptr);
    const char* outPath = env->GetStringUTFChars(outputPath, nullptr);
    if (!inPath || !outPath) {
        if (inPath) env->ReleaseStringUTFChars(inputPath, inPath);
        if (outPath) env->ReleaseStringUTFChars(outputPath, outPath);
        return result(env, "Не вдалося прочитати шлях до аудіофайлу.");
    }

    FILE* input = std::fopen(inPath, "rb");
    FILE* output = nullptr;
    lame_t lame = nullptr;
    const char* error = nullptr;
    unsigned char header[44] = {};
    if (!input) error = "Не вдалося відкрити WAV для MP3-кодування.";
    if (!error && std::fread(header, 1, sizeof(header), input) != sizeof(header))
        error = "WAV-файл має неповний заголовок.";
    if (!error && (std::memcmp(header, "RIFF", 4) != 0 ||
                   std::memcmp(header + 8, "WAVE", 4) != 0 ||
                   std::memcmp(header + 12, "fmt ", 4) != 0 ||
                   read_u32(header + 16) < 16 ||
                   read_u16(header + 20) != 1 ||
                   read_u16(header + 22) != 2 ||
                   read_u16(header + 34) != 16 ||
                   std::memcmp(header + 36, "data", 4) != 0))
        error = "Потрібен стерео WAV PCM 16-bit.";
    const uint32_t sampleRate = error ? 0 : read_u32(header + 24);
    const uint32_t dataBytes = error ? 0 : read_u32(header + 40);
    if (!error && ((sampleRate != 44100 && sampleRate != 48000) ||
                   dataBytes == 0 || (dataBytes % 4) != 0))
        error = "Непідтримуваний формат або частота WAV.";
    if (!error) {
        output = std::fopen(outPath, "wb");
        if (!output) error = "Не вдалося створити MP3-файл.";
    }

    if (!error) {
        lame = lame_init();
        if (!lame) error = "Не вдалося ініціалізувати LAME.";
    }
    if (!error) {
        lame_set_num_channels(lame, 2);
        lame_set_in_samplerate(lame, static_cast<int>(sampleRate));
        lame_set_out_samplerate(lame, static_cast<int>(sampleRate));
        lame_set_brate(lame, bitrateKbps);
        lame_set_mode(lame, JOINT_STEREO);
        lame_set_quality(lame, 2);
        lame_set_VBR(lame, vbr_off);
        if (lame_init_params(lame) < 0) error = "LAME відхилив параметри MP3.";
    }

    if (!error) {
        std::vector<short> pcm(1152 * 2);
        std::vector<unsigned char> mp3(1152 * 5 / 4 + 7200);
        uint32_t remaining = dataBytes;
        while (remaining > 0 && !error) {
            const size_t wanted = static_cast<size_t>(remaining < 1152u * 4u ? remaining : 1152u * 4u);
            const size_t got = std::fread(pcm.data(), 1, wanted, input);
            if (got != wanted || (got % 4) != 0) {
                error = "WAV пошкоджений або обірваний під час кодування.";
                break;
            }
            const int frames = static_cast<int>(got / 4);
            const int bytes = lame_encode_buffer_interleaved(
                lame, pcm.data(), frames, mp3.data(), static_cast<int>(mp3.size()));
            if (bytes < 0 || (bytes > 0 && std::fwrite(mp3.data(), 1, bytes, output) != static_cast<size_t>(bytes))) {
                error = "Помилка запису MP3-потоку.";
                break;
            }
            remaining -= static_cast<uint32_t>(got);
        }
        if (!error) {
            const int tail = lame_encode_flush(lame, mp3.data(), static_cast<int>(mp3.size()));
            if (tail < 0 || (tail > 0 && std::fwrite(mp3.data(), 1, tail, output) != static_cast<size_t>(tail)))
                error = "Не вдалося завершити MP3-кодування.";
        }
    }

    if (output) {
        if (std::fflush(output) != 0 && !error) error = "Не вдалося завершити запис MP3.";
        std::fclose(output);
    }
    if (input) std::fclose(input);
    if (lame) lame_close(lame);
    if (error) std::remove(outPath);
    env->ReleaseStringUTFChars(inputPath, inPath);
    env->ReleaseStringUTFChars(outputPath, outPath);
    return result(env, error);
}
