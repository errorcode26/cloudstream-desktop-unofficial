#pragma once

#include <jni.h>
#include <iostream>
#include <string>
#include <vector>
#include <functional>
#include <fstream>
#include <thread>
#include <mutex>
#include <atomic>
#include <condition_variable>
#include <unordered_map>

#ifdef _WIN32
#include <windows.h>
#include <dwmapi.h>
#include <initguid.h>
#include "WebView2.h"
#endif

// File logging macro for production debugging
extern std::ofstream g_logFile;
extern std::mutex g_logMutex;

#ifdef _WIN32
#define LOG_TO_FILE(msg) \
    do { \
        std::lock_guard<std::mutex> lock(g_logMutex); \
        if (!g_logFile.is_open()) { \
            char tempPath[MAX_PATH]; \
            GetTempPathA(MAX_PATH, tempPath); \
            std::string logPath = std::string(tempPath) + "cloudstream_native.log"; \
            g_logFile.open(logPath, std::ios::app); \
        } \
        g_logFile << msg << std::endl; \
        std::cout << msg << std::endl; \
    } while(0)
#else
#define LOG_TO_FILE(msg) \
    do { \
        std::lock_guard<std::mutex> lock(g_logMutex); \
        if (!g_logFile.is_open()) { \
            g_logFile.open("/tmp/cloudstream_native.log", std::ios::app); \
        } \
        g_logFile << msg << std::endl; \
        std::cout << msg << std::endl; \
    } while(0)
#endif

// MPV Type Definitions
#ifdef CS3_ENABLE_WAYLAND
#include <mpv/client.h>
#endif
extern "C" {
#ifndef CS3_ENABLE_WAYLAND
typedef struct mpv_handle mpv_handle;
typedef enum mpv_format {
    MPV_FORMAT_NONE             = 0,
    MPV_FORMAT_STRING           = 1,
    MPV_FORMAT_OSD_STRING       = 2,
    MPV_FORMAT_FLAG             = 3,
    MPV_FORMAT_INT64            = 4,
    MPV_FORMAT_DOUBLE           = 5,
    MPV_FORMAT_NODE             = 6,
    MPV_FORMAT_NODE_ARRAY       = 7,
    MPV_FORMAT_NODE_MAP         = 8,
    MPV_FORMAT_BYTE_ARRAY       = 9
} mpv_format;
#endif
typedef int  (*mpv_get_property_fn)(mpv_handle *ctx, const char *name, mpv_format format, void *data);
typedef char*(*mpv_get_property_string_fn)(mpv_handle *ctx, const char *name);
typedef void (*mpv_free_fn)(void *data);
typedef int  (*mpv_command_fn)(mpv_handle *ctx, const char **args);
typedef int  (*mpv_command_async_fn)(mpv_handle *ctx, uint64_t reply_userdata, const char **args);
typedef int  (*mpv_command_string_fn)(mpv_handle *ctx, const char *args);
typedef int  (*mpv_set_property_string_fn)(mpv_handle *ctx, const char *name, const char *data);
}

// Global JNI & Player State
extern JavaVM*   g_jvm;
extern jobject   g_listener;
extern jmethodID g_listenerMethod;

extern mpv_handle* g_mpvHandle;
extern std::mutex  g_mpvMutex;
extern bool        g_statsVisible;
#ifndef _WIN32
extern std::atomic<uint64_t> g_mpvSyncGeneration;
extern std::atomic<bool> g_mpvSymbolsReady;
#endif

// Function pointers for MPV
extern mpv_get_property_fn        g_mpv_get_property;
extern mpv_get_property_string_fn g_mpv_get_property_string;
extern mpv_free_fn                g_mpv_free;
extern mpv_command_fn             g_mpv_command;
extern mpv_command_async_fn       g_mpv_command_async;
extern mpv_command_string_fn      g_mpv_command_string;
extern mpv_set_property_string_fn g_mpv_set_property_string;

// Forward declarations
void dispatchPlayerEvent(const std::wstring& message);
void dispatchPlayerEventUtf8(const std::string& message);
bool handleCommonMpvWebMessage(
    const std::string& jsonUtf8,
    bool* outUiReady,
    const std::function<void()>& onUiReadyShow);
// Caller holds g_mpvMutex; a non-null stats output requests a stats sample.
std::string buildMpvSyncPayloadsLocked(
    bool* outShouldDismissProbing,
    std::string* outStatsJson);
void postUiTask(std::function<void()> task);
void processUiTasks();
#ifndef _WIN32
void onMpvSyncStarted();
void onMpvSyncWillStopLocked(mpv_handle* handle);
void onMpvSyncStopped();
#endif
