#include "../include/player_bridge_common.h"
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>

// Global variable definitions
std::ofstream g_logFile;
std::mutex g_logMutex;

JavaVM*   g_jvm            = nullptr;
jobject   g_listener       = nullptr;
jmethodID g_listenerMethod = nullptr;
static std::mutex g_listenerMutex;

void clearPlayerEventListener(JNIEnv* env) {
    std::lock_guard<std::mutex> lock(g_listenerMutex);
    if (g_listener) env->DeleteGlobalRef(g_listener);
    g_listener = nullptr;
    g_listenerMethod = nullptr;
}

mpv_handle* g_mpvHandle = nullptr;
std::mutex  g_mpvMutex;
bool        g_statsVisible = false;
static std::atomic<bool> g_hasFiredDismiss{false};
#ifndef _WIN32
std::atomic<uint64_t> g_mpvSyncGeneration{0};
std::atomic<bool> g_mpvSymbolsReady{false};
#endif

mpv_get_property_fn        g_mpv_get_property        = nullptr;
mpv_get_property_string_fn g_mpv_get_property_string = nullptr;
mpv_free_fn                g_mpv_free                = nullptr;
mpv_command_fn             g_mpv_command             = nullptr;
mpv_command_async_fn       g_mpv_command_async       = nullptr;
mpv_command_string_fn      g_mpv_command_string      = nullptr;
mpv_set_property_string_fn g_mpv_set_property_string = nullptr;

#ifdef _WIN32
extern UINT_PTR g_syncTimer;
extern HWND     g_messageHwnd;
#endif

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* reserved) {
    g_jvm = vm;
    return JNI_VERSION_1_6;
}

// JNI Event Dispatcher
void dispatchPlayerEvent(const std::wstring& message) {
    if (!g_jvm) return;

    JNIEnv* env = nullptr;
    jint getEnvStat = g_jvm->GetEnv((void**)&env, JNI_VERSION_1_6);
    
    if (getEnvStat == JNI_EDETACHED) {
        if (g_jvm->AttachCurrentThreadAsDaemon((void**)&env, nullptr) != JNI_OK) {
            return;
        }
    } else if (getEnvStat == JNI_EVERSION) {
        return;
    }

    jobject listener = nullptr;
    jmethodID method = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_listenerMutex);
        if (g_listener && g_listenerMethod) {
            listener = env->NewLocalRef(g_listener);
            method = g_listenerMethod;
        }
    }
    if (!listener) return;
    jstring jType = env->NewStringUTF("message");
    jstring jVal = env->NewString((const jchar*)message.data(), (jsize)message.length());
    env->CallVoidMethod(listener, method, jType, jVal);
    env->DeleteLocalRef(jType);
    env->DeleteLocalRef(jVal);
    env->DeleteLocalRef(listener);
}

static std::u16string utf8ToUtf16(const std::string& utf8) {
    std::u16string out;
    out.reserve(utf8.size());
    size_t i = 0;
    const size_t n = utf8.size();
    while (i < n) {
        uint32_t cp = 0;
        unsigned char c = (unsigned char)utf8[i];
        if (c < 0x80) {
            cp = c;
            i += 1;
        } else if ((c & 0xE0) == 0xC0 && i + 1 < n) {
            cp = ((c & 0x1F) << 6) | ((unsigned char)utf8[i + 1] & 0x3F);
            i += 2;
        } else if ((c & 0xF0) == 0xE0 && i + 2 < n) {
            cp = ((c & 0x0F) << 12) |
                 (((unsigned char)utf8[i + 1] & 0x3F) << 6) |
                 ((unsigned char)utf8[i + 2] & 0x3F);
            i += 3;
        } else if ((c & 0xF8) == 0xF0 && i + 3 < n) {
            cp = ((c & 0x07) << 18) |
                 (((unsigned char)utf8[i + 1] & 0x3F) << 12) |
                 (((unsigned char)utf8[i + 2] & 0x3F) << 6) |
                 ((unsigned char)utf8[i + 3] & 0x3F);
            i += 4;
        } else {
            cp = 0xFFFD;
            i += 1;
        }
        if (cp <= 0xFFFF) {
            out.push_back((char16_t)cp);
        } else {
            cp -= 0x10000;
            out.push_back((char16_t)(0xD800 + (cp >> 10)));
            out.push_back((char16_t)(0xDC00 + (cp & 0x3FF)));
        }
    }
    return out;
}

void dispatchPlayerEventUtf8(const std::string& message) {
    if (!g_jvm) return;

    JNIEnv* env = nullptr;
    jint getEnvStat = g_jvm->GetEnv((void**)&env, JNI_VERSION_1_6);
    if (getEnvStat == JNI_EDETACHED) {
        if (g_jvm->AttachCurrentThreadAsDaemon((void**)&env, nullptr) != JNI_OK) {
            return;
        }
    } else if (getEnvStat == JNI_EVERSION) {
        return;
    }

    jobject listener = nullptr;
    jmethodID method = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_listenerMutex);
        if (g_listener && g_listenerMethod) {
            listener = env->NewLocalRef(g_listener);
            method = g_listenerMethod;
        }
    }
    if (!listener) return;
    std::u16string u16 = utf8ToUtf16(message);
    jstring jType = env->NewStringUTF("message");
    jstring jVal = env->NewString((const jchar*)u16.data(), (jsize)u16.length());
    env->CallVoidMethod(listener, method, jType, jVal);
    env->DeleteLocalRef(jType);
    env->DeleteLocalRef(jVal);
    env->DeleteLocalRef(listener);
}

static std::string extractJsonStringField(const std::string& json, const std::string& key) {
    std::string needle = "\"" + key + "\":\"";
    auto pos = json.find(needle);
    if (pos == std::string::npos) return "";
    pos += needle.size();
    auto end = pos;
    while (end < json.size()) {
        if (json[end] == '\\' && end + 1 < json.size()) {
            end += 2;
            continue;
        }
        if (json[end] == '"') break;
        end++;
    }
    return (end < json.size()) ? json.substr(pos, end - pos) : "";
}

static std::string extractJsonScalarField(const std::string& json, const std::string& key) {
    std::string strVal = extractJsonStringField(json, key);
    if (!strVal.empty()) return strVal;
    std::string needle = "\"" + key + "\":";
    auto pos = json.find(needle);
    if (pos == std::string::npos) return "";
    pos += needle.size();
    while (pos < json.size() && (json[pos] == ' ' || json[pos] == '\t')) pos++;
    if (pos < json.size() && json[pos] == '"') {
        pos++;
        auto end = json.find('"', pos);
        return (end != std::string::npos) ? json.substr(pos, end - pos) : "";
    }
    auto end = pos;
    while (end < json.size() && ((json[end] >= '0' && json[end] <= '9') || json[end] == '.' || json[end] == '-')) {
        end++;
    }
    return json.substr(pos, end - pos);
}

static std::string escapeJsonString(const char* raw) {
    if (!raw) return "\"N/A\"";
    std::string r = "\"";
    for (const char* p = raw; *p; ++p) {
        unsigned char c = (unsigned char)*p;
        if (c == '"') r += "\\\"";
        else if (c == '\\') r += "\\\\";
        else if (c == '\n') r += "\\n";
        else if (c == '\r') r += "\\r";
        else if (c == '\t') r += "\\t";
        else if (c < 0x20) continue;
        else r.push_back((char)c);
    }
    r += "\"";
    return r;
}

bool handleCommonMpvWebMessage(
    const std::string& jsonUtf8,
    bool* outUiReady,
    const std::function<void()>& onUiReadyShow)
{
    std::string evType = extractJsonStringField(jsonUtf8, "type");
    std::string valUtf8 = extractJsonStringField(jsonUtf8, "value");
    bool handled = false;
    bool notifySeek = false;

#ifndef _WIN32
    // The Linux worker publishes the resolved function pointers as a group.
    if (g_mpvSymbolsReady.load()) {
#else
    if (g_mpv_command_string && g_mpv_set_property_string) {
#endif
        if (evType == "seekTo" || evType == "seekBy") {
            std::string sval = extractJsonScalarField(jsonUtf8, "value");
            if (!sval.empty()) {
                char* end = nullptr;
                double ms = std::strtod(sval.c_str(), &end);
                if (end != sval.c_str() && std::isfinite(ms)) {
                    double sec = ms / 1000.0;
                    char buf[64];
                    if (evType == "seekTo") {
                        std::snprintf(buf, sizeof(buf), "seek %.3f absolute", sec);
                        std::lock_guard<std::mutex> lk(g_mpvMutex);
                        if (g_mpvHandle) {
                            notifySeek = g_mpv_command_string(g_mpvHandle, buf) >= 0;
                            handled = true;
                        }
                    } else {
                        std::snprintf(buf, sizeof(buf), "seek %.3f relative", sec);
                        std::lock_guard<std::mutex> lk(g_mpvMutex);
                        if (g_mpvHandle) {
                            notifySeek = g_mpv_command_string(g_mpvHandle, buf) >= 0;
                            handled = true;
                        }
                    }
                }
            }
        } else if (evType == "togglePlay") {
            std::lock_guard<std::mutex> lk(g_mpvMutex);
            if (g_mpvHandle) {
                g_mpv_command_string(g_mpvHandle, "cycle pause");
                handled = true;
            }
        } else if (evType == "play") {
            std::lock_guard<std::mutex> lk(g_mpvMutex);
            if (g_mpvHandle) {
                g_mpv_set_property_string(g_mpvHandle, "pause", "no");
                handled = true;
            }
        } else if (evType == "pause") {
            std::lock_guard<std::mutex> lk(g_mpvMutex);
            if (g_mpvHandle) {
                g_mpv_set_property_string(g_mpvHandle, "pause", "yes");
                handled = true;
            }
        } else if (evType == "toggleMute") {
            std::lock_guard<std::mutex> lk(g_mpvMutex);
            if (g_mpvHandle) {
                g_mpv_command_string(g_mpvHandle, "cycle mute");
                handled = true;
            }
        } else if (evType == "setVolume") {
            std::string sval = extractJsonScalarField(jsonUtf8, "value");
            if (!sval.empty()) {
                char* end = nullptr;
                double vol = std::strtod(sval.c_str(), &end);
                if (end != sval.c_str() && std::isfinite(vol)) {
                    char buf[64];
                    std::snprintf(buf, sizeof(buf), "set volume %.1f", vol);
                    std::lock_guard<std::mutex> lk(g_mpvMutex);
                    if (g_mpvHandle) {
                        g_mpv_command_string(g_mpvHandle, buf);
                        handled = true;
                    }
                }
            }
        } else if (evType == "setSpeed") {
            std::string sval = extractJsonScalarField(jsonUtf8, "value");
            if (!sval.empty()) {
                char* end = nullptr;
                double spd = std::strtod(sval.c_str(), &end);
                if (end != sval.c_str() && std::isfinite(spd) && spd > 0.0 && spd <= 16.0) {
                    char buf[32];
                    std::snprintf(buf, sizeof(buf), "%.4f", spd);
                    std::lock_guard<std::mutex> lk(g_mpvMutex);
                    if (g_mpvHandle) {
                        g_mpv_set_property_string(g_mpvHandle, "speed", buf);
                        handled = true;
                    }
                }
            }
        } else if (evType == "setSubDelay") {
            std::string sval = extractJsonScalarField(jsonUtf8, "value");
            if (!sval.empty()) {
                char* end = nullptr;
                double delay = std::strtod(sval.c_str(), &end);
                if (end != sval.c_str() && std::isfinite(delay)) {
                    char buf[64];
                    std::snprintf(buf, sizeof(buf), "add sub-delay %.3f", delay);
                    std::lock_guard<std::mutex> lk(g_mpvMutex);
                    if (g_mpvHandle) {
                        g_mpv_command_string(g_mpvHandle, buf);
                        handled = true;
                    }
                }
            }
        } else if (evType == "cycleSubtitles") {
            std::lock_guard<std::mutex> lk(g_mpvMutex);
            if (g_mpvHandle) {
                g_mpv_command_string(g_mpvHandle, "cycle sub");
                handled = true;
            }
        } else if (evType == "toggleSubVisibility") {
            std::lock_guard<std::mutex> lk(g_mpvMutex);
            if (g_mpvHandle) {
                g_mpv_command_string(g_mpvHandle, "cycle sub-visibility");
                handled = true;
            }
        } else if (evType == "setSubtitleTrack") {
            {
                std::lock_guard<std::mutex> lk(g_mpvMutex);
                if (g_mpvHandle) {
                    const char* sidVal = (valUtf8.empty() || valUtf8 == "null" || valUtf8 == "-1") ? "no" : valUtf8.c_str();
                    g_mpv_set_property_string(g_mpvHandle, "sid", sidVal);
                    if (std::strcmp(sidVal, "no") != 0) {
                        g_mpv_set_property_string(g_mpvHandle, "sub-visibility", "yes");
                    }
                }
            }
            dispatchPlayerEventUtf8(jsonUtf8);
            handled = true;
        } else if (evType == "setAudioTrack") {
            {
                std::lock_guard<std::mutex> lk(g_mpvMutex);
                if (g_mpvHandle) {
                    g_mpv_set_property_string(g_mpvHandle, "aid", valUtf8.c_str());
                }
            }
            dispatchPlayerEventUtf8(jsonUtf8);
            handled = true;
        } else if (evType == "setVideoTrack") {
            {
                std::lock_guard<std::mutex> lk(g_mpvMutex);
                if (g_mpvHandle) {
                    g_mpv_set_property_string(g_mpvHandle, "vid", valUtf8.c_str());
                }
            }
            dispatchPlayerEventUtf8(jsonUtf8);
            handled = true;
        } else if (evType == "setAspect") {
            std::lock_guard<std::mutex> lk(g_mpvMutex);
            if (g_mpvHandle) {
                g_mpv_set_property_string(g_mpvHandle, "video-aspect-override", valUtf8.c_str());
                handled = true;
            }
        } else if (evType == "setMpvProperty") {
            auto colonPos = valUtf8.find(':');
            if (colonPos != std::string::npos) {
                std::string pName = valUtf8.substr(0, colonPos);
                std::string pVal = valUtf8.substr(colonPos + 1);
                std::lock_guard<std::mutex> lk(g_mpvMutex);
                if (g_mpvHandle) {
                    g_mpv_set_property_string(g_mpvHandle, pName.c_str(), pVal.c_str());
                    handled = true;
                }
            }
        } else if (evType == "exitPlayer") {
            dispatchPlayerEventUtf8(jsonUtf8);
            handled = true;
        }
    }

    if (evType == "toggleStats") {
        g_statsVisible = !g_statsVisible;
        handled = true;
    }

    if (evType == "ui_ready") {
        if (outUiReady) *outUiReady = true;
        if (onUiReadyShow) onUiReadyShow();
    }

    if (!handled || notifySeek) {
        dispatchPlayerEventUtf8(jsonUtf8);
    }
    return handled;
}

std::string buildMpvSyncPayloadsLocked(
    bool* outShouldDismissProbing,
    std::string* outStatsJson)
{
    if (outShouldDismissProbing) *outShouldDismissProbing = false;
    if (outStatsJson) outStatsJson->clear();

    if (!g_mpvHandle || !g_mpv_get_property) return "";

    double duration = 0.0;
    g_mpv_get_property(g_mpvHandle, "duration", MPV_FORMAT_DOUBLE, &duration);
    double position = 0.0;
    const bool positionAvailable = g_mpv_get_property(g_mpvHandle, "time-pos", MPV_FORMAT_DOUBLE, &position) >= 0 &&
        std::isfinite(position);
    if (!std::isfinite(duration)) duration = 0.0;
    if (!positionAvailable) position = 0.0;
    int pauseFlag = 0;
    g_mpv_get_property(g_mpvHandle, "pause", MPV_FORMAT_FLAG, &pauseFlag);
    int coreIdle = 0;
    g_mpv_get_property(g_mpvHandle, "core-idle", MPV_FORMAT_FLAG, &coreIdle);
    int pausedForCache = 0;
    g_mpv_get_property(g_mpvHandle, "paused-for-cache", MPV_FORMAT_FLAG, &pausedForCache);
    int seeking = 0, eofReached = 0;
    g_mpv_get_property(g_mpvHandle, "seeking", MPV_FORMAT_FLAG, &seeking);
    g_mpv_get_property(g_mpvHandle, "eof-reached", MPV_FORMAT_FLAG, &eofReached);

    bool isBuffering = (pausedForCache != 0) || ((coreIdle != 0) && (pauseFlag == 0));

    double demuxerCache = 0.0;
    g_mpv_get_property(g_mpvHandle, "demuxer-cache-duration", MPV_FORMAT_DOUBLE, &demuxerCache);
    if (!std::isfinite(demuxerCache)) demuxerCache = 0.0;
    double bufferPos = position + demuxerCache;

    if (!g_hasFiredDismiss.load() && !isBuffering && !seeking && !eofReached &&
        (demuxerCache >= 3.0 || position > 0.5)) {
        g_hasFiredDismiss = true;
        if (outShouldDismissProbing) *outShouldDismissProbing = true;
    }

    std::string stateJson = "{\"type\":\"state_update\"";
    if (positionAvailable && !seeking && !eofReached) {
        stateJson += ",\"positionMs\":" + std::to_string((long long)(position * 1000)) +
            ",\"bufferMs\":" + std::to_string((long long)(bufferPos * 1000));
    }
    stateJson +=
        ",\"durationMs\":" + std::to_string((long long)(duration * 1000)) +
        ",\"isSeeking\":" + (seeking ? "true" : "false") +
        ",\"eofReached\":" + (eofReached ? "true" : "false") +
        ",\"isLoading\":" + (isBuffering ? "true" : "false") +
        ",\"isPlaying\":" + (pauseFlag ? "false" : "true") + "}";

    if (outStatsJson && g_mpv_get_property_string && g_mpv_free) {
        auto readStrFree = [&](const char* prop) -> std::string {
            char* v = g_mpv_get_property_string(g_mpvHandle, prop);
            if (!v) return "\"N/A\"";
            std::string escaped = escapeJsonString(v);
            g_mpv_free(v);
            return escaped;
        };

        double vbitrate = 0.0, abitrate = 0.0, vfps = 0.0, dispfps = 0.0, avsync = 0.0;
        int64_t vw = 0, vh = 0, drop = 0, vodrop = 0, asamprate = 0;
        g_mpv_get_property(g_mpvHandle, "width", MPV_FORMAT_INT64, &vw);
        g_mpv_get_property(g_mpvHandle, "height", MPV_FORMAT_INT64, &vh);
        g_mpv_get_property(g_mpvHandle, "video-bitrate", MPV_FORMAT_DOUBLE, &vbitrate);
        g_mpv_get_property(g_mpvHandle, "audio-bitrate", MPV_FORMAT_DOUBLE, &abitrate);
        g_mpv_get_property(g_mpvHandle, "estimated-vf-fps", MPV_FORMAT_DOUBLE, &vfps);
        g_mpv_get_property(g_mpvHandle, "display-fps", MPV_FORMAT_DOUBLE, &dispfps);
        g_mpv_get_property(g_mpvHandle, "avsync", MPV_FORMAT_DOUBLE, &avsync);
        g_mpv_get_property(g_mpvHandle, "drop-frame-count", MPV_FORMAT_INT64, &drop);
        g_mpv_get_property(g_mpvHandle, "vo-drop-frame-count", MPV_FORMAT_INT64, &vodrop);
        g_mpv_get_property(g_mpvHandle, "audio-params/samplerate", MPV_FORMAT_INT64, &asamprate);

        // Some libmpv properties are non-finite while idle or reconfiguring.
        // JavaScript requires valid numeric literals in the outgoing payload.
        auto finiteOrZero = [](double value) { return std::isfinite(value) ? value : 0.0; };

        *outStatsJson = "{\"type\":\"stats_update\""
            ",\"videoCodec\":" + readStrFree("video-codec") +
            ",\"audioCodec\":" + readStrFree("audio-codec") +
            ",\"width\":" + std::to_string(vw) +
            ",\"height\":" + std::to_string(vh) +
            ",\"videoBitrate\":" + std::to_string((long long)finiteOrZero(vbitrate)) +
            ",\"audioBitrate\":" + std::to_string((long long)finiteOrZero(abitrate)) +
            ",\"fps\":" + std::to_string(finiteOrZero(vfps)) +
            ",\"displayFps\":" + std::to_string(finiteOrZero(dispfps)) +
            ",\"avsync\":" + std::to_string(finiteOrZero(avsync)) +
            ",\"droppedFrames\":" + std::to_string(drop) +
            ",\"voDroppedFrames\":" + std::to_string(vodrop) +
            ",\"hwdec\":" + readStrFree("hwdec-current") +
            ",\"audioChannels\":" + readStrFree("audio-channels") +
            ",\"audioSampleRate\":" + std::to_string(asamprate) +
            ",\"videoFormat\":" + readStrFree("video-format") +
            ",\"colorMatrix\":" + readStrFree("video-params/colormatrix") +
            ",\"colorPrimaries\":" + readStrFree("video-params/primaries") +
            ",\"colorLevels\":" + readStrFree("video-params/colorlevels") +
            ",\"format\":" + readStrFree("file-format") +
            ",\"path\":" + readStrFree("path") + "}";
    }

    return stateJson;
}

extern "C" {

// setEventListener
JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_setEventListener(
    JNIEnv* env, jobject thiz, jobject listener)
{
    std::lock_guard<std::mutex> lock(g_listenerMutex);
    if (g_listener) { env->DeleteGlobalRef(g_listener); g_listener = nullptr; }
    g_listenerMethod = nullptr;
    if (listener) {
        g_listener = env->NewGlobalRef(listener);
        jclass clazz       = env->GetObjectClass(listener);
        g_listenerMethod   = env->GetMethodID(clazz, "onPlayerEvent",
                                              "(Ljava/lang/String;Ljava/lang/String;)V");
        env->DeleteLocalRef(clazz);
    }
}

// startMpvSync
JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_startMpvSync(
    JNIEnv* env, jobject thiz, jlong mpvPtr)
{
    {
        std::lock_guard<std::mutex> lock(g_mpvMutex);
        g_mpvHandle = (mpv_handle*)mpvPtr;
        g_hasFiredDismiss = false;
#ifndef _WIN32
        g_mpvSyncGeneration.fetch_add(1);
#endif
    }
#ifdef _WIN32
    postUiTask([]() {
        if (!g_syncTimer && g_messageHwnd) {
            g_syncTimer = SetTimer(g_messageHwnd, 0x4E51, 16, nullptr);
            LOG_TO_FILE("[NativeBridge] MPV native UI sync timer started");
        }
    });
#else
    onMpvSyncStarted();
#endif
}

// stopMpvSync
JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_stopMpvSync(
    JNIEnv* env, jobject thiz, jlong mpvPtr)
{
    {
        std::lock_guard<std::mutex> lock(g_mpvMutex);
        if (g_mpvHandle != reinterpret_cast<mpv_handle*>(mpvPtr)) return;
#ifndef _WIN32
        onMpvSyncWillStopLocked(g_mpvHandle);
        g_mpvSyncGeneration.fetch_add(1);
#endif
        g_mpvHandle = nullptr; // Null out immediately to prevent timer from using a destroyed handle
        g_hasFiredDismiss = false;
    }
#ifdef _WIN32
    postUiTask([]() {
        std::lock_guard<std::mutex> lock(g_mpvMutex);
        if (g_mpvHandle) return;
        if (g_syncTimer && g_messageHwnd) {
            KillTimer(g_messageHwnd, g_syncTimer);
            g_syncTimer = 0;
            LOG_TO_FILE("[NativeBridge] MPV native UI sync timer stopped");
        }
    });
#else
    onMpvSyncStopped();
#endif
}

} // extern "C"
