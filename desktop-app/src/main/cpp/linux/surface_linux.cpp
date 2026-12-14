#include "../include/player_bridge_common.h"

#ifndef _WIN32
#include <X11/Xlib.h>
#include <X11/Xatom.h>
#include <X11/extensions/Xcomposite.h>
#include <cairo.h>
#include <dlfcn.h>
#include <gdk/gdkx.h>
#include <gtk/gtk.h>
#include <gtk/gtkx.h>
#include <webkit2/webkit2.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <clocale>
#include <cmath>
#include <condition_variable>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

std::atomic<bool> g_acceptUiTasks{false};
std::atomic<bool> g_shuttingDown{false};
void clearPlayerEventListener(JNIEnv* env);

namespace {

// Protected by g_fallbackMutex for Cairo painting before/without active libmpv VO.
std::mutex g_fallbackMutex;
uint64_t g_fallbackGen = 0;
cairo_surface_t* g_fallbackSurf = nullptr;

std::mutex g_gtkLifecycleMutex;
std::thread g_gtkThread;
GMainLoop* g_mainLoop = nullptr;
bool g_gtkBooted = false;
bool g_gtkInitOk = false;
std::string g_gtkInitDiagnostic;
std::condition_variable g_gtkBootCv;

std::mutex g_uiTaskMutex;
std::deque<std::function<void()>> g_uiTasks;

// Session state accessed strictly on GTK UI thread unless atomic or protected by mutexes below.
std::atomic<uint64_t> g_sessionGen{0};
std::atomic<bool> g_webviewReady{false};
std::atomic<bool> g_uiReady{false};
std::atomic<bool> g_overlayDirty{true};
std::atomic<bool> g_overlayActive{true};
std::atomic<bool> g_overlayCleared{false};
std::atomic<int> g_overlayFadeTicks{16};
std::atomic<int> g_snapStill{0};
std::atomic<int> g_snapSkip{0};
std::atomic<bool> g_snapshotInFlight{false};
std::atomic<int> g_snapWaitTicks{0};
std::atomic<uint64_t> g_lastOverlayUploadNs{0};
std::atomic<int> g_targetDisplayW{1280};
std::atomic<int> g_targetDisplayH{720};
std::atomic<bool> g_mpvSupportsOverlayScaling{true};

GCancellable* g_snapCancellable = nullptr;
std::vector<uint8_t> g_lastSurfCopy;
int g_lastSurfW = 0;
int g_lastSurfH = 0;
int g_lastSurfStride = 0;
std::string g_lastSyncStateJson;
std::string g_lastSyncStatsJson;

std::mutex g_pendingUrlMutex;
std::string g_pendingUrl;
std::deque<std::string> g_pendingJsCalls;

GtkWidget* g_videoPlug = nullptr;
GtkWidget* g_videoArea = nullptr;
GtkWidget* g_overlayWindow = nullptr;
GtkWidget* g_overlayFixed = nullptr;
WebKitWebView* g_webView = nullptr;
WebKitUserContentManager* g_ucm = nullptr;
gulong g_scriptMsgSignalId = 0;

guint g_syncTimerId = 0;
guint g_readyFallbackTimerId = 0;
guint g_overlayTickId = 0;
int g_curWidth = 1;
int g_curHeight = 1;
double g_pendingZoom = 1.0;

// MPV dynamic resolution & background overlay upload thread
void* g_libMpvSo = nullptr;
std::mutex g_diagMutex;
std::string g_overlayDiagnostic;
std::string g_mpvLibraryPath;
std::atomic<bool> g_loggedMpvSymFail{false};
std::atomic<int> g_snapshotErrCount{0};
std::mutex g_xErrorHandlerMutex;
int (*g_savedXErrorHandler)(Display*, XErrorEvent*) = nullptr;
int (*g_xDefaultErrorHandler)(Display*, XErrorEvent*) = nullptr;

void setOverlayDiagnostic(const std::string& msg) {
    std::lock_guard<std::mutex> lk(g_diagMutex);
    g_overlayDiagnostic = msg;
}

std::string getOverlayDiagnostic() {
    std::lock_guard<std::mutex> lk(g_diagMutex);
    return g_overlayDiagnostic;
}

std::string sanitizeJsonValue(const std::string& raw) {
    std::string out;
    out.reserve(raw.size());
    for (unsigned char c : raw) {
        if (c == '"' || c == '\\') {
            out.push_back(' ');
        } else if (c >= 0x20 && c < 0x7f) {
            out.push_back((char)c);
        } else if (c == '\n' || c == '\r' || c == '\t') {
            out.push_back(' ');
        }
    }
    return out;
}

std::string jstringToUtf8(JNIEnv* env, jstring jstr) {
    if (!env || !jstr) return "";
    const jsize len = env->GetStringLength(jstr);
    if (len <= 0) return "";
    const jchar* chars = env->GetStringChars(jstr, nullptr);
    if (!chars) return "";
    std::string out;
    out.reserve((size_t)len * 2);
    for (jsize i = 0; i < len; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && (i + 1) < len) {
            uint32_t lo = chars[i + 1];
            if (lo >= 0xDC00 && lo <= 0xDFFF) {
                cp = 0x10000u + (((cp - 0xD800u) << 10) | (lo - 0xDC00u));
                ++i;
            } else {
                cp = 0xFFFDu;
            }
        } else if ((cp >= 0xD800 && cp <= 0xDBFF) || (cp >= 0xDC00 && cp <= 0xDFFF)) {
            cp = 0xFFFDu;
        }
        if (cp <= 0x7Fu) {
            out.push_back((char)cp);
        } else if (cp <= 0x7FFu) {
            out.push_back((char)(0xC0u | (cp >> 6)));
            out.push_back((char)(0x80u | (cp & 0x3Fu)));
        } else if (cp <= 0xFFFFu) {
            out.push_back((char)(0xE0u | (cp >> 12)));
            out.push_back((char)(0x80u | ((cp >> 6) & 0x3Fu)));
            out.push_back((char)(0x80u | (cp & 0x3Fu)));
        } else {
            out.push_back((char)(0xF0u | (cp >> 18)));
            out.push_back((char)(0x80u | ((cp >> 12) & 0x3Fu)));
            out.push_back((char)(0x80u | ((cp >> 6) & 0x3Fu)));
            out.push_back((char)(0x80u | (cp & 0x3Fu)));
        }
    }
    env->ReleaseStringChars(jstr, chars);
    return out;
}

std::string extractSimpleJsonStringField(const std::string& json, const std::string& key) {
    std::string quotedKey = "\"" + key + "\"";
    auto pos = json.find(quotedKey);
    if (pos == std::string::npos) return "";
    pos += quotedKey.size();
    while (pos < json.size() && (json[pos] == ' ' || json[pos] == '\t' || json[pos] == ':')) ++pos;
    if (pos >= json.size() || json[pos] != '"') return "";
    ++pos;
    auto end = pos;
    while (end < json.size()) {
        if (json[end] == '\\' && end + 1 < json.size()) {
            end += 2;
            continue;
        }
        if (json[end] == '"') break;
        ++end;
    }
    return (end < json.size()) ? json.substr(pos, end - pos) : "";
}

std::string terminationReasonLabel(WebKitWebProcessTerminationReason reason) {
    if (reason == WEBKIT_WEB_PROCESS_CRASHED) return "crashed";
    if (reason == WEBKIT_WEB_PROCESS_EXCEEDED_MEMORY_LIMIT) return "exceeded_memory_limit";
    return "reason_" + std::to_string((int)reason);
}

int fallbackXErrorHandler(Display*, XErrorEvent*) {
    return 0;
}

bool isSharedObjectMatch(int (*fn)(Display*, XErrorEvent*), const char* substr) {
    if (!fn || !substr) return false;
    Dl_info info = {};
    if (!dladdr((void*)fn, &info) || !info.dli_fname) return false;
    return std::strstr(info.dli_fname, substr) != nullptr;
}

bool isValidAppErrorHandler(int (*fn)(Display*, XErrorEvent*)) {
    if (!fn || fn == fallbackXErrorHandler || fn == g_xDefaultErrorHandler) return false;
    if (isSharedObjectMatch(fn, "libX11") || isSharedObjectMatch(fn, "libmpv")) return false;
    return true;
}

void rememberAppXErrorHandler() {
    std::lock_guard<std::mutex> lk(g_xErrorHandlerMutex);
    auto cur = XSetErrorHandler(g_savedXErrorHandler ? g_savedXErrorHandler : fallbackXErrorHandler);
    if (isValidAppErrorHandler(cur)) {
        // Keep libawt_xawt sticky once captured instead of overwriting with a transient GDK trap handler.
        const bool alreadyHaveAwt = isSharedObjectMatch(g_savedXErrorHandler, "libawt_xawt");
        const bool curIsAwt = isSharedObjectMatch(cur, "libawt_xawt");
        if (!alreadyHaveAwt || curIsAwt) {
            g_savedXErrorHandler = cur;
        }
        XSetErrorHandler(cur);
    } else {
        XSetErrorHandler(g_savedXErrorHandler ? g_savedXErrorHandler : fallbackXErrorHandler);
    }
}

void restoreAppXErrorHandler() {
    std::lock_guard<std::mutex> lk(g_xErrorHandlerMutex);
    auto cur = XSetErrorHandler(g_savedXErrorHandler ? g_savedXErrorHandler : fallbackXErrorHandler);
    if (isValidAppErrorHandler(cur)) {
        XSetErrorHandler(cur);
    } else {
        XSetErrorHandler(g_savedXErrorHandler ? g_savedXErrorHandler : fallbackXErrorHandler);
    }
}

WebKitWebContext* getSharedControlsContext() {
    static WebKitWebContext* ctx = nullptr;
    if (!ctx) {
        const char* cacheBase = g_get_user_cache_dir();
        const char* dataBase = g_get_user_data_dir();
        std::string cacheDir = std::string(cacheBase ? cacheBase : "/tmp") + "/cloudstream-desktop/webkit-cache";
        std::string dataDir = std::string(dataBase ? dataBase : "/tmp") + "/cloudstream-desktop/webkit-data";
        WebKitWebsiteDataManager* dataMgr = webkit_website_data_manager_new(
            "base-cache-directory", cacheDir.c_str(),
            "base-data-directory", dataDir.c_str(),
            nullptr);
        if (dataMgr) {
            ctx = webkit_web_context_new_with_website_data_manager(dataMgr);
            g_object_unref(dataMgr);
        } else {
            ctx = webkit_web_context_new();
        }
        if (ctx) {
            webkit_web_context_set_cache_model(ctx, WEBKIT_CACHE_MODEL_WEB_BROWSER);
            // Keep shared WebKitWebContext alive for process lifetime to avoid exit-time teardown aborts.
            g_object_ref_sink(ctx);
        }
    }
    return ctx;
}

// Heap-allocated sync primitives avoid glibc pthread_cond_destroy stalling __cxa_finalize on detached workers.
std::mutex& g_overlayUploadMutex = *new std::mutex();
std::condition_variable& g_overlayUploadCv = *new std::condition_variable();
std::thread g_overlayThread;
bool g_overlayThreadRunning = false;
bool g_hasPendingOverlay = false;
bool g_requestOverlayRemove = false;
cairo_surface_t* g_pendingSurf = nullptr;
uint64_t g_pendingSurfGen = 0;
int g_pendingTargetDw = 0;
int g_pendingTargetDh = 0;
cairo_surface_t* g_uploadedSurf = nullptr;

void initX11AndWaylandEnvOnce() {
    static std::once_flag once;
    std::call_once(once, []() {
        g_setenv("GDK_BACKEND", "x11", FALSE);
        gdk_set_allowed_backends("x11");
        const char* sessionType = g_getenv("XDG_SESSION_TYPE");
        const char* waylandDisp = g_getenv("WAYLAND_DISPLAY");
        if ((sessionType && g_ascii_strcasecmp(sessionType, "wayland") == 0) ||
            (waylandDisp && waylandDisp[0] != '\0')) {
            g_setenv("_JAVA_AWT_WM_NONREPARENTING", "1", FALSE);
        }
        // XInitThreads must execute before any X11 display connection is opened by AWT, Skiko, or GTK.
        XInitThreads();
        auto initPrev = XSetErrorHandler(nullptr);
        auto defFn = XSetErrorHandler(initPrev);
        if (defFn) {
            g_xDefaultErrorHandler = defFn;
        }
        std::atexit([]() {
            g_shuttingDown.store(true);
            g_acceptUiTasks.store(false);
            {
                std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
                g_overlayThreadRunning = false;
            }
            g_overlayUploadCv.notify_all();
        });
    });
}

bool ensureMpvSymbolsLocked() {
    if (g_mpv_get_property && g_mpv_command && g_mpv_command_string && g_mpv_set_property_string) {
        return true;
    }
    if (!g_libMpvSo) {
        std::string customMpvPath;
        {
            std::lock_guard<std::mutex> lk(g_diagMutex);
            customMpvPath = g_mpvLibraryPath;
        }
        if (!customMpvPath.empty()) {
            g_libMpvSo = dlopen(customMpvPath.c_str(), RTLD_LAZY | RTLD_NOLOAD);
            if (!g_libMpvSo) g_libMpvSo = dlopen(customMpvPath.c_str(), RTLD_LAZY | RTLD_LOCAL);
        }
        if (!g_libMpvSo) g_libMpvSo = dlopen("libmpv.so.2", RTLD_LAZY | RTLD_NOLOAD);
        if (!g_libMpvSo) g_libMpvSo = dlopen("libmpv.so.2", RTLD_LAZY | RTLD_LOCAL);
        if (!g_libMpvSo) g_libMpvSo = dlopen("libmpv.so.1", RTLD_LAZY | RTLD_LOCAL);
        if (!g_libMpvSo) g_libMpvSo = dlopen("libmpv.so", RTLD_LAZY | RTLD_LOCAL);
        if (!g_libMpvSo) g_libMpvSo = dlopen(nullptr, RTLD_LAZY);
    }
    if (!g_libMpvSo) {
        if (!g_loggedMpvSymFail.exchange(true)) {
            const char* err = dlerror();
            std::string diag = std::string("Failed opening libmpv symbols for Linux overlay (") + (err ? err : "unknown dlerror") + ")";
            LOG_TO_FILE("[NativeBridge:Linux] " << diag);
            setOverlayDiagnostic(diag);
        }
        return false;
    }

    if (!g_mpv_get_property)
        g_mpv_get_property = (mpv_get_property_fn)dlsym(g_libMpvSo, "mpv_get_property");
    if (!g_mpv_get_property_string)
        g_mpv_get_property_string = (mpv_get_property_string_fn)dlsym(g_libMpvSo, "mpv_get_property_string");
    if (!g_mpv_free)
        g_mpv_free = (mpv_free_fn)dlsym(g_libMpvSo, "mpv_free");
    if (!g_mpv_command)
        g_mpv_command = (mpv_command_fn)dlsym(g_libMpvSo, "mpv_command");
    if (!g_mpv_command_async)
        g_mpv_command_async = (mpv_command_async_fn)dlsym(g_libMpvSo, "mpv_command_async");
    if (!g_mpv_command_string)
        g_mpv_command_string = (mpv_command_string_fn)dlsym(g_libMpvSo, "mpv_command_string");
    if (!g_mpv_set_property_string)
        g_mpv_set_property_string = (mpv_set_property_string_fn)dlsym(g_libMpvSo, "mpv_set_property_string");

    bool ok = g_mpv_get_property && g_mpv_command && g_mpv_command_string && g_mpv_set_property_string;
    if (!ok) {
        if (!g_loggedMpvSymFail.exchange(true)) {
            std::string diag = "Loaded libmpv handle is missing required mpv_* C API symbols for overlay rendering";
            LOG_TO_FILE("[NativeBridge:Linux] " << diag);
            setOverlayDiagnostic(diag);
        }
    } else {
        g_loggedMpvSymFail = false;
    }
    return ok;
}

bool isSurfaceFullyTransparent(const uint8_t* data, int w, int h, int stride) {
    if (!data || w <= 0 || h <= 0 || stride < w * 4) return true;
    for (int y = 0; y < h; ++y) {
        const uint8_t* row = data + (size_t)y * (size_t)stride;
        for (int x = 0; x < w; ++x) {
            if (row[(size_t)x * 4 + 3] != 0) {
                return false;
            }
        }
    }
    return true;
}

int querySurfaceScaleFactor(GtkWidget* widget) {
    int scale = widget ? gtk_widget_get_scale_factor(widget) : 0;
    if (scale >= 1) return scale;
    if (GdkScreen* scr = gdk_screen_get_default()) {
        GdkDisplay* dpy = gdk_screen_get_display(scr);
        GdkMonitor* mon = dpy ? gdk_display_get_primary_monitor(dpy) : nullptr;
        if (mon) {
            int ms = gdk_monitor_get_scale_factor(mon);
            if (ms >= 1) return ms;
        }
    }
    return 1;
}

void triggerOverlaySnapshotIfNeeded(bool force);

void applyOverlayLayoutAndScaleLocked() {
    if (g_curWidth <= 0 || g_curHeight <= 0) return;

    GtkWidget* scaleWidget = g_overlayWindow ? g_overlayWindow : g_videoArea;
    const int gtkScale = std::max(1, querySurfaceScaleFactor(scaleWidget));
    const double capScale = g_mpvSupportsOverlayScaling.load() ? std::max(1.0, g_pendingZoom) : 1.0;

    // Keep snapshot pixels at ~1x logical UI resolution when libmpv supports overlay-add scaling (dw/dh);
    // otherwise render exact physical size divided by gtkScale so 9-arg overlay-add matches 1:1.
    const int webLogicalW = std::max(1, (int)std::lround((double)g_curWidth / (capScale * (double)gtkScale)));
    const int webLogicalH = std::max(1, (int)std::lround((double)g_curHeight / (capScale * (double)gtkScale)));
    const int areaLogicalW = std::max(1, (g_curWidth + gtkScale / 2) / gtkScale);
    const int areaLogicalH = std::max(1, (g_curHeight + gtkScale / 2) / gtkScale);
    const double targetWebZoom = std::clamp(
        g_pendingZoom * ((double)webLogicalW / (double)g_curWidth),
        0.25,
        3.0);

    g_targetDisplayW.store(g_curWidth);
    g_targetDisplayH.store(g_curHeight);

    GdkDisplay* gdkDisp = gdk_display_get_default();
    Display* dpy = (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) ? GDK_DISPLAY_XDISPLAY(gdkDisp) : nullptr;

    if (g_videoPlug) {
        gtk_widget_set_size_request(g_videoPlug, areaLogicalW, areaLogicalH);
        gtk_window_resize(GTK_WINDOW(g_videoPlug), areaLogicalW, areaLogicalH);
        if (GdkWindow* pw = gtk_widget_get_window(g_videoPlug)) {
            gdk_window_move_resize(pw, 0, 0, areaLogicalW, areaLogicalH);
            if (dpy) {
                XMoveResizeWindow(dpy, GDK_WINDOW_XID(pw), 0, 0, (unsigned int)g_curWidth, (unsigned int)g_curHeight);
            }
        }
    }
    if (g_videoArea) {
        gtk_widget_set_size_request(g_videoArea, areaLogicalW, areaLogicalH);
        if (GdkWindow* aw = gtk_widget_get_window(g_videoArea)) {
            gdk_window_move_resize(aw, 0, 0, areaLogicalW, areaLogicalH);
            if (dpy) {
                XMoveResizeWindow(dpy, GDK_WINDOW_XID(aw), 0, 0, (unsigned int)g_curWidth, (unsigned int)g_curHeight);
            }
        }
    }
    if (g_overlayFixed) {
        gtk_widget_set_size_request(g_overlayFixed, webLogicalW, webLogicalH);
    }
    if (g_webView) {
        gtk_widget_set_size_request(GTK_WIDGET(g_webView), webLogicalW, webLogicalH);
        GtkAllocation alloc = {0, 0, webLogicalW, webLogicalH};
        gtk_widget_size_allocate(GTK_WIDGET(g_webView), &alloc);
        webkit_web_view_set_zoom_level(g_webView, targetWebZoom);
    }
    if (g_overlayWindow) {
        gtk_window_resize(GTK_WINDOW(g_overlayWindow), webLogicalW, webLogicalH);
        gtk_window_move(GTK_WINDOW(g_overlayWindow), -32000, -32000);
        if (GdkWindow* ow = gtk_widget_get_window(g_overlayWindow)) {
            gdk_window_move_resize(ow, -32000, -32000, webLogicalW, webLogicalH);
            if (dpy) {
                const int ovPhysW = std::max(1, webLogicalW * gtkScale);
                const int ovPhysH = std::max(1, webLogicalH * gtkScale);
                XMoveResizeWindow(dpy, GDK_WINDOW_XID(ow), -32000, -32000, (unsigned int)ovPhysW, (unsigned int)ovPhysH);
            }
        }
    }
    if (dpy) {
        XFlush(dpy);
    }
}

void overlayUploadLoop() {
    while (true) {
        cairo_surface_t* surf = nullptr;
        uint64_t frameGen = 0;
        int targetDw = 0;
        int targetDh = 0;
        bool doUpload = false;
        bool doRemove = false;
        {
            std::unique_lock<std::mutex> lk(g_overlayUploadMutex);
            g_overlayUploadCv.wait(lk, []() {
                return !g_overlayThreadRunning || g_shuttingDown.load() || g_hasPendingOverlay || g_requestOverlayRemove;
            });
            if (!g_overlayThreadRunning || g_shuttingDown.load()) {
                if (g_pendingSurf) {
                    cairo_surface_destroy(g_pendingSurf);
                    g_pendingSurf = nullptr;
                }
                if (g_uploadedSurf) {
                    cairo_surface_destroy(g_uploadedSurf);
                    g_uploadedSurf = nullptr;
                }
                break;
            }
            if (g_requestOverlayRemove) {
                g_requestOverlayRemove = false;
                g_hasPendingOverlay = false;
                if (g_pendingSurf) {
                    cairo_surface_destroy(g_pendingSurf);
                    g_pendingSurf = nullptr;
                }
                doRemove = true;
            } else if (g_hasPendingOverlay && g_pendingSurf) {
                surf = g_pendingSurf;
                g_pendingSurf = nullptr;
                frameGen = g_pendingSurfGen;
                targetDw = g_pendingTargetDw;
                targetDh = g_pendingTargetDh;
                g_hasPendingOverlay = false;
                doUpload = true;
            }
        }

        if (doRemove) {
            {
                std::lock_guard<std::mutex> mpvLk(g_mpvMutex);
                if (g_mpvHandle && ensureMpvSymbolsLocked()) {
                    const char* rmArgs[] = {"overlay-remove", "0", nullptr};
                    g_mpv_command(g_mpvHandle, rmArgs);
                }
            }
            if (g_uploadedSurf) {
                cairo_surface_destroy(g_uploadedSurf);
                g_uploadedSurf = nullptr;
            }
        } else if (doUpload && surf) {
            int w = cairo_image_surface_get_width(surf);
            int h = cairo_image_surface_get_height(surf);
            int stride = cairo_image_surface_get_stride(surf);
            const uint8_t* data = cairo_image_surface_get_data(surf);
            bool uploaded = false;
            if (frameGen == g_sessionGen.load() && data && w > 0 && h > 0 && stride >= w * 4) {
                std::lock_guard<std::mutex> mpvLk(g_mpvMutex);
                if (g_mpvHandle && ensureMpvSymbolsLocked()) {
                    const int finalDw = (targetDw > 0) ? targetDw : w;
                    const int finalDh = (targetDh > 0) ? targetDh : h;
                    std::string addrStr = "&" + std::to_string((uintptr_t)data);
                    std::string wStr = std::to_string(w);
                    std::string hStr = std::to_string(h);
                    std::string strideStr = std::to_string(stride);
                    const bool tryScaled = g_mpvSupportsOverlayScaling.load() && (finalDw != w || finalDh != h);
                    int rc = -1;
                    bool fellBackFromScaling = false;
                    if (tryScaled) {
                        std::string dwStr = std::to_string(finalDw);
                        std::string dhStr = std::to_string(finalDh);
                        const char* addScaledArgs[] = {
                            "overlay-add", "0", "0", "0", addrStr.c_str(), "0", "bgra",
                            wStr.c_str(), hStr.c_str(), strideStr.c_str(), dwStr.c_str(), dhStr.c_str(), nullptr
                        };
                        rc = g_mpv_command(g_mpvHandle, addScaledArgs);
                        if (rc == -4) {
                            // libmpv < 0.39 supports only 9 arguments on overlay-add; disable scaling and re-layout 1:1.
                            g_mpvSupportsOverlayScaling.store(false);
                            fellBackFromScaling = true;
                        }
                    }
                    if (!tryScaled || fellBackFromScaling) {
                        const char* addBaseArgs[] = {
                            "overlay-add", "0", "0", "0", addrStr.c_str(), "0", "bgra",
                            wStr.c_str(), hStr.c_str(), strideStr.c_str(), nullptr
                        };
                        rc = g_mpv_command(g_mpvHandle, addBaseArgs);
                    }
                    if (fellBackFromScaling) {
                        postUiTask([]() {
                            applyOverlayLayoutAndScaleLocked();
                            g_lastSurfW = 0;
                            g_lastSurfCopy.clear();
                            g_snapStill = 0;
                            g_snapSkip = 0;
                            g_overlayDirty = true;
                            triggerOverlaySnapshotIfNeeded(true);
                        });
                    }
                    if (rc < 0) {
                        std::string errDiag = "overlay-add failed rc=" + std::to_string(rc) +
                            " (" + std::to_string(w) + "x" + std::to_string(h) +
                            " -> " + std::to_string(finalDw) + "x" + std::to_string(finalDh) +
                            ", stride=" + std::to_string(stride) + ")";
                        LOG_TO_FILE("[NativeBridge:Linux] " << errDiag);
                        setOverlayDiagnostic(errDiag);
                    } else {
                        uploaded = true;
                        static std::atomic<uint64_t> lastLoggedGen{0};
                        if (lastLoggedGen.exchange(frameGen) != frameGen) {
                            LOG_TO_FILE("[NativeBridge:Linux] overlay-add ok (" << w << "x" << h
                                        << " -> " << finalDw << "x" << finalDh << ")");
                        }
                    }
                }
            }
            if (uploaded) {
                if (g_uploadedSurf && g_uploadedSurf != surf) {
                    cairo_surface_destroy(g_uploadedSurf);
                }
                g_uploadedSurf = surf;
            } else {
                cairo_surface_destroy(surf);
            }
        }
    }
}

void ensureOverlayThreadStarted() {
    std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
    if (!g_overlayThreadRunning) {
        g_overlayThreadRunning = true;
        g_overlayThread = std::thread(overlayUploadLoop);
        g_overlayThread.detach();
    }
}

gboolean drainUiTasksCallback(gpointer) {
    processUiTasks();
    return G_SOURCE_REMOVE;
}

void ensureGtkThreadRunning() {
    initX11AndWaylandEnvOnce();
    std::unique_lock<std::mutex> lk(g_gtkLifecycleMutex);
    if (g_gtkBooted) return;

    g_gtkThread = std::thread([]() {
        // Keep LC_NUMERIC stuck to "C" so libmpv mpv_create() never fails on desktop UTF-8 locales.
        gtk_disable_setlocale();
        int argc = 0;
        char** argv = nullptr;
        bool ok = gtk_init_check(&argc, &argv) == TRUE;
        std::setlocale(LC_NUMERIC, "C");
        if (ok) {
            rememberAppXErrorHandler();
            if (GtkSettings* gtkSettings = gtk_settings_get_default()) {
                g_object_set(gtkSettings, "gtk-xft-rgba", "none", nullptr);
            }
            GdkDisplay* gd = gdk_display_get_default();
            const char* backend = (gd && GDK_IS_X11_DISPLAY(gd)) ? "x11" : "other";
            g_gtkInitDiagnostic = std::string("GTK ready (backend=") + backend + ")";
        } else {
            const char* dpyEnv = std::getenv("DISPLAY");
            const char* waylandEnv = std::getenv("WAYLAND_DISPLAY");
            const char* xdgSession = std::getenv("XDG_SESSION_TYPE");
            std::string msg = "gtk_init_check failed (DISPLAY=";
            msg += (dpyEnv && *dpyEnv) ? dpyEnv : "<unset>";
            msg += ", WAYLAND_DISPLAY=";
            msg += (waylandEnv && *waylandEnv) ? waylandEnv : "<unset>";
            msg += ", XDG_SESSION_TYPE=";
            msg += (xdgSession && *xdgSession) ? xdgSession : "<unset>";
            msg += ")";
            LOG_TO_FILE("[NativeBridge:Linux] " << msg);
            g_gtkInitDiagnostic = std::move(msg);
        }
        {
            std::lock_guard<std::mutex> bootLk(g_gtkLifecycleMutex);
            g_gtkInitOk = ok;
            if (ok) {
                g_mainLoop = g_main_loop_new(nullptr, FALSE);
            }
            g_gtkBooted = true;
        }
        g_gtkBootCv.notify_all();
        if (ok && g_mainLoop) {
            g_main_loop_run(g_mainLoop);
            g_main_loop_unref(g_mainLoop);
            g_mainLoop = nullptr;
        }
    });
    g_gtkThread.detach();

    g_gtkBootCv.wait(lk, []() { return g_gtkBooted; });
}

void onEvalJsFinished(GObject* sourceObject, GAsyncResult* res, gpointer) {
    if (!sourceObject) return;
    GError* err = nullptr;
    JSCValue* val = webkit_web_view_evaluate_javascript_finish(WEBKIT_WEB_VIEW(sourceObject), res, &err);
    if (err) {
        LOG_TO_FILE("[NativeBridge:Linux] evalJs error: " << (err->message ? err->message : "unknown"));
        g_error_free(err);
    }
    if (val) {
        g_object_unref(val);
    }
}

void evalJsInWebView(const std::string& scriptUtf8) {
    if (!g_webView || scriptUtf8.empty()) return;
    if (!g_webviewReady.load()) {
        if (g_pendingJsCalls.size() < 256) {
            g_pendingJsCalls.push_back(scriptUtf8);
        }
        return;
    }
    webkit_web_view_evaluate_javascript(
        g_webView,
        scriptUtf8.c_str(),
        (gssize)scriptUtf8.size(),
        nullptr,
        nullptr,
        nullptr,
        onEvalJsFinished,
        nullptr);
}

void flushPendingJsCalls() {
    if (!g_webviewReady.load() || !g_webView || g_pendingJsCalls.empty()) return;
    std::deque<std::string> batch;
    batch.swap(g_pendingJsCalls);
    for (const auto& s : batch) {
        evalJsInWebView(s);
    }
}

void postJsonMessageToWebView(const std::string& jsonUtf8) {
    if (!g_webView || jsonUtf8.empty()) return;
    if (jsonUtf8.find("\"metadata_update\"") != std::string::npos ||
        jsonUtf8.find("\"metadata_source_chunk\"") != std::string::npos) {
        LOG_TO_FILE("[NativeBridge:Linux] postJson -> metadata frame bytes=" << jsonUtf8.size()
                    << " ready=" << g_webviewReady.load());
    }
    gchar* b64 = g_base64_encode((const guchar*)jsonUtf8.data(), (gsize)jsonUtf8.size());
    if (!b64) return;
    std::string js =
        "try{"
        "if(window.chrome&&window.chrome.webview&&window.chrome.webview.__dispatchFromNative){"
        "const b=atob('" + std::string(b64) + "');"
        "const u=new Uint8Array(b.length);"
        "for(let i=0;i<b.length;i++)u[i]=b.charCodeAt(i);"
        "window.chrome.webview.__dispatchFromNative(JSON.parse(new TextDecoder().decode(u)));"
        "}"
        "}catch(e){"
        "if(window.chrome&&window.chrome.webview){"
        "window.chrome.webview.postMessage(JSON.stringify({type:'clientError',value:'dispatchFromNative err: '+(e&&(e.stack||e.message)||String(e))}));"
        "}"
        "}";
    g_free(b64);
    evalJsInWebView(js);
}

struct SnapshotRequestCtx {
    uint64_t generation = 0;
    GCancellable* cancellable = nullptr;
};

void triggerOverlaySnapshotIfNeeded(bool force);

void onSnapshotReady(GObject* sourceObject, GAsyncResult* res, gpointer userData) {
    std::unique_ptr<SnapshotRequestCtx> ctx((SnapshotRequestCtx*)userData);
    const uint64_t expectedGen = ctx ? ctx->generation : 0;
    if (ctx && ctx->cancellable) {
        if (g_snapCancellable == ctx->cancellable) {
            g_snapCancellable = nullptr;
            g_snapshotInFlight = false;
            g_snapWaitTicks = 0;
        }
        g_object_unref(ctx->cancellable);
    } else {
        g_snapshotInFlight = false;
        g_snapWaitTicks = 0;
    }

    if (g_shuttingDown.load()) return;
    if (expectedGen != g_sessionGen.load() || !g_webView || (WebKitWebView*)sourceObject != g_webView) {
        return;
    }

    GError* err = nullptr;
    cairo_surface_t* surf = webkit_web_view_get_snapshot_finish(g_webView, res, &err);
    if (err) {
        const bool cancelled = g_error_matches(err, G_IO_ERROR, G_IO_ERROR_CANCELLED);
        if (!cancelled) {
            std::string errMsg = err->message ? err->message : "unknown";
            int errCount = g_snapshotErrCount.fetch_add(1) + 1;
            if (errCount == 1 || errCount % 30 == 0) {
                LOG_TO_FILE("[NativeBridge:Linux] snapshot error (#" << errCount << "): " << errMsg);
            }
            if (errCount == 1) {
                setOverlayDiagnostic("WebKitGTK snapshot capture failed: " + errMsg);
            }
        }
        g_error_free(err);
        if (cancelled) {
            if (surf) cairo_surface_destroy(surf);
            return;
        }
    }
    if (!surf) {
        if (!err) {
            int errCount = g_snapshotErrCount.fetch_add(1) + 1;
            if (errCount == 1 || errCount % 30 == 0) {
                LOG_TO_FILE("[NativeBridge:Linux] snapshot returned null surface (#" << errCount << ")");
            }
        }
        return;
    }
    g_snapshotErrCount = 0;

    cairo_surface_flush(surf);
    if (cairo_surface_get_type(surf) == CAIRO_SURFACE_TYPE_IMAGE &&
        cairo_image_surface_get_format(surf) == CAIRO_FORMAT_ARGB32) {
        int w = cairo_image_surface_get_width(surf);
        int h = cairo_image_surface_get_height(surf);
        int stride = cairo_image_surface_get_stride(surf);
        const uint8_t* data = cairo_image_surface_get_data(surf);
        static std::atomic<uint64_t> lastSnapGen{0};
        static std::atomic<int> lastSnapW{0};
        static std::atomic<int> lastSnapH{0};
        static std::atomic<uint32_t> lastCenterPx{0xdeadbeefu};
        static std::atomic<int> centerLogCount{0};
        int cb = 0, cg = 0, cr = 0, ca = 0;
        uint32_t packedPx = 0;
        if (data && w > 0 && h > 0) {
            const uint8_t* px = data + (size_t)(h / 2) * (size_t)stride + (size_t)(w / 2) * 4;
            cb = px[0]; cg = px[1]; cr = px[2]; ca = px[3];
            packedPx = ((uint32_t)ca << 24) | ((uint32_t)cr << 16) | ((uint32_t)cg << 8) | (uint32_t)cb;
        }
        bool genChanged = (lastSnapGen.exchange(expectedGen) != expectedGen);
        if (genChanged) centerLogCount = 0;
        if (genChanged ||
            lastSnapW.exchange(w) != w ||
            lastSnapH.exchange(h) != h ||
            (lastCenterPx.exchange(packedPx) != packedPx && centerLogCount.fetch_add(1) < 15)) {
            LOG_TO_FILE("[NativeBridge:Linux] snapshot captured: " << w << "x" << h
                        << " stride=" << stride << " hasData=" << (data != nullptr)
                        << " centerBGRA=(" << cb << "," << cg << "," << cr << "," << ca << ")");
        }
        if (data && w > 0 && h > 0 && stride >= w * 4) {
            const size_t totalBytes = (size_t)stride * (size_t)h;
            const bool sameDims = (w == g_lastSurfW && h == g_lastSurfH && stride == g_lastSurfStride &&
                                   g_lastSurfCopy.size() == totalBytes);
            const bool unchanged = sameDims && (std::memcmp(g_lastSurfCopy.data(), data, totalBytes) == 0);
            const bool isFadeWindow = (g_overlayFadeTicks.load() > 0);
            const bool transparent = isSurfaceFullyTransparent(data, w, h, stride);

            if (!g_overlayActive.load() && transparent && !isFadeWindow) {
                g_snapStill = 0;
                g_snapSkip = 0;
                g_lastSurfW = 0;
                g_lastSurfH = 0;
                g_lastSurfStride = 0;
                g_lastSurfCopy.clear();
                {
                    std::lock_guard<std::mutex> fbLk(g_fallbackMutex);
                    if (g_fallbackSurf) {
                        cairo_surface_destroy(g_fallbackSurf);
                        g_fallbackSurf = nullptr;
                    }
                }
                if (!g_overlayCleared.exchange(true)) {
                    {
                        std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
                        if (g_pendingSurf) {
                            cairo_surface_destroy(g_pendingSurf);
                            g_pendingSurf = nullptr;
                        }
                        g_hasPendingOverlay = false;
                        g_requestOverlayRemove = true;
                    }
                    g_overlayUploadCv.notify_one();
                }
                cairo_surface_destroy(surf);
                return;
            }

            if (unchanged) {
                int still = g_snapStill.fetch_add(1) + 1;
                if (!isFadeWindow) {
                    const int maxSkip = g_overlayActive.load() ? 6 : 15;
                    g_snapSkip = std::min(maxSkip, still / 3);
                }
            } else {
                g_snapStill = 0;
                g_snapSkip = 0;
                g_overlayCleared = false;
                g_lastSurfW = w;
                g_lastSurfH = h;
                g_lastSurfStride = stride;
                g_lastSurfCopy.assign(data, data + totalBytes);
                {
                    std::lock_guard<std::mutex> fbLk(g_fallbackMutex);
                    if (g_fallbackSurf) {
                        cairo_surface_destroy(g_fallbackSurf);
                    }
                    g_fallbackSurf = cairo_surface_reference(surf);
                    g_fallbackGen = expectedGen;
                }
                bool hasMpv = false;
                {
                    std::lock_guard<std::mutex> mpvLk(g_mpvMutex);
                    hasMpv = (g_mpvHandle != nullptr);
                }
                if (hasMpv) {
                    {
                        std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
                        if (g_pendingSurf) {
                            cairo_surface_destroy(g_pendingSurf);
                        }
                        g_pendingSurf = cairo_surface_reference(surf);
                        g_pendingSurfGen = expectedGen;
                        g_pendingTargetDw = g_targetDisplayW.load();
                        g_pendingTargetDh = g_targetDisplayH.load();
                        g_requestOverlayRemove = false;
                        g_hasPendingOverlay = true;
                    }
                    g_overlayUploadCv.notify_one();
                } else if (g_videoArea) {
                    gtk_widget_queue_draw(g_videoArea);
                }
            }
        }
    }
    cairo_surface_destroy(surf);
}

void triggerOverlaySnapshotIfNeeded(bool force) {
    if (g_shuttingDown.load() || !g_webView || !g_webviewReady.load()) return;

    if (g_snapshotInFlight.load()) {
        int ticks = g_snapWaitTicks.fetch_add(1) + 1;
        if (ticks <= 30) return;
        LOG_TO_FILE("[NativeBridge:Linux] WebKitGTK snapshot watchdog timed out; cancelling in-flight capture");
        if (g_snapCancellable) {
            GCancellable* c = g_snapCancellable;
            g_snapCancellable = nullptr;
            g_cancellable_cancel(c);
        }
        g_snapshotInFlight = false;
        g_snapWaitTicks = 0;
    }

    const bool active = g_overlayActive.load();
    const bool dirty = g_overlayDirty.load();
    const int fade = g_overlayFadeTicks.load();

    if (!force && !active && fade <= 0 && !dirty) {
        return;
    }

    auto nowNs = (uint64_t)std::chrono::duration_cast<std::chrono::nanoseconds>(
                     std::chrono::steady_clock::now().time_since_epoch())
                     .count();
    uint64_t prevNs = g_lastOverlayUploadNs.load();
    uint64_t minIntervalNs = force ? 16000000ULL : 30000000ULL;
    if (!force && (nowNs - prevNs < minIntervalNs)) return;

    if (!force && !dirty && fade <= 0) {
        int skip = g_snapSkip.load();
        if (skip > 0) {
            g_snapSkip.fetch_sub(1);
            return;
        }
    }
    if (fade > 0) {
        g_overlayFadeTicks.fetch_sub(1);
    }

    g_overlayDirty = false;
    g_snapWaitTicks = 0;
    g_lastOverlayUploadNs = nowNs;
    g_snapshotInFlight = true;

    GCancellable* cancellable = g_cancellable_new();
    g_snapCancellable = cancellable;
    auto* ctx = new SnapshotRequestCtx{g_sessionGen.load(), (GCancellable*)g_object_ref(cancellable)};

    webkit_web_view_get_snapshot(
        g_webView,
        WEBKIT_SNAPSHOT_REGION_VISIBLE,
        WEBKIT_SNAPSHOT_OPTIONS_TRANSPARENT_BACKGROUND,
        cancellable,
        onSnapshotReady,
        ctx);
}

gboolean onOverlayTick(gpointer) {
    if (g_shuttingDown.load()) return G_SOURCE_REMOVE;
    if (g_webView && g_webviewReady.load()) {
        const bool needFrameClock =
            g_overlayActive.load() || g_overlayFadeTicks.load() > 0 || g_overlayDirty.load();
        if (needFrameClock && g_overlayWindow) {
            if (GdkFrameClock* fc = gtk_widget_get_frame_clock(g_overlayWindow)) {
                gdk_frame_clock_request_phase(fc, GDK_FRAME_CLOCK_PHASE_UPDATE);
            }
        }
        triggerOverlaySnapshotIfNeeded(false);
    }
    return G_SOURCE_CONTINUE;
}

gboolean onMpvSyncTick(gpointer) {
    if (g_shuttingDown.load()) return G_SOURCE_REMOVE;
    if (g_webviewReady.load() && g_webView && g_mpvHandle) {
        ensureMpvSymbolsLocked();
        bool dismissProbing = false;
        std::string statsJson;
        std::string stateJson = buildMpvSyncPayloads(&dismissProbing, &statsJson);
        if (dismissProbing) {
            evalJsInWebView("window.__dismissProbingOverlay && window.__dismissProbingOverlay()");
        }
        if (!stateJson.empty() && stateJson != g_lastSyncStateJson) {
            g_lastSyncStateJson = stateJson;
            postJsonMessageToWebView(stateJson);
        }
        if (!statsJson.empty() && statsJson != g_lastSyncStatsJson) {
            g_lastSyncStatsJson = statsJson;
            postJsonMessageToWebView(statsJson);
        }
    }
    return G_SOURCE_CONTINUE;
}

gboolean onReadyFallbackTimeout(gpointer) {
    g_readyFallbackTimerId = 0;
    if (g_shuttingDown.load()) return G_SOURCE_REMOVE;
    if (g_webviewReady.load()) {
        g_uiReady = true;
        g_overlayDirty = true;
        triggerOverlaySnapshotIfNeeded(true);
    }
    return G_SOURCE_REMOVE;
}

void onScriptMessageReceived(
    WebKitUserContentManager*,
    WebKitJavascriptResult* jsResult,
    gpointer)
{
    if (g_shuttingDown.load() || !jsResult) return;
    JSCValue* val = webkit_javascript_result_get_js_value(jsResult);
    if (!val) return;
    gchar* str = jsc_value_to_string(val);
    if (!str) return;
    std::string jsonUtf8(str);
    g_free(str);

    const std::string evType = extractSimpleJsonStringField(jsonUtf8, "type");
    if (evType == "overlay_active") {
        const std::string activeVal = extractSimpleJsonStringField(jsonUtf8, "value");
        const bool nextActive = (activeVal == "true") ||
            (jsonUtf8.find("\"active\":true") != std::string::npos);
        if (nextActive) {
            g_overlayActive = true;
            g_overlayCleared = false;
            g_overlayFadeTicks = 12;
            g_snapStill = 0;
            g_snapSkip = 0;
            g_overlayDirty = true;
            triggerOverlaySnapshotIfNeeded(true);
        } else {
            g_overlayActive = false;
            g_overlayFadeTicks = 22;
            g_snapStill = 0;
            g_snapSkip = 0;
            g_overlayDirty = true;
        }
        return;
    }

    if (jsonUtf8.find("\"metadata_applied\"") != std::string::npos ||
        jsonUtf8.find("\"metadata_source_chunk_applied\"") != std::string::npos ||
        jsonUtf8.find("\"clientError\"") != std::string::npos ||
        jsonUtf8.find("\"ui_ready\"") != std::string::npos) {
        LOG_TO_FILE("[NativeBridge:Linux] js->native: " << jsonUtf8.substr(0, 240));
    }

    bool uiReady = g_uiReady.load();
    handleCommonMpvWebMessage(jsonUtf8, &uiReady, []() {
        g_uiReady = true;
        g_webviewReady = true;
        flushPendingJsCalls();
        if (g_readyFallbackTimerId != 0) {
            g_source_remove(g_readyFallbackTimerId);
            g_readyFallbackTimerId = 0;
        }
        g_overlayDirty = true;
        g_overlayFadeTicks = 16;
        triggerOverlaySnapshotIfNeeded(true);
    });
    g_uiReady = uiReady;
}

void onWebViewLoadChanged(
    WebKitWebView* view,
    WebKitLoadEvent loadEvent,
    gpointer)
{
    if (g_shuttingDown.load() || view != g_webView) return;
    if (loadEvent == WEBKIT_LOAD_FINISHED) {
        LOG_TO_FILE("[NativeBridge:Linux] WEBKIT_LOAD_FINISHED");
        g_webviewReady = true;
        applyOverlayLayoutAndScaleLocked();
        flushPendingJsCalls();
        g_overlayDirty = true;
        g_overlayFadeTicks = 16;
        triggerOverlaySnapshotIfNeeded(true);
    }
}

gboolean onWebProcessTerminated(
    WebKitWebView* view,
    WebKitWebProcessTerminationReason reason,
    gpointer)
{
    if (g_shuttingDown.load()) return TRUE;
    if (view == g_webView && g_acceptUiTasks.load()) {
        std::string label = terminationReasonLabel(reason);
        LOG_TO_FILE("[NativeBridge:Linux] WebKitWebView web process terminated unexpectedly (" << label << ")");
        setOverlayDiagnostic("WebKitGTK renderer process terminated (" + label + ")");
        dispatchPlayerEventUtf8("{\"type\":\"player_renderer_exited\",\"value\":\"web_process_" + label + "\"}");
    }
    return TRUE;
}

gboolean onForwardPointerOrScrollEvent(GtkWidget*, GdkEvent* event, gpointer) {
    if (!g_webView || !event) return FALSE;
    GdkWindow* targetWin = gtk_widget_get_window(GTK_WIDGET(g_webView));
    if (!targetWin) return FALSE;

    GdkEvent* copy = gdk_event_copy(event);
    if (copy->any.window) g_object_unref(copy->any.window);
    copy->any.window = (GdkWindow*)g_object_ref(targetWin);

    if (g_videoArea) {
        GtkAllocation areaAlloc = {};
        GtkAllocation viewAlloc = {};
        gtk_widget_get_allocation(g_videoArea, &areaAlloc);
        gtk_widget_get_allocation(GTK_WIDGET(g_webView), &viewAlloc);
        if (areaAlloc.width > 0 && areaAlloc.height > 0 && viewAlloc.width > 0 && viewAlloc.height > 0) {
            const double sx = (double)viewAlloc.width / (double)areaAlloc.width;
            const double sy = (double)viewAlloc.height / (double)areaAlloc.height;
            switch (copy->type) {
                case GDK_MOTION_NOTIFY:
                    copy->motion.x *= sx;
                    copy->motion.y *= sy;
                    break;
                case GDK_BUTTON_PRESS:
                case GDK_2BUTTON_PRESS:
                case GDK_3BUTTON_PRESS:
                case GDK_BUTTON_RELEASE:
                    copy->button.x *= sx;
                    copy->button.y *= sy;
                    break;
                case GDK_SCROLL:
                    copy->scroll.x *= sx;
                    copy->scroll.y *= sy;
                    break;
                case GDK_ENTER_NOTIFY:
                case GDK_LEAVE_NOTIFY:
                    copy->crossing.x *= sx;
                    copy->crossing.y *= sy;
                    break;
                default:
                    break;
            }
        }
    }

    gtk_widget_event(GTK_WIDGET(g_webView), copy);
    gdk_event_free(copy);
    g_overlayDirty = true;
    g_snapSkip = 0;
    if (g_overlayFadeTicks.load() < 12) g_overlayFadeTicks = 12;
    return FALSE;
}

gboolean onPlugKeyPress(GtkWidget*, GdkEventKey* event, gpointer) {
    if (!event) return FALSE;
    bool isCtrl = (event->state & GDK_CONTROL_MASK) != 0;
    if (isCtrl && (event->keyval == GDK_KEY_plus || event->keyval == GDK_KEY_equal ||
                   event->keyval == GDK_KEY_minus || event->keyval == GDK_KEY_0 ||
                   event->keyval == GDK_KEY_KP_0 || event->keyval == GDK_KEY_KP_Add ||
                   event->keyval == GDK_KEY_KP_Subtract)) {
        return TRUE;
    }
    if (event->keyval == GDK_KEY_Escape) {
        dispatchPlayerEventUtf8("{\"type\":\"close\",\"value\":\"\"}");
        return TRUE;
    }
    if (event->keyval == GDK_KEY_F11) {
        dispatchPlayerEventUtf8("{\"type\":\"toggleFullscreen\",\"value\":\"\"}");
        return TRUE;
    }
    if (g_webView) {
        GdkWindow* targetWin = gtk_widget_get_window(GTK_WIDGET(g_webView));
        if (targetWin) {
            GdkEvent* copy = gdk_event_copy((GdkEvent*)event);
            if (copy->any.window) g_object_unref(copy->any.window);
            copy->any.window = (GdkWindow*)g_object_ref(targetWin);
            gtk_widget_event(GTK_WIDGET(g_webView), copy);
            gdk_event_free(copy);
            g_overlayDirty = true;
            g_snapSkip = 0;
            if (g_overlayFadeTicks.load() < 12) g_overlayFadeTicks = 12;
        }
    }
    return FALSE;
}

void destroySessionOnGtkThread() {
    g_sessionGen.fetch_add(1);
    g_webviewReady = false;
    g_uiReady = false;
    g_overlayActive = true;
    g_overlayCleared = false;
    g_overlayFadeTicks = 0;
    g_snapStill = 0;
    g_snapSkip = 0;
    g_snapshotInFlight = false;
    g_snapWaitTicks = 0;
    if (g_snapCancellable) {
        GCancellable* c = g_snapCancellable;
        g_snapCancellable = nullptr;
        g_cancellable_cancel(c);
        g_object_unref(c);
    }
    g_lastSurfW = 0;
    g_lastSurfH = 0;
    g_lastSurfStride = 0;
    g_lastSurfCopy.clear();
    g_lastSyncStateJson.clear();
    g_lastSyncStatsJson.clear();
    g_pendingJsCalls.clear();

    if (g_syncTimerId != 0) {
        g_source_remove(g_syncTimerId);
        g_syncTimerId = 0;
    }
    if (g_overlayTickId != 0) {
        g_source_remove(g_overlayTickId);
        g_overlayTickId = 0;
    }
    if (g_readyFallbackTimerId != 0) {
        g_source_remove(g_readyFallbackTimerId);
        g_readyFallbackTimerId = 0;
    }

    {
        std::lock_guard<std::mutex> fbLk(g_fallbackMutex);
        if (g_fallbackSurf) {
            cairo_surface_destroy(g_fallbackSurf);
            g_fallbackSurf = nullptr;
        }
        g_fallbackGen = 0;
    }
    {
        std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
        if (g_pendingSurf) {
            cairo_surface_destroy(g_pendingSurf);
            g_pendingSurf = nullptr;
        }
        g_hasPendingOverlay = false;
        g_requestOverlayRemove = true;
    }
    g_overlayUploadCv.notify_one();

    if (g_ucm && g_scriptMsgSignalId != 0) {
        g_signal_handler_disconnect(g_ucm, g_scriptMsgSignalId);
        g_scriptMsgSignalId = 0;
    }
    if (g_ucm) {
        webkit_user_content_manager_unregister_script_message_handler(g_ucm, "cs3");
        g_object_unref(g_ucm);
        g_ucm = nullptr;
    }
    GdkDisplay* gdkDisp = gdk_display_get_default();
    if (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) {
        gdk_x11_display_error_trap_push(gdkDisp);
    }
    if (!g_shuttingDown.load()) {
        if (GtkWidget* ov = g_overlayWindow) {
            g_overlayWindow = nullptr;
            g_overlayFixed = nullptr;
            g_webView = nullptr;
            gtk_widget_destroy(ov);
        }
        if (GtkWidget* plug = g_videoPlug) {
            g_videoPlug = nullptr;
            g_videoArea = nullptr;
            gtk_widget_destroy(plug);
        }
    } else {
        g_overlayWindow = nullptr;
        g_overlayFixed = nullptr;
        g_webView = nullptr;
        g_videoPlug = nullptr;
        g_videoArea = nullptr;
    }
    if (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) {
        gdk_x11_display_error_trap_pop_ignored(gdkDisp);
    }
    restoreAppXErrorHandler();
}

const char* WEBVIEW2_SHIM_SCRIPT = R"JS(
(function() {
  window.__cs3TrackOverlayActivity = true;
  if (window.chrome && window.chrome.webview) return;
  const listeners = [];
  window.chrome = window.chrome || {};
  window.chrome.webview = {
    postMessage: function(msg) {
      const json = (typeof msg === 'string') ? msg : JSON.stringify(msg);
      if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.cs3) {
        window.webkit.messageHandlers.cs3.postMessage(json);
      }
    },
    addEventListener: function(type, fn) {
      if (type === 'message' && typeof fn === 'function') listeners.push(fn);
    },
    removeEventListener: function(type, fn) {
      if (type !== 'message') return;
      const idx = listeners.indexOf(fn);
      if (idx >= 0) listeners.splice(idx, 1);
    },
    __dispatchFromNative: function(data) {
      const ev = { data: data };
      for (let i = 0; i < listeners.length; i++) {
        try {
          listeners[i](ev);
        } catch (e) {
          console.error(e);
          if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.cs3) {
            window.webkit.messageHandlers.cs3.postMessage(JSON.stringify({
              type: 'clientError',
              value: '__dispatchFromNative listener err: ' + (e && (e.stack || e.message) || String(e))
            }));
          }
        }
      }
    }
  };
})();
)JS";

void sendNetWmFullscreen(Window xid, bool fullscreen) {
    if (!xid) return;
    GdkDisplay* gdkDisp = gdk_display_get_default();
    if (!gdkDisp || !GDK_IS_X11_DISPLAY(gdkDisp)) return;
    Display* dpy = GDK_DISPLAY_XDISPLAY(gdkDisp);
    if (!dpy) return;

    Atom wmState = XInternAtom(dpy, "_NET_WM_STATE", False);
    Atom wmFs = XInternAtom(dpy, "_NET_WM_STATE_FULLSCREEN", False);
    if (wmState == None || wmFs == None) return;

    XEvent xev;
    std::memset(&xev, 0, sizeof(xev));
    xev.type = ClientMessage;
    xev.xclient.window = xid;
    xev.xclient.message_type = wmState;
    xev.xclient.format = 32;
    xev.xclient.data.l[0] = fullscreen ? 1 : 0;
    xev.xclient.data.l[1] = (long)wmFs;
    xev.xclient.data.l[2] = 0;
    xev.xclient.data.l[3] = 1;
    XSendEvent(dpy, DefaultRootWindow(dpy), False,
               SubstructureRedirectMask | SubstructureNotifyMask, &xev);
    XFlush(dpy);
}

} // namespace

void postUiTask(std::function<void()> task) {
    if (!task || g_shuttingDown.load()) return;
    {
        std::lock_guard<std::mutex> lk(g_uiTaskMutex);
        g_uiTasks.push_back(std::move(task));
    }
    g_idle_add(drainUiTasksCallback, nullptr);
}

void processUiTasks() {
    if (g_shuttingDown.load()) return;
    std::deque<std::function<void()>> batch;
    {
        std::lock_guard<std::mutex> lk(g_uiTaskMutex);
        batch.swap(g_uiTasks);
    }
    for (auto& fn : batch) {
        if (g_shuttingDown.load()) break;
        if (fn) fn();
    }
}

void onMpvSyncStarted() {
    if (!g_gtkBooted || !g_gtkInitOk) return;
    postUiTask([]() {
        if (g_syncTimerId == 0) {
            g_syncTimerId = g_timeout_add(200, onMpvSyncTick, nullptr);
        }
        g_lastSyncStateJson.clear();
        g_lastSyncStatsJson.clear();
        cairo_surface_t* cachedRef = nullptr;
        const uint64_t curGen = g_sessionGen.load();
        {
            std::lock_guard<std::mutex> fbLk(g_fallbackMutex);
            if (g_fallbackGen == curGen && g_fallbackSurf) {
                cachedRef = cairo_surface_reference(g_fallbackSurf);
            }
        }
        if (cachedRef) {
            std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
            if (g_pendingSurf) {
                cairo_surface_destroy(g_pendingSurf);
            }
            g_pendingSurf = cachedRef;
            g_pendingSurfGen = curGen;
            g_pendingTargetDw = g_targetDisplayW.load();
            g_pendingTargetDh = g_targetDisplayH.load();
            g_requestOverlayRemove = false;
            g_hasPendingOverlay = true;
            g_overlayCleared = false;
        }
        g_overlayUploadCv.notify_one();
        if (g_videoArea) {
            gtk_widget_queue_draw(g_videoArea);
        }
        g_lastSurfW = 0;
        g_lastSurfCopy.clear();
        g_snapStill = 0;
        g_snapSkip = 0;
        g_overlayDirty = true;
        g_overlayFadeTicks = 12;
        triggerOverlaySnapshotIfNeeded(true);
    });
}

void onMpvSyncStopped() {
    if (!g_gtkBooted || !g_gtkInitOk) return;
    postUiTask([]() {
        {
            std::lock_guard<std::mutex> lock(g_mpvMutex);
            if (g_mpvHandle) return;
        }
        if (g_syncTimerId != 0) {
            g_source_remove(g_syncTimerId);
            g_syncTimerId = 0;
        }
        if (g_videoArea) {
            gtk_widget_queue_draw(g_videoArea);
        }
        g_overlayDirty = true;
        g_overlayFadeTicks = 12;
        triggerOverlaySnapshotIfNeeded(true);
    });
}

gboolean onVideoAreaDraw(GtkWidget* widget, cairo_t* cr, gpointer) {
    if (!cr) return TRUE;
    cairo_set_source_rgb(cr, 0.0, 0.0, 0.0);
    cairo_paint(cr);

    bool hasMpv = false;
    {
        std::lock_guard<std::mutex> mpvLk(g_mpvMutex);
        hasMpv = (g_mpvHandle != nullptr);
    }
    if (!hasMpv) {
        cairo_surface_t* img = nullptr;
        {
            std::lock_guard<std::mutex> fbLk(g_fallbackMutex);
            if (g_fallbackSurf) {
                img = cairo_surface_reference(g_fallbackSurf);
            }
        }
        if (img && cairo_surface_status(img) == CAIRO_STATUS_SUCCESS) {
            const int sw = cairo_image_surface_get_width(img);
            const int sh = cairo_image_surface_get_height(img);
            if (sw > 0 && sh > 0) {
                cairo_save(cr);
                GtkAllocation alloc = {};
                if (widget) gtk_widget_get_allocation(widget, &alloc);
                if (alloc.width > 0 && alloc.height > 0 && (alloc.width != sw || alloc.height != sh)) {
                    cairo_scale(cr, (double)alloc.width / (double)sw, (double)alloc.height / (double)sh);
                }
                cairo_set_source_surface(cr, img, 0.0, 0.0);
                cairo_pattern_set_filter(cairo_get_source(cr), CAIRO_FILTER_BILINEAR);
                cairo_paint(cr);
                cairo_restore(cr);
            }
        }
        if (img) {
            cairo_surface_destroy(img);
        }
    }
    return TRUE;
}

extern "C" {

JNIEXPORT jlong JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_initWebView(
    JNIEnv*, jobject, jlong hostHwndPtr, jint width, jint height)
{
    std::setlocale(LC_NUMERIC, "C");
    if (hostHwndPtr == 0) {
        setOverlayDiagnostic("Cannot initialize Linux player overlay: host window XID is 0");
        return 0L;
    }
    setOverlayDiagnostic("");
    g_snapshotErrCount = 0;
    ensureGtkThreadRunning();
    if (!g_gtkInitOk) {
        std::lock_guard<std::mutex> gtkLk(g_gtkLifecycleMutex);
        std::string msg = g_gtkInitDiagnostic.empty() ? "gtk_init_check failed" : g_gtkInitDiagnostic;
        setOverlayDiagnostic(msg);
        LOG_TO_FILE("[NativeBridge:Linux] " << msg << "; cannot initialize playback overlay");
        return 0L;
    }
    ensureOverlayThreadStarted();

    std::mutex initMtx;
    std::condition_variable initCv;
    bool done = false;
    jlong resultVideoXid = 0L;
    int safeW = (width > 0) ? (int)width : 1280;
    int safeH = (height > 0) ? (int)height : 720;

    postUiTask([&]() {
        destroySessionOnGtkThread();
        g_acceptUiTasks = true;
        GdkDisplay* gdkDisp = gdk_display_get_default();
        Display* dpy = (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) ? GDK_DISPLAY_XDISPLAY(gdkDisp) : nullptr;
        if (!dpy) {
            std::string msg = "GTK initialized without an active X11 display (GDK_BACKEND=x11 / XWayland required)";
            LOG_TO_FILE("[NativeBridge:Linux] " << msg);
            setOverlayDiagnostic(msg);
            {
                std::lock_guard<std::mutex> lk(initMtx);
                done = true;
            }
            initCv.notify_all();
            return;
        }
        int compEventBase = 0, compErrorBase = 0;
        if (!XCompositeQueryExtension(dpy, &compEventBase, &compErrorBase)) {
            std::string msg = "X11 XComposite extension unavailable on active display; offscreen player overlay cannot render";
            LOG_TO_FILE("[NativeBridge:Linux] " << msg);
            setOverlayDiagnostic(msg);
            {
                std::lock_guard<std::mutex> lk(initMtx);
                done = true;
            }
            initCv.notify_all();
            return;
        }
        if (safeW <= 1 || safeH <= 1) {
            Window rootRet = None;
            int rx = 0, ry = 0;
            unsigned int rw = 0, rh = 0, rbw = 0, rd = 0;
            if (XGetGeometry(dpy, (Window)hostHwndPtr, &rootRet, &rx, &ry, &rw, &rh, &rbw, &rd) && rw > 1 && rh > 1) {
                safeW = (int)rw;
                safeH = (int)rh;
            }
        }
        g_curWidth = safeW;
        g_curHeight = safeH;
        g_sessionGen.fetch_add(1);
        g_overlayActive = true;
        g_overlayCleared = false;
        g_overlayFadeTicks = 16;
        g_snapStill = 0;
        g_snapSkip = 0;
        g_overlayDirty = true;

        g_videoPlug = gtk_window_new(GTK_WINDOW_POPUP);
        gtk_window_set_decorated(GTK_WINDOW(g_videoPlug), FALSE);
        gtk_widget_set_app_paintable(g_videoPlug, TRUE);
        g_videoArea = gtk_drawing_area_new();
        gtk_widget_set_app_paintable(g_videoArea, TRUE);
        g_signal_connect(g_videoArea, "draw", G_CALLBACK(onVideoAreaDraw), nullptr);
        GdkRGBA black = {0.0, 0.0, 0.0, 1.0};
        G_GNUC_BEGIN_IGNORE_DEPRECATIONS
        gtk_widget_override_background_color(g_videoPlug, GTK_STATE_FLAG_NORMAL, &black);
        gtk_widget_override_background_color(g_videoArea, GTK_STATE_FLAG_NORMAL, &black);
        G_GNUC_END_IGNORE_DEPRECATIONS

        gtk_widget_set_can_focus(g_videoPlug, TRUE);
        gtk_widget_set_can_focus(g_videoArea, TRUE);
        gtk_widget_add_events(
            g_videoArea,
            GDK_POINTER_MOTION_MASK | GDK_BUTTON_PRESS_MASK | GDK_BUTTON_RELEASE_MASK |
            GDK_SCROLL_MASK | GDK_SMOOTH_SCROLL_MASK | GDK_ENTER_NOTIFY_MASK |
            GDK_LEAVE_NOTIFY_MASK | GDK_KEY_PRESS_MASK | GDK_KEY_RELEASE_MASK);

        g_signal_connect(g_videoArea, "motion-notify-event", G_CALLBACK(onForwardPointerOrScrollEvent), nullptr);
        g_signal_connect(g_videoArea, "button-press-event", G_CALLBACK(onForwardPointerOrScrollEvent), nullptr);
        g_signal_connect(g_videoArea, "button-release-event", G_CALLBACK(onForwardPointerOrScrollEvent), nullptr);
        g_signal_connect(g_videoArea, "scroll-event", G_CALLBACK(onForwardPointerOrScrollEvent), nullptr);
        g_signal_connect(g_videoPlug, "key-press-event", G_CALLBACK(onPlugKeyPress), nullptr);
        g_signal_connect(g_videoPlug, "key-release-event", G_CALLBACK(onForwardPointerOrScrollEvent), nullptr);
        g_signal_connect(g_videoPlug, "destroy", G_CALLBACK(+[](GtkWidget* w, gpointer) {
            if (g_videoPlug == w) {
                g_videoPlug = nullptr;
                g_videoArea = nullptr;
            }
        }), nullptr);

        gtk_container_add(GTK_CONTAINER(g_videoPlug), g_videoArea);
        gtk_widget_set_size_request(g_videoPlug, safeW, safeH);
        gtk_widget_set_size_request(g_videoArea, safeW, safeH);
        gtk_window_resize(GTK_WINDOW(g_videoPlug), safeW, safeH);
        gtk_widget_realize(g_videoPlug);
        gtk_widget_realize(g_videoArea);

        GdkWindow* plugGdkWin = gtk_widget_get_window(g_videoPlug);
        GdkWindow* videoGdkWin = gtk_widget_get_window(g_videoArea);
        Window plugXid = plugGdkWin ? GDK_WINDOW_XID(plugGdkWin) : 0;
        Window videoXid = videoGdkWin ? GDK_WINDOW_XID(videoGdkWin) : 0;
        if (!plugXid || !videoXid) {
            std::string msg = "GTK video surface realization failed (plugXid or videoXid is 0)";
            LOG_TO_FILE("[NativeBridge:Linux] " << msg);
            setOverlayDiagnostic(msg);
            destroySessionOnGtkThread();
            {
                std::lock_guard<std::mutex> lk(initMtx);
                done = true;
            }
            initCv.notify_all();
            return;
        }
        if (dpy && plugXid) {
            XReparentWindow(dpy, plugXid, (Window)hostHwndPtr, 0, 0);
            XMoveResizeWindow(dpy, plugXid, 0, 0, (unsigned int)safeW, (unsigned int)safeH);
        }
        if (dpy && videoXid) {
            XMoveResizeWindow(dpy, videoXid, 0, 0, (unsigned int)safeW, (unsigned int)safeH);
        }
        gtk_widget_show_all(g_videoPlug);
        if (dpy && plugXid) {
            XMapRaised(dpy, plugXid);
            XMapSubwindows(dpy, plugXid);
            // Synchronize X11 mapping before libmpv receives videoXid so vo=x11/egl never sees an unmapped window.
            XSync(dpy, False);
        }

        // Prevent WebKitGTK 2.46+ DMABUF/GL compositing from probing DRI3 on software-GL/X11 hosts.
        g_setenv("WEBKIT_DISABLE_DMABUF_RENDERER", "1", FALSE);
        g_setenv("WEBKIT_DISABLE_COMPOSITING_MODE", "1", FALSE);

        // Off-screen composite-redirected RGBA window hosting WebKitGTK controls overlay.
        g_ucm = webkit_user_content_manager_new();
        g_scriptMsgSignalId = g_signal_connect(
            g_ucm, "script-message-received::cs3", G_CALLBACK(onScriptMessageReceived), nullptr);
        webkit_user_content_manager_register_script_message_handler(g_ucm, "cs3");

        WebKitUserScript* shim = webkit_user_script_new(
            WEBVIEW2_SHIM_SCRIPT,
            WEBKIT_USER_CONTENT_INJECT_ALL_FRAMES,
            WEBKIT_USER_SCRIPT_INJECT_AT_DOCUMENT_START,
            nullptr,
            nullptr);
        webkit_user_content_manager_add_script(g_ucm, shim);
        webkit_user_script_unref(shim);

        WebKitWebContext* sharedCtx = getSharedControlsContext();
        g_webView = WEBKIT_WEB_VIEW(g_object_new(
            WEBKIT_TYPE_WEB_VIEW,
            "web-context", sharedCtx,
            "user-content-manager", g_ucm,
            nullptr));

        GdkRGBA transparent = {0.0, 0.0, 0.0, 0.0};
        webkit_web_view_set_background_color(g_webView, &transparent);

        WebKitSettings* settings = webkit_web_view_get_settings(g_webView);
        webkit_settings_set_enable_javascript(settings, TRUE);
        webkit_settings_set_allow_file_access_from_file_urls(settings, TRUE);
        webkit_settings_set_allow_universal_access_from_file_urls(settings, TRUE);
        webkit_settings_set_enable_developer_extras(settings, TRUE);

        g_signal_connect(
            g_webView,
            "context-menu",
            G_CALLBACK(+[](WebKitWebView*, WebKitContextMenu*, GdkEvent*, WebKitHitTestResult*, gpointer) -> gboolean {
                return TRUE;
            }),
            nullptr);
        g_signal_connect(g_webView, "load-changed", G_CALLBACK(onWebViewLoadChanged), nullptr);
        g_signal_connect(
            g_webView,
            "load-failed",
            G_CALLBACK(+[](WebKitWebView* view, WebKitLoadEvent, gchar* uri, GError* error, gpointer) -> gboolean {
                std::string errMsg = error && error->message ? error->message : "unknown";
                LOG_TO_FILE("[NativeBridge:Linux] WEBKIT_LOAD_FAILED uri="
                            << (uri ? uri : "<null>")
                            << " err=" << errMsg);
                std::string safeMsg = sanitizeJsonValue(errMsg);
                setOverlayDiagnostic("WebKitGTK load failed: " + errMsg);
                if (!g_shuttingDown.load() && view == g_webView && g_acceptUiTasks.load()) {
                    dispatchPlayerEventUtf8("{\"type\":\"player_renderer_exited\",\"value\":\"load_failed: " + safeMsg + "\"}");
                }
                return FALSE;
            }),
            nullptr);
        g_signal_connect(g_webView, "web-process-terminated", G_CALLBACK(onWebProcessTerminated), nullptr);

        g_overlayWindow = gtk_window_new(GTK_WINDOW_POPUP);
        gtk_window_set_decorated(GTK_WINDOW(g_overlayWindow), FALSE);
        gtk_window_set_accept_focus(GTK_WINDOW(g_overlayWindow), FALSE);
        gtk_window_set_skip_taskbar_hint(GTK_WINDOW(g_overlayWindow), TRUE);
        gtk_window_set_skip_pager_hint(GTK_WINDOW(g_overlayWindow), TRUE);
        gtk_widget_set_app_paintable(g_overlayWindow, TRUE);

        GdkScreen* screen = gtk_widget_get_screen(g_overlayWindow);
        GdkVisual* rgbaVisual = screen ? gdk_screen_get_rgba_visual(screen) : nullptr;
        if (rgbaVisual) {
            gtk_widget_set_visual(g_overlayWindow, rgbaVisual);
        }

        g_signal_connect(g_overlayWindow, "destroy", G_CALLBACK(+[](GtkWidget* w, gpointer) {
            if (g_overlayWindow == w) {
                g_overlayWindow = nullptr;
                g_overlayFixed = nullptr;
                g_webView = nullptr;
            }
        }), nullptr);
        g_overlayFixed = gtk_fixed_new();
        gtk_fixed_put(GTK_FIXED(g_overlayFixed), GTK_WIDGET(g_webView), 0, 0);
        gtk_container_add(GTK_CONTAINER(g_overlayWindow), g_overlayFixed);
        gtk_window_move(GTK_WINDOW(g_overlayWindow), -32000, -32000);
        gtk_widget_show_all(g_overlayWindow);
        applyOverlayLayoutAndScaleLocked();

        GdkWindow* overlayGdkWin = gtk_widget_get_window(g_overlayWindow);
        if (overlayGdkWin) {
            gdk_window_set_event_compression(overlayGdkWin, FALSE);
            if (GDK_IS_X11_WINDOW(overlayGdkWin)) {
                gdk_x11_window_set_frame_sync_enabled(overlayGdkWin, FALSE);
            }
            if (dpy) {
                Window ovXid = GDK_WINDOW_XID(overlayGdkWin);
                XCompositeRedirectWindow(dpy, ovXid, CompositeRedirectManual);
                XFlush(dpy);
            }
        }
        rememberAppXErrorHandler();

        g_overlayTickId = g_timeout_add(33, onOverlayTick, nullptr);
        g_readyFallbackTimerId = g_timeout_add(2500, onReadyFallbackTimeout, nullptr);

        std::string urlToLoad;
        {
            std::lock_guard<std::mutex> urlLk(g_pendingUrlMutex);
            urlToLoad.swap(g_pendingUrl);
        }
        if (!urlToLoad.empty()) {
            webkit_web_view_load_uri(g_webView, urlToLoad.c_str());
        }

        resultVideoXid = (jlong)videoXid;
        LOG_TO_FILE("[NativeBridge:Linux] Initialized WebKitGTK overlay bridge (hostXid="
                    << hostHwndPtr << ", videoXid=" << resultVideoXid << ")");
        {
            std::lock_guard<std::mutex> lk(initMtx);
            done = true;
        }
        initCv.notify_all();
    });

    std::unique_lock<std::mutex> waitLk(initMtx);
    if (!initCv.wait_for(waitLk, std::chrono::seconds(5), [&]() { return done; })) {
        std::string msg = "Timed out waiting 5s for GTK3/WebKitGTK overlay initialization";
        LOG_TO_FILE("[NativeBridge:Linux] " << msg);
        setOverlayDiagnostic(msg);
        return 0L;
    }
    return resultVideoXid;
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_destroyWebView(
    JNIEnv* env, jobject)
{
    g_acceptUiTasks = false;
    clearPlayerEventListener(env);
    {
        std::lock_guard<std::mutex> urlLk(g_pendingUrlMutex);
        g_pendingUrl.clear();
    }

    if (!g_gtkBooted || !g_gtkInitOk) return;
    std::mutex doneMtx;
    std::condition_variable doneCv;
    bool done = false;
    postUiTask([&]() {
        destroySessionOnGtkThread();
        {
            std::lock_guard<std::mutex> lk(doneMtx);
            done = true;
        }
        doneCv.notify_all();
    });
    std::unique_lock<std::mutex> lk(doneMtx);
    doneCv.wait_for(lk, std::chrono::seconds(3), [&]() { return done || g_shuttingDown.load(); });
    LOG_TO_FILE("[NativeBridge:Linux] destroyWebView completed.");
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_setFullscreen(
    JNIEnv*, jobject,
    jlong hwndPtr, jboolean fullscreen,
    jint, jint, jint, jint)
{
    if (!g_gtkBooted || !g_gtkInitOk || hwndPtr == 0) return;
    postUiTask([hwndPtr, fullscreen]() {
        sendNetWmFullscreen((Window)hwndPtr, fullscreen == JNI_TRUE);
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_applyWindowChrome(
    JNIEnv*, jobject, jlong, jboolean, jint, jint, jint)
{
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_setPipSubclass(
    JNIEnv*, jobject, jlong, jboolean)
{
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_resizeWebView(
    JNIEnv*, jobject, jint width, jint height)
{
    if (!g_gtkBooted || !g_gtkInitOk || width <= 0 || height <= 0) return;
    postUiTask([width, height]() {
        g_curWidth = (int)width;
        g_curHeight = (int)height;
        applyOverlayLayoutAndScaleLocked();
        g_lastSurfW = 0;
        g_lastSurfCopy.clear();
        g_snapStill = 0;
        g_snapSkip = 0;
        g_overlayDirty = true;
        g_overlayFadeTicks = 12;
        triggerOverlaySnapshotIfNeeded(true);
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_focusWebView(
    JNIEnv*, jobject)
{
    if (!g_gtkBooted || !g_gtkInitOk || g_shuttingDown.load()) return;
    postUiTask([]() {
        if (g_videoPlug && gtk_widget_get_realized(g_videoPlug)) {
            gtk_widget_grab_focus(g_videoPlug);
        }
        if (g_webView && gtk_widget_get_realized(GTK_WIDGET(g_webView))) {
            gtk_widget_grab_focus(GTK_WIDGET(g_webView));
        }
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_executeScript(
    JNIEnv* env, jobject, jstring script)
{
    if (!script || !g_gtkBooted || !g_gtkInitOk) return;
    std::string scriptUtf8 = jstringToUtf8(env, script);
    if (scriptUtf8.empty()) return;

    postUiTask([scriptUtf8]() {
        evalJsInWebView(scriptUtf8);
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_loadUrl(
    JNIEnv* env, jobject, jstring url)
{
    if (!url || !g_gtkBooted || !g_gtkInitOk) return;
    std::string urlUtf8 = jstringToUtf8(env, url);
    if (urlUtf8.empty()) return;

    postUiTask([urlUtf8]() {
        if (g_webView) {
            webkit_web_view_load_uri(g_webView, urlUtf8.c_str());
        } else {
            std::lock_guard<std::mutex> lock(g_pendingUrlMutex);
            g_pendingUrl = urlUtf8;
        }
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_openDevTools(
    JNIEnv*, jobject)
{
    if (!g_gtkBooted || !g_gtkInitOk) return;
    postUiTask([]() {
        if (g_webView) {
            WebKitWebInspector* inspector = webkit_web_view_get_inspector(g_webView);
            if (inspector) webkit_web_inspector_show(inspector);
        }
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_postMessage(
    JNIEnv* env, jobject, jstring message)
{
    if (!message || !g_gtkBooted || !g_gtkInitOk) return;
    std::string msgUtf8 = jstringToUtf8(env, message);
    if (msgUtf8.empty()) return;

    postUiTask([msgUtf8]() {
        postJsonMessageToWebView(msgUtf8);
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_setZoomFactor(
    JNIEnv*, jobject, jdouble zoom)
{
    double clamped = (zoom < 0.5) ? 0.5 : ((zoom > 3.0) ? 3.0 : (double)zoom);
    g_pendingZoom = clamped;
    if (!g_gtkBooted || !g_gtkInitOk) return;
    postUiTask([]() {
        applyOverlayLayoutAndScaleLocked();
        g_lastSurfW = 0;
        g_lastSurfCopy.clear();
        g_snapStill = 0;
        g_snapSkip = 0;
        g_overlayDirty = true;
        g_overlayFadeTicks = 12;
        triggerOverlaySnapshotIfNeeded(true);
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_notifyThemeChange(
    JNIEnv*, jobject, jboolean)
{
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_warmupWebView2(
    JNIEnv*, jobject, jstring)
{
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_shutdownWebView2Warmup(
    JNIEnv*, jobject)
{
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeInitGtkEarly(
    JNIEnv*, jobject)
{
    ensureGtkThreadRunning();
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeEnsureMpvLocale(
    JNIEnv*, jobject)
{
    std::setlocale(LC_NUMERIC, "C");
}

JNIEXPORT jboolean JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeIsGtkReady(
    JNIEnv*, jobject)
{
    ensureGtkThreadRunning();
    return (g_gtkBooted && g_gtkInitOk) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeGetGtkDiagnostic(
    JNIEnv* env, jobject)
{
    ensureGtkThreadRunning();
    std::lock_guard<std::mutex> lk(g_gtkLifecycleMutex);
    std::string msg = g_gtkInitDiagnostic.empty() ? "GTK initialization failed" : g_gtkInitDiagnostic;
    return env->NewStringUTF(msg.c_str());
}

JNIEXPORT jstring JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeGetOverlayDiagnostic(
    JNIEnv* env, jobject)
{
    std::string msg = getOverlayDiagnostic();
    return env->NewStringUTF(msg.c_str());
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeSetMpvLibraryPath(
    JNIEnv* env, jobject, jstring path)
{
    if (!path) return;
    std::string pathStr = jstringToUtf8(env, path);
    if (pathStr.empty()) return;
    std::lock_guard<std::mutex> lk(g_diagMutex);
    g_mpvLibraryPath = pathStr;
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeRememberXErrorHandler(
    JNIEnv*, jobject)
{
    rememberAppXErrorHandler();
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeRestoreXErrorHandler(
    JNIEnv*, jobject)
{
    restoreAppXErrorHandler();
}

JNIEXPORT jlong JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeCreateTrickplayWindow(
    JNIEnv*, jobject)
{
    if (g_shuttingDown.load()) return 0L;
    ensureGtkThreadRunning();
    if (!g_gtkInitOk) return 0L;

    struct WaitState {
        std::mutex mtx;
        std::condition_variable cv;
        bool done = false;
        jlong xid = 0L;
    };
    auto st = std::make_shared<WaitState>();

    postUiTask([st]() {
        jlong createdXid = 0L;
        if (!g_shuttingDown.load()) {
            GdkDisplay* gdkDisp = gdk_display_get_default();
            Display* dpy = (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) ? GDK_DISPLAY_XDISPLAY(gdkDisp) : nullptr;
            if (dpy) {
                gdk_x11_display_error_trap_push(gdkDisp);
                int scr = DefaultScreen(dpy);
                Window win = XCreateSimpleWindow(
                    dpy,
                    RootWindow(dpy, scr),
                    -32000,
                    -32000,
                    160,
                    90,
                    0,
                    BlackPixel(dpy, scr),
                    BlackPixel(dpy, scr));
                if (win != None) {
                    XSetWindowAttributes attrs;
                    attrs.override_redirect = True;
                    XChangeWindowAttributes(dpy, win, CWOverrideRedirect, &attrs);
                    XMapWindow(dpy, win);
                    // Synchronize window creation so libmpv's separate X11 Display sees the mapped XID immediately.
                    XSync(dpy, False);
                    createdXid = (jlong)win;
                }
                gdk_x11_display_error_trap_pop_ignored(gdkDisp);
            }
        }
        {
            std::lock_guard<std::mutex> lk(st->mtx);
            st->xid = createdXid;
            st->done = true;
        }
        st->cv.notify_all();
    });

    std::unique_lock<std::mutex> lk(st->mtx);
    st->cv.wait_for(lk, std::chrono::seconds(2), [&]() { return st->done || g_shuttingDown.load(); });
    return st->xid;
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeDestroyTrickplayWindow(
    JNIEnv*, jobject, jlong windowId)
{
    if (windowId == 0L || g_shuttingDown.load() || !g_gtkBooted || !g_gtkInitOk) return;
    postUiTask([windowId]() {
        if (g_shuttingDown.load()) return;
        GdkDisplay* gdkDisp = gdk_display_get_default();
        Display* dpy = (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) ? GDK_DISPLAY_XDISPLAY(gdkDisp) : nullptr;
        if (!dpy) return;
        gdk_x11_display_error_trap_push(gdkDisp);
        XDestroyWindow(dpy, (Window)windowId);
        XFlush(dpy);
        gdk_x11_display_error_trap_pop_ignored(gdkDisp);
        restoreAppXErrorHandler();
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeHidePlaybackWindow(
    JNIEnv*, jobject)
{
    if (!g_gtkBooted || !g_gtkInitOk || g_shuttingDown.load()) return;

    struct WaitState {
        std::mutex mtx;
        std::condition_variable cv;
        bool done = false;
    };
    auto st = std::make_shared<WaitState>();

    postUiTask([st]() {
        if (!g_shuttingDown.load() && g_videoPlug) {
            GdkDisplay* gdkDisp = gdk_display_get_default();
            const bool isX11 = gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp);
            Display* dpy = isX11 ? GDK_DISPLAY_XDISPLAY(gdkDisp) : nullptr;
            if (isX11) {
                gdk_x11_display_error_trap_push(gdkDisp);
            }
            if (dpy) {
                if (GdkWindow* pw = gtk_widget_get_window(g_videoPlug)) {
                    Window plugXid = GDK_WINDOW_XID(pw);
                    // Reparent off AWT host window and sync before removeNotify() destroys it,
                    // keeping g_videoArea valid for libmpv vo=x11 until async mpv_terminate_destroy finishes.
                    XUnmapWindow(dpy, plugXid);
                    XReparentWindow(dpy, plugXid, DefaultRootWindow(dpy), -32000, -32000);
                }
            }
            gtk_widget_hide(g_videoPlug);
            if (dpy) {
                XSync(dpy, False);
            }
            if (isX11) {
                gdk_x11_display_error_trap_pop_ignored(gdkDisp);
            }
            restoreAppXErrorHandler();
        }
        {
            std::lock_guard<std::mutex> lk(st->mtx);
            st->done = true;
        }
        st->cv.notify_all();
    });

    std::unique_lock<std::mutex> lk(st->mtx);
    st->cv.wait_for(lk, std::chrono::milliseconds(500), [&]() { return st->done || g_shuttingDown.load(); });
}

} // extern "C"
#endif
