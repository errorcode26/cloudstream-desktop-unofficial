#include "../include/player_bridge_common.h"

#ifndef _WIN32
#include <X11/Xlib.h>
#include <X11/Xatom.h>
#include <X11/Xutil.h>
#include <X11/extensions/Xcomposite.h>
#include <X11/extensions/shape.h>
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
#include <optional>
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
std::atomic<uint64_t> g_overlayActivitySeq{0};
std::atomic<bool> g_webviewReady{false};
std::atomic<bool> g_uiReady{false};
std::atomic<bool> g_overlayDirty{true};
std::atomic<bool> g_overlayActive{true};
std::atomic<bool> g_overlayCleared{false};
gint64 g_captureThroughUs = 0;  // GTK thread; keep sampling through CSS transitions.
std::atomic<int> g_snapStill{0};
std::atomic<int> g_snapSkip{0};
std::atomic<bool> g_snapshotInFlight{false};
gint64 g_snapshotStartedUs = 0;
gint64 g_lastSnapshotAttemptUs = 0;
gint64 g_snapshotRetryAfterUs = 0;
int g_snapshotTimeoutStreak = 0;
double g_lastAppliedWebZoom = -1.0;
std::atomic<bool> g_syncPollInFlight{false}; // At most one outstanding poll.
int resolveSnapshotIntervalUs() {
    static const int intervalUs = []() {
        const char* env = g_getenv("CS3_LINUX_SNAPSHOT_FPS");
        int fps = env && *env ? std::atoi(env) : 60;
        if (fps <= 0) fps = 60;
        fps = std::clamp(fps, 15, 144);
        return (int)(G_USEC_PER_SEC / fps);
    }();
    return intervalUs;
}
std::atomic<int> g_targetDisplayW{1280};
std::atomic<int> g_targetDisplayH{720};
std::atomic<bool> g_mpvSupportsOverlayScaling{true};
std::atomic<bool> g_hasMpvActive{false};
std::atomic<bool> g_useDirectCompositedOverlay{false};
std::atomic<bool> g_overlayRevealedOnScreen{false};
std::atomic<bool> g_presentationPainted{false};

// Borrowed from the in-flight SnapshotRequestCtx on the GTK thread.
GCancellable* g_snapCancellable = nullptr;
std::string g_lastSyncStateJson;
std::string g_lastSyncStatsJson;
gint64 g_lastStatsSyncUs = 0;

struct MpvSyncRequest {
    uint64_t sessionGen;
    uint64_t mpvGen;
    bool readStats;
};
std::mutex g_syncWorkerMutex;
std::condition_variable g_syncWorkerCv;
std::optional<MpvSyncRequest> g_syncRequest;
std::thread g_syncWorker;

std::mutex g_pendingUrlMutex;
std::string g_pendingUrl;
std::deque<std::string> g_pendingJsCalls;

GtkWidget* g_videoPlug = nullptr;
GtkWidget* g_videoArea = nullptr;
GdkWindow* g_snapshotInputWin = nullptr;
GtkWidget* g_overlayWindow = nullptr;
GtkWidget* g_overlayFixed = nullptr;
WebKitWebView* g_webView = nullptr;
WebKitUserContentManager* g_ucm = nullptr;
gulong g_scriptMsgSignalId = 0;

struct LinuxCursorCache {
    GdkDisplay* display = nullptr;
    GdkCursor* blank = nullptr;
    GdkCursor* pointer = nullptr;
    GdkCursor* text = nullptr;
    GdkCursor* grab = nullptr;

    void reset() {
        if (blank) { g_object_unref(blank); blank = nullptr; }
        if (pointer) { g_object_unref(pointer); pointer = nullptr; }
        if (text) { g_object_unref(text); text = nullptr; }
        if (grab) { g_object_unref(grab); grab = nullptr; }
        display = nullptr;
    }

    GdkCursor* cursorFor(GdkDisplay* dpy, const std::string& kind) {
        if (!dpy) return nullptr;
        if (dpy != display) {
            reset();
            display = dpy;
            blank = gdk_cursor_new_for_display(dpy, GDK_BLANK_CURSOR);
            pointer = gdk_cursor_new_for_display(dpy, GDK_HAND2);
            text = gdk_cursor_new_for_display(dpy, GDK_XTERM);
            grab = gdk_cursor_new_for_display(dpy, GDK_FLEUR);
        }
        if (kind == "none") return blank;
        if (kind == "pointer") return pointer;
        if (kind == "text") return text;
        if (kind == "grab") return grab;
        return nullptr;
    }
};
LinuxCursorCache g_cursorCache;
std::string g_currentCursorKind = "default";

Window g_hostXid = None;
Window g_topLevelXid = None;
bool g_x11FilterInstalled = false;
Window g_activeShieldWin = None;
Pixmap g_activeShieldPixmap = None;
int g_lastOvScreenX = -32768;
int g_lastOvScreenY = -32768;
int g_lastOvPhysW = 0;
int g_lastOvPhysH = 0;
int g_lastHostPhysW = 0;
int g_lastHostPhysH = 0;
bool g_lastHostVisibleOnScreen = false;
int g_overlayFullscreenMonitor = -1;
Window g_pipOwnerXid = None;
Atom g_pipOriginalMotifType = None;
std::vector<unsigned long> g_pipOriginalMotifHints;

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
bool g_pendingResetDiff = false;
cairo_surface_t* g_pendingSurf = nullptr;
uint64_t g_pendingSurfGen = 0;
uint64_t g_pendingSnapSeq = 0;
bool g_pendingFade = false;
int g_pendingTargetDw = 0;
int g_pendingTargetDh = 0;
cairo_surface_t* g_uploadedSurf = nullptr;
cairo_surface_t* g_uploadedSurfPrev = nullptr;

constexpr uint64_t kOverlayReplyTag = 0x6f766c79ULL; // 'ovly'
std::atomic<uint64_t> g_overlaySeqIssued{0};
std::atomic<uint64_t> g_overlaySeqDone{0};
std::atomic<uint64_t> g_overlayAsyncIssuedNs{0};
std::atomic<bool> g_overlayScalingProbed{false};

GtkWidget* g_warmupWindow = nullptr;
WebKitWebView* g_warmupView = nullptr;
WebKitUserContentManager* g_warmupUcm = nullptr;
bool g_warmupSnapshotMode = false;
guint g_warmupIdleId = 0;

inline uint64_t monotonicNowNs() {
    return (uint64_t)std::chrono::duration_cast<std::chrono::nanoseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

inline bool isOverlayCommandBusy() {
    return g_overlaySeqIssued.load() > g_overlaySeqDone.load();
}

inline void markOverlaySeqDone(uint64_t seq) {
    uint64_t cur = g_overlaySeqDone.load();
    while (cur < seq && !g_overlaySeqDone.compare_exchange_weak(cur, seq)) {}
}

gboolean onOverlayTick(GtkWidget*, GdkFrameClock*, gpointer);

void noteOverlayActivity(int animationMs = 600) {
    if (g_useDirectCompositedOverlay.load()) return;
    g_overlayActivitySeq.fetch_add(1);
    g_snapStill.store(0);
    g_snapSkip.store(0);
    g_overlayDirty.store(true);
    if (animationMs > 0) {
        g_captureThroughUs = std::max(g_captureThroughUs, g_get_monotonic_time() + animationMs * 1000);
    }
    if (!g_overlayTickId && g_videoPlug && g_webviewReady.load()) {
        g_overlayTickId = gtk_widget_add_tick_callback(g_videoPlug, onOverlayTick, nullptr, nullptr);
    }
}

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
            std::thread syncToJoin;
            {
                std::lock_guard<std::mutex> lk(g_syncWorkerMutex);
                g_syncRequest.reset();
                if (g_syncWorker.joinable()) {
                    syncToJoin = std::move(g_syncWorker);
                }
            }
            g_syncWorkerCv.notify_all();
            if (syncToJoin.joinable()) syncToJoin.join();
            std::thread overlayToJoin;
            {
                std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
                g_overlayThreadRunning = false;
                if (g_overlayThread.joinable()) {
                    overlayToJoin = std::move(g_overlayThread);
                }
            }
            g_overlayUploadCv.notify_all();
            if (overlayToJoin.joinable()) overlayToJoin.join();
        });
    });
}

bool ensureMpvSymbolsLocked() {
    if (g_mpvSymbolsReady.load()) {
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
        g_mpvSymbolsReady.store(true);
    }
    return ok;
}

bool isSurfaceFullyTransparent(const uint8_t* data, int w, int h, int stride) {
    if (!data || w <= 0 || h <= 0 || stride < w * 4) return true;
#if defined(__BYTE_ORDER__) && __BYTE_ORDER__ == __ORDER_LITTLE_ENDIAN__
    constexpr uint64_t kAlphaMask64 = 0xFF000000FF000000ULL;
    for (int y = 0; y < h; ++y) {
        const uint8_t* row = data + (size_t)y * (size_t)stride;
        int x = 0;
        for (; x + 1 < w; x += 2) {
            uint64_t pair = 0;
            std::memcpy(&pair, row + (size_t)x * 4, 8);
            if ((pair & kAlphaMask64) != 0) {
                return false;
            }
        }
        for (; x < w; ++x) {
            if (row[(size_t)x * 4 + 3] != 0) {
                return false;
            }
        }
    }
#else
    for (int y = 0; y < h; ++y) {
        const uint8_t* row = data + (size_t)y * (size_t)stride;
        for (int x = 0; x < w; ++x) {
            if (row[(size_t)x * 4 + 3] != 0) {
                return false;
            }
        }
    }
#endif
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

void applyDarkX11Background(Display* dpy, Window w, unsigned long pixel) {
    if (!dpy || w == None) return;
    XSetWindowAttributes swa = {};
    swa.background_pixel = pixel;
    swa.bit_gravity = ForgetGravity;
    XChangeWindowAttributes(dpy, w, CWBackPixel | CWBitGravity, &swa);
}

static int ignoreDarkBgXError(Display*, XErrorEvent*) {
    return 0;
}

static void applyDarkX11BackgroundTree(Display* dpy, Window w, unsigned long pixel, int depth) {
    if (!dpy || w == None || depth > 8) return;

    Window rootRet = None, parentRet = None, *children = nullptr;
    unsigned int nChildren = 0;
    const bool hasChildren = XQueryTree(dpy, w, &rootRet, &parentRet, &children, &nChildren) && children && nChildren > 0;

    // Anchor existing pixels at (0, 0) during resize so X11 does not wipe the entire frame.
    // Only set CWBackPixel on container windows (never override background_pixmap on the leaf GL canvas).
    XSetWindowAttributes swa = {};
    swa.bit_gravity = NorthWestGravity;
    unsigned long mask = CWBitGravity;
    if (depth == 0 || hasChildren) {
        swa.background_pixel = pixel;
        mask |= CWBackPixel;
    }
    XChangeWindowAttributes(dpy, w, mask, &swa);

    if (children) {
        for (unsigned int i = 0; i < nChildren; ++i) {
            applyDarkX11BackgroundTree(dpy, children[i], pixel, depth + 1);
        }
        XFree(children);
    }
}

Window resolveTopLevelWmXid(Display* dpy, Window startWin) {
    if (!dpy || startWin == None) return None;
    Window root = DefaultRootWindow(dpy);
    Atom wmState = XInternAtom(dpy, "WM_STATE", True);
    Window cur = startWin;
    Window bestWmClient = None;
    Window highestNonRoot = startWin;
    for (int depth = 0; depth < 32 && cur != None && cur != root; ++depth) {
        highestNonRoot = cur;
        if (wmState != None) {
            Atom actualType = None;
            int actualFormat = 0;
            unsigned long nItems = 0, bytesAfter = 0;
            unsigned char* prop = nullptr;
            if (XGetWindowProperty(dpy, cur, wmState, 0, 0, False, AnyPropertyType,
                                   &actualType, &actualFormat, &nItems, &bytesAfter, &prop) == Success) {
                if (prop) XFree(prop);
                if (actualType != None) {
                    bestWmClient = cur;
                }
            }
        }
        Window rootRet = None, parentRet = None, *children = nullptr;
        unsigned int nChildren = 0;
        if (!XQueryTree(dpy, cur, &rootRet, &parentRet, &children, &nChildren)) break;
        if (children) XFree(children);
        cur = parentRet;
    }
    return bestWmClient != None ? bestWmClient : highestNonRoot;
}

void enableWebKitSmoothSettings(WebKitSettings* settings, bool forceSoftwareGl) {
    if (!settings) return;
    webkit_settings_set_enable_javascript(settings, TRUE);
    webkit_settings_set_allow_file_access_from_file_urls(settings, TRUE);
    webkit_settings_set_allow_universal_access_from_file_urls(settings, TRUE);
    webkit_settings_set_enable_developer_extras(settings, TRUE);
    if (!forceSoftwareGl && !g_getenv("WEBKIT_DISABLE_COMPOSITING_MODE")) {
        webkit_settings_set_hardware_acceleration_policy(
            settings,
            WEBKIT_HARDWARE_ACCELERATION_POLICY_ALWAYS);
    }

    // Resolve WebKit >= 2.42 feature list APIs dynamically to stay compatible with Ubuntu/Debian WebKitGTK.
    void* wkHandle = dlopen("libwebkit2gtk-4.1.so.0", RTLD_LAZY | RTLD_NOLOAD);
    auto lookup = [wkHandle](const char* sym) -> void* {
        void* p = dlsym(RTLD_DEFAULT, sym);
        return (!p && wkHandle) ? dlsym(wkHandle, sym) : p;
    };
    using GetAllFeaturesFn = void* (*)();
    using FindFeatureFn = void* (*)(void*, const char*);
    using SetFeatureEnabledFn = void (*)(WebKitSettings*, void*, gboolean);
    using UnrefFeaturesFn = void (*)(void*);

    auto getAllFeatures = (GetAllFeaturesFn)lookup("webkit_settings_get_all_features");
    auto findFeature = (FindFeatureFn)lookup("webkit_feature_list_find");
    auto setFeatureEnabled = (SetFeatureEnabledFn)lookup("webkit_settings_set_feature_enabled");
    auto unrefFeatures = (UnrefFeaturesFn)lookup("webkit_feature_list_unref");
    if (!getAllFeatures || !findFeature || !setFeatureEnabled || !unrefFeatures) return;

    void* features = getAllFeatures();
    if (!features) return;
    // Unlock native high-refresh rate UI updates (120/144Hz+) when compositor supports it.
    if (void* cap60 = findFeature(features, "PreferPageRenderingUpdatesNear60FPS")) {
        setFeatureEnabled(settings, cap60, FALSE);
    }
    if (!forceSoftwareGl && !g_getenv("WEBKIT_DISABLE_COMPOSITING_MODE")) {
        if (void* forceComp = findFeature(features, "ForceCompositingMode")) {
            setFeatureEnabled(settings, forceComp, TRUE);
        }
    }
    if (void* suspendHidden = findFeature(features, "HiddenPageCSSAnimationSuspension")) {
        setFeatureEnabled(settings, suspendHidden, FALSE);
    }
    unrefFeatures(features);
}

gboolean onOverlayWindowDraw(GtkWidget*, cairo_t* cr, gpointer) {
    if (!cr) return FALSE;
    cairo_save(cr);
    cairo_set_operator(cr, CAIRO_OPERATOR_SOURCE);
    cairo_set_source_rgba(cr, 0.0, 0.0, 0.0, 0.0);
    cairo_paint(cr);
    cairo_restore(cr);
    return FALSE;
}

void setOverlayInteractiveAndVisible(Display* dpy, Window ovXid, bool visible) {
    if (!dpy || ovXid == None || !g_overlayWindow) return;
    if (visible == g_overlayRevealedOnScreen.load()) return;
    g_overlayRevealedOnScreen.store(visible);
    if (visible) {
        gtk_widget_set_opacity(g_overlayWindow, 1.0);
        XShapeCombineMask(dpy, ovXid, ShapeInput, 0, 0, None, ShapeSet);
        if (g_activeShieldWin != None) {
            XRaiseWindow(dpy, g_activeShieldWin);
        }
    } else {
        gtk_widget_set_opacity(g_overlayWindow, 0.0);
        XShapeCombineRectangles(dpy, ovXid, ShapeInput, 0, 0, nullptr, 0, ShapeSet, Unsorted);
    }
}

struct CachedXAtoms {
    Display* dpy = nullptr;
    Atom wmState = None;
    Atom wmStateFullscreen = None;
    Atom motifHints = None;
    Atom netWmMoveResize = None;
};

const CachedXAtoms& getCachedXAtoms(Display* dpy) {
    static CachedXAtoms cache;
    if (dpy && cache.dpy != dpy) {
        cache.dpy = dpy;
        cache.wmState = XInternAtom(dpy, "_NET_WM_STATE", False);
        cache.wmStateFullscreen = XInternAtom(dpy, "_NET_WM_STATE_FULLSCREEN", False);
        cache.motifHints = XInternAtom(dpy, "_MOTIF_WM_HINTS", False);
        cache.netWmMoveResize = XInternAtom(dpy, "_NET_WM_MOVERESIZE", False);
    }
    return cache;
}

bool isWindowFullscreen(Display* dpy, Window xid) {
    Atom actualType = None;
    int actualFormat = 0;
    unsigned long count = 0, bytesAfter = 0;
    unsigned char* data = nullptr;
    const CachedXAtoms& atoms = getCachedXAtoms(dpy);
    const Atom wmState = atoms.wmState;
    const Atom fullscreen = atoms.wmStateFullscreen;
    bool found = false;
    if (XGetWindowProperty(dpy, xid, wmState, 0, 64, False, XA_ATOM,
                           &actualType, &actualFormat, &count, &bytesAfter, &data) == Success &&
        actualType == XA_ATOM && actualFormat == 32 && data) {
        const auto* states = reinterpret_cast<const Atom*>(data);
        found = std::find(states, states + count, fullscreen) != states + count;
    }
    if (data) XFree(data);
    return found;
}

void syncCompositedHostGeometry(Display* dpy) {
    if (!dpy || g_hostXid == None || g_shuttingDown.load()) return;
    GdkDisplay* gdkDisp = gdk_display_get_default();
    if (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) {
        gdk_x11_display_error_trap_push(gdkDisp);
    }

    XWindowAttributes hostWa = {};
    if (!XGetWindowAttributes(dpy, g_hostXid, &hostWa)) {
        if (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) gdk_x11_display_error_trap_pop_ignored(gdkDisp);
        return;
    }

    XWindowAttributes topWa = hostWa;
    bool haveTop = (g_topLevelXid != None && XGetWindowAttributes(dpy, g_topLevelXid, &topWa) != 0);

    int screenX = 0, screenY = 0;
    Window childRet = None;
    XTranslateCoordinates(dpy, g_hostXid, DefaultRootWindow(dpy), 0, 0, &screenX, &screenY, &childRet);

    int relX = 0, relY = 0;
    if (haveTop && g_topLevelXid != g_hostXid) {
        XTranslateCoordinates(dpy, g_hostXid, g_topLevelXid, 0, 0, &relX, &relY, &childRet);
    }

    const int physW = std::max(1, hostWa.width);
    const int physH = std::max(1, hostWa.height);
    const bool hostOnScreen =
        (!haveTop || topWa.map_state == IsViewable) &&
        hostWa.map_state == IsViewable &&
        hostWa.width > 1 && hostWa.height > 1 &&
        (!haveTop || (relX >= 0 && relY >= 0 && relX < topWa.width && relY < topWa.height));
    g_lastHostVisibleOnScreen = hostOnScreen;

    GtkWidget* scaleWidget = g_overlayWindow ? g_overlayWindow : g_videoArea;
    const int gtkScale = std::max(1, querySurfaceScaleFactor(scaleWidget));
    const int areaLogicalW = std::max(1, (physW + gtkScale / 2) / gtkScale);
    const int areaLogicalH = std::max(1, (physH + gtkScale / 2) / gtkScale);

    const bool hostSizeChanged = (physW != g_lastHostPhysW || physH != g_lastHostPhysH);
    if (hostSizeChanged) {
        g_lastHostPhysW = physW;
        g_lastHostPhysH = physH;
        g_curWidth = physW;
        g_curHeight = physH;
        g_targetDisplayW.store(physW);
        g_targetDisplayH.store(physH);

        if (g_videoPlug) {
            gtk_window_resize(GTK_WINDOW(g_videoPlug), areaLogicalW, areaLogicalH);
            if (GdkWindow* pw = gtk_widget_get_window(g_videoPlug)) {
                XMoveResizeWindow(dpy, GDK_WINDOW_XID(pw), 0, 0, (unsigned int)physW, (unsigned int)physH);
            }
        }
        if (g_videoArea) {
            if (GdkWindow* aw = gtk_widget_get_window(g_videoArea)) {
                XMoveResizeWindow(dpy, GDK_WINDOW_XID(aw), 0, 0, (unsigned int)physW, (unsigned int)physH);
            }
            GtkAllocation areaAlloc = {0, 0, areaLogicalW, areaLogicalH};
            gtk_widget_size_allocate(g_videoArea, &areaAlloc);
        }
    }

    if (g_useDirectCompositedOverlay.load() && g_overlayWindow) {
        GdkWindow* ow = gtk_widget_get_window(g_overlayWindow);
        Window ovXid = ow ? GDK_WINDOW_XID(ow) : None;
        if (ovXid != None) {
            // KWin constrains managed windows to the panel's work area.
            // Fullscreen video already covers the monitor, so the transparent
            // transient must enter fullscreen in its own right as well.
            const bool hostFullscreen = hostOnScreen && haveTop && relX == 0 && relY == 0 &&
                physW == topWa.width && physH == topWa.height && isWindowFullscreen(dpy, g_topLevelXid);
            GdkScreen* overlayScreen = gtk_widget_get_screen(g_overlayWindow);
            G_GNUC_BEGIN_IGNORE_DEPRECATIONS
            const int fullscreenMonitor = hostFullscreen ? gdk_screen_get_monitor_at_point(
                overlayScreen, screenX / gtkScale + areaLogicalW / 2, screenY / gtkScale + areaLogicalH / 2) : -1;
            G_GNUC_END_IGNORE_DEPRECATIONS
            if (fullscreenMonitor != g_overlayFullscreenMonitor) {
                g_overlayFullscreenMonitor = fullscreenMonitor;
                g_lastOvPhysW = 0;
                g_lastOvPhysH = 0;
                if (fullscreenMonitor >= 0) {
                    gtk_window_fullscreen_on_monitor(GTK_WINDOW(g_overlayWindow), overlayScreen, fullscreenMonitor);
                } else {
                    gtk_window_unfullscreen(GTK_WINDOW(g_overlayWindow));
                }
            }
            const bool overlayFullscreen = hostFullscreen ||
                (gdk_window_get_state(ow) & GDK_WINDOW_STATE_FULLSCREEN);
            if (g_webView) {
                const double targetWebZoom = std::clamp(g_pendingZoom, 0.25, 3.0);
                if (hostSizeChanged) {
                    GtkAllocation webAlloc = {0, 0, areaLogicalW, areaLogicalH};
                    gtk_widget_size_allocate(GTK_WIDGET(g_webView), &webAlloc);
                }
                if (std::abs(targetWebZoom - g_lastAppliedWebZoom) > 1e-4) {
                    webkit_web_view_set_zoom_level(g_webView, targetWebZoom);
                    g_lastAppliedWebZoom = targetWebZoom;
                }
            }
            if (!overlayFullscreen && hostOnScreen && (screenX != g_lastOvScreenX || screenY != g_lastOvScreenY ||
                                 physW != g_lastOvPhysW || physH != g_lastOvPhysH)) {
                g_lastOvScreenX = screenX;
                g_lastOvScreenY = screenY;
                g_lastOvPhysW = physW;
                g_lastOvPhysH = physH;
                gtk_window_resize(GTK_WINDOW(g_overlayWindow), areaLogicalW, areaLogicalH);
                XMoveResizeWindow(dpy, ovXid, screenX, screenY, (unsigned int)physW, (unsigned int)physH);
            }
            const bool readyToReveal = hostOnScreen &&
                (g_webviewReady.load() || g_uiReady.load() || g_presentationPainted.load());
            setOverlayInteractiveAndVisible(dpy, ovXid, readyToReveal);
            if (g_activeShieldWin != None) {
                XRaiseWindow(dpy, g_activeShieldWin);
            }
        }
    }

    XFlush(dpy);
    if (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) {
        gdk_x11_display_error_trap_pop_ignored(gdkDisp);
    }
}

GdkFilterReturn onX11WindowEvent(GdkXEvent* xev, GdkEvent*, gpointer) {
    if (!xev || g_shuttingDown.load()) return GDK_FILTER_CONTINUE;
    XEvent* ev = static_cast<XEvent*>(xev);
    const Window evWin = ev->xany.window;
    if (evWin == None || (evWin != g_topLevelXid && evWin != g_hostXid)) {
        return GDK_FILTER_CONTINUE;
    }
    if (ev->type == ConfigureNotify || ev->type == MapNotify || ev->type == UnmapNotify ||
        (ev->type == PropertyNotify && evWin == g_topLevelXid &&
         ev->xproperty.atom == getCachedXAtoms(ev->xany.display).wmState)) {
        syncCompositedHostGeometry(ev->xany.display);
    }
    return GDK_FILTER_CONTINUE;
}

void applyOverlayLayoutAndScaleLocked() {
    if (g_curWidth <= 0 || g_curHeight <= 0) return;

    GdkDisplay* gdkDisp = gdk_display_get_default();
    Display* dpy = (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) ? GDK_DISPLAY_XDISPLAY(gdkDisp) : nullptr;

    if (g_useDirectCompositedOverlay.load()) {
        GtkWidget* scaleWidget = g_overlayWindow ? g_overlayWindow : g_videoArea;
        const int gtkScale = std::max(1, querySurfaceScaleFactor(scaleWidget));
        const int areaLogicalW = std::max(1, (g_curWidth + gtkScale / 2) / gtkScale);
        const int areaLogicalH = std::max(1, (g_curHeight + gtkScale / 2) / gtkScale);
        const double targetWebZoom = std::clamp(g_pendingZoom, 0.25, 3.0);

        g_targetDisplayW.store(g_curWidth);
        g_targetDisplayH.store(g_curHeight);
        g_lastHostPhysW = g_curWidth;
        g_lastHostPhysH = g_curHeight;

        if (g_videoPlug) {
            gtk_window_resize(GTK_WINDOW(g_videoPlug), areaLogicalW, areaLogicalH);
            if (GdkWindow* pw = gtk_widget_get_window(g_videoPlug)) {
                gdk_window_move_resize(pw, 0, 0, areaLogicalW, areaLogicalH);
                if (dpy) {
                    XMoveResizeWindow(dpy, GDK_WINDOW_XID(pw), 0, 0, (unsigned int)g_curWidth, (unsigned int)g_curHeight);
                }
            }
        }
        if (g_videoArea) {
            if (GdkWindow* aw = gtk_widget_get_window(g_videoArea)) {
                gdk_window_move_resize(aw, 0, 0, areaLogicalW, areaLogicalH);
                if (dpy) {
                    XMoveResizeWindow(dpy, GDK_WINDOW_XID(aw), 0, 0, (unsigned int)g_curWidth, (unsigned int)g_curHeight);
                }
            }
            GtkAllocation areaAlloc = {0, 0, areaLogicalW, areaLogicalH};
            gtk_widget_size_allocate(g_videoArea, &areaAlloc);
        }
        if (g_webView) {
            GtkAllocation alloc = {0, 0, areaLogicalW, areaLogicalH};
            gtk_widget_size_allocate(GTK_WIDGET(g_webView), &alloc);
            webkit_web_view_set_zoom_level(g_webView, targetWebZoom);
        }
        if (dpy) {
            syncCompositedHostGeometry(dpy);
        }
        return;
    }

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

    if (g_videoPlug) {
        gtk_window_resize(GTK_WINDOW(g_videoPlug), areaLogicalW, areaLogicalH);
        if (GdkWindow* pw = gtk_widget_get_window(g_videoPlug)) {
            gdk_window_move_resize(pw, 0, 0, areaLogicalW, areaLogicalH);
            if (dpy) {
                XMoveResizeWindow(dpy, GDK_WINDOW_XID(pw), 0, 0, (unsigned int)g_curWidth, (unsigned int)g_curHeight);
            }
        }
    }
    if (g_videoArea) {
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
        if (std::abs(targetWebZoom - g_lastAppliedWebZoom) > 1e-4) {
            webkit_web_view_set_zoom_level(g_webView, targetWebZoom);
            g_lastAppliedWebZoom = targetWebZoom;
        }
    }
    if (g_overlayWindow) {
        gtk_window_resize(GTK_WINDOW(g_overlayWindow), webLogicalW, webLogicalH);
        gtk_window_move(GTK_WINDOW(g_overlayWindow), -32000, -32000);
        if (GdkWindow* ow = gtk_widget_get_window(g_overlayWindow)) {
            if (dpy) {
                const int ovPhysW = std::max(1, webLogicalW * gtkScale);
                const int ovPhysH = std::max(1, webLogicalH * gtkScale);
                XMoveResizeWindow(dpy, GDK_WINDOW_XID(ow), -32000, -32000, (unsigned int)ovPhysW, (unsigned int)ovPhysH);
            } else {
                gdk_window_move_resize(ow, -32000, -32000, webLogicalW, webLogicalH);
            }
        }
    }
    if (dpy) {
        XFlush(dpy);
    }
}

void overlayBarrierLocked(mpv_handle* handle) {
    if (!isOverlayCommandBusy()) return;
    if (handle && ensureMpvSymbolsLocked()) {
        const char* noop[] = {"ignore", nullptr};
        g_mpv_command(handle, noop);
    }
    markOverlaySeqDone(g_overlaySeqIssued.load());
}

bool computeUseDirectComposited(Display* dpy, GdkScreen* screen, GdkVisual* rgbaVisual) {
    if (!dpy || !screen || !rgbaVisual) return false;
    const char* requestedMode = g_getenv("CS3_LINUX_OVERLAY_MODE");
    const bool forceSnapshotMode = requestedMode && g_ascii_strcasecmp(requestedMode, "snapshot") == 0;
    if (forceSnapshotMode || !gdk_screen_is_composited(screen)) return false;
    if (requestedMode && g_ascii_strcasecmp(requestedMode, "direct") == 0) return true;
    // A managed WebKit toplevel and the embedded mpv window are separate surfaces
    // on XWayland. Present the HTML in mpv's own frame so their stacking is atomic.
    int opcode, eventBase, errorBase;
    const bool isXWayland = XQueryExtension(dpy, "XWAYLAND", &opcode, &eventBase, &errorBase);
    return !isXWayland;
}

bool prepareWebKitCompositingEnv(bool direct) {
    // Match NuvioDesktop's stable XComposite snapshot path: disable DMABUF and
    // accelerated compositing offscreen so snapshots retain correct alpha and
    // avoid driver-specific stalls or opaque walls over mpv. Explicit user env
    // vars win because overwrite=FALSE.
    if (!direct) {
        g_setenv("WEBKIT_DISABLE_DMABUF_RENDERER", "1", FALSE);
        g_setenv("WEBKIT_DISABLE_COMPOSITING_MODE", "1", FALSE);
    }
    const char* swGlEnv = g_getenv("LIBGL_ALWAYS_SOFTWARE");
    const bool forceSoftwareGl = !direct || (swGlEnv && (
        g_ascii_strcasecmp(swGlEnv, "1") == 0 ||
        g_ascii_strcasecmp(swGlEnv, "true") == 0 ||
        g_ascii_strcasecmp(swGlEnv, "yes") == 0));
    if (forceSoftwareGl) {
        g_setenv("WEBKIT_DISABLE_COMPOSITING_MODE", "1", FALSE);
    }
    return forceSoftwareGl;
}

void overlayUploadLoop() {
    cairo_surface_t* lastComparedSurf = nullptr;
    auto resetLastCompared = [&]() {
        if (lastComparedSurf) {
            cairo_surface_destroy(lastComparedSurf);
            lastComparedSurf = nullptr;
        }
    };
    auto releaseUploadedSurfacesLocked = [&](mpv_handle* handle) {
        overlayBarrierLocked(handle);
        if (g_uploadedSurfPrev) {
            cairo_surface_destroy(g_uploadedSurfPrev);
            g_uploadedSurfPrev = nullptr;
        }
        if (g_uploadedSurf) {
            cairo_surface_destroy(g_uploadedSurf);
            g_uploadedSurf = nullptr;
        }
    };
    while (true) {
        cairo_surface_t* surf = nullptr;
        uint64_t frameGen = 0;
        uint64_t snapSeq = 0;
        bool fading = false;
        int targetDw = 0;
        int targetDh = 0;
        bool doUpload = false;
        bool doRemove = false;
        bool resetDiff = false;
        {
            std::unique_lock<std::mutex> lk(g_overlayUploadMutex);
            g_overlayUploadCv.wait(lk, []() {
                return !g_overlayThreadRunning || g_shuttingDown.load() ||
                       g_hasPendingOverlay || g_requestOverlayRemove || g_pendingResetDiff;
            });
            if (!g_overlayThreadRunning || g_shuttingDown.load()) {
                if (g_pendingSurf) {
                    cairo_surface_destroy(g_pendingSurf);
                    g_pendingSurf = nullptr;
                }
                {
                    std::lock_guard<std::mutex> mpvLk(g_mpvMutex);
                    releaseUploadedSurfacesLocked(g_mpvHandle);
                }
                resetLastCompared();
                break;
            }
            if (g_pendingResetDiff) {
                g_pendingResetDiff = false;
                resetDiff = true;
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
                snapSeq = g_pendingSnapSeq;
                fading = g_pendingFade;
                targetDw = g_pendingTargetDw;
                targetDh = g_pendingTargetDh;
                g_hasPendingOverlay = false;
                doUpload = true;
            }
        }
        if (resetDiff) {
            resetLastCompared();
        }

        if (doRemove) {
            {
                std::lock_guard<std::mutex> mpvLk(g_mpvMutex);
                overlayBarrierLocked(g_mpvHandle);
                if (g_mpvHandle && ensureMpvSymbolsLocked()) {
                    const char* rmArgs[] = {"overlay-remove", "0", nullptr};
                    g_mpv_command(g_mpvHandle, rmArgs);
                }
            }
            if (g_uploadedSurfPrev) {
                cairo_surface_destroy(g_uploadedSurfPrev);
                g_uploadedSurfPrev = nullptr;
            }
            if (g_uploadedSurf) {
                cairo_surface_destroy(g_uploadedSurf);
                g_uploadedSurf = nullptr;
            }
            resetLastCompared();
        } else if (doUpload && surf) {
            int w = cairo_image_surface_get_width(surf);
            int h = cairo_image_surface_get_height(surf);
            int stride = cairo_image_surface_get_stride(surf);
            const uint8_t* data = cairo_image_surface_get_data(surf);
            bool uploaded = false;
            bool skipReleaseCheck = false;
            if (frameGen == g_sessionGen.load() && data && w > 0 && h > 0 && stride >= w * 4) {
                const size_t totalBytes = (size_t)stride * (size_t)h;
                bool unchanged = false;
                if (lastComparedSurf) {
                    const int pw = cairo_image_surface_get_width(lastComparedSurf);
                    const int ph = cairo_image_surface_get_height(lastComparedSurf);
                    const int pStride = cairo_image_surface_get_stride(lastComparedSurf);
                    const uint8_t* prevData = cairo_image_surface_get_data(lastComparedSurf);
                    unchanged = (pw == w && ph == h && pStride == stride && prevData != nullptr &&
                                 std::memcmp(prevData, data, totalBytes) == 0);
                }
                if (unchanged) {
                    if (snapSeq == g_overlayActivitySeq.load() && !fading) {
                        int still = g_snapStill.fetch_add(1) + 1;
                        if (still >= 3) {
                            g_snapSkip.store(std::min(30, still * 2));
                        }
                    }
                    skipReleaseCheck = true;
                } else {
                    g_snapStill.store(0);
                    g_snapSkip.store(0);
                    if (!g_overlayActive.load() && !fading && isSurfaceFullyTransparent(data, w, h, stride)) {
                        {
                            std::lock_guard<std::mutex> fbLk(g_fallbackMutex);
                            if (g_fallbackSurf) {
                                cairo_surface_destroy(g_fallbackSurf);
                                g_fallbackSurf = nullptr;
                            }
                            g_fallbackGen = 0;
                        }
                        resetLastCompared();
                        if (!g_overlayCleared.exchange(true)) {
                            {
                                std::lock_guard<std::mutex> mpvLk(g_mpvMutex);
                                overlayBarrierLocked(g_mpvHandle);
                                if (g_mpvHandle && ensureMpvSymbolsLocked()) {
                                    const char* rmArgs[] = {"overlay-remove", "0", nullptr};
                                    g_mpv_command(g_mpvHandle, rmArgs);
                                }
                            }
                            if (g_uploadedSurfPrev) {
                                cairo_surface_destroy(g_uploadedSurfPrev);
                                g_uploadedSurfPrev = nullptr;
                            }
                            if (g_uploadedSurf) {
                                cairo_surface_destroy(g_uploadedSurf);
                                g_uploadedSurf = nullptr;
                            }
                        }
                        skipReleaseCheck = true;
                    } else {
                        g_overlayCleared.store(false);
                        {
                            std::lock_guard<std::mutex> fbLk(g_fallbackMutex);
                            if (g_fallbackSurf) {
                                cairo_surface_destroy(g_fallbackSurf);
                            }
                            g_fallbackSurf = cairo_surface_reference(surf);
                            g_fallbackGen = frameGen;
                        }

                        if (isOverlayCommandBusy()) {
                            if (monotonicNowNs() - g_overlayAsyncIssuedNs.load() < 250000000ULL) {
                                // Previous async overlay-add is still queued in mpv; drop this intermediate
                                // frame and preserve lastComparedSurf so the next tick captures the delta.
                                cairo_surface_destroy(surf);
                                continue;
                            }
                            std::lock_guard<std::mutex> mpvLk(g_mpvMutex);
                            overlayBarrierLocked(g_mpvHandle);
                        }

                        bool hasMpv = false;
                        {
                            std::lock_guard<std::mutex> mpvLk(g_mpvMutex);
                            if (g_mpvHandle && ensureMpvSymbolsLocked()) {
                                hasMpv = true;
                                const int finalDw = (targetDw > 0) ? targetDw : w;
                                const int finalDh = (targetDh > 0) ? targetDh : h;
                                char addrBuf[32];
                                char wBuf[16];
                                char hBuf[16];
                                char strideBuf[16];
                                char dwBuf[16];
                                char dhBuf[16];
                                std::snprintf(addrBuf, sizeof(addrBuf), "&%llu", (unsigned long long)(uintptr_t)data);
                                std::snprintf(wBuf, sizeof(wBuf), "%d", w);
                                std::snprintf(hBuf, sizeof(hBuf), "%d", h);
                                std::snprintf(strideBuf, sizeof(strideBuf), "%d", stride);
                                std::snprintf(dwBuf, sizeof(dwBuf), "%d", finalDw);
                                std::snprintf(dhBuf, sizeof(dhBuf), "%d", finalDh);
                                const bool tryScaled = g_mpvSupportsOverlayScaling.load() && (finalDw != w || finalDh != h);
                                int rc = -1;
                                bool fellBackFromScaling = false;
                                if (tryScaled && !g_overlayScalingProbed.load()) {
                                    // Probe 11-arg scaling synchronously once so libmpv < 0.39 falls back cleanly.
                                    overlayBarrierLocked(g_mpvHandle);
                                    const char* addScaledArgs[] = {
                                        "overlay-add", "0", "0", "0", addrBuf, "0", "bgra",
                                        wBuf, hBuf, strideBuf, dwBuf, dhBuf, nullptr
                                    };
                                    rc = g_mpv_command(g_mpvHandle, addScaledArgs);
                                    if (rc == -4) {
                                        g_mpvSupportsOverlayScaling.store(false);
                                        g_overlayScalingProbed.store(true);
                                        fellBackFromScaling = true;
                                        const char* addBaseArgs[] = {
                                            "overlay-add", "0", "0", "0", addrBuf, "0", "bgra",
                                            wBuf, hBuf, strideBuf, nullptr
                                        };
                                        rc = g_mpv_command(g_mpvHandle, addBaseArgs);
                                    } else if (rc >= 0) {
                                        g_overlayScalingProbed.store(true);
                                    }
                                } else {
                                    const char* addScaledArgs[] = {
                                        "overlay-add", "0", "0", "0", addrBuf, "0", "bgra",
                                        wBuf, hBuf, strideBuf, dwBuf, dhBuf, nullptr
                                    };
                                    const char* addBaseArgs[] = {
                                        "overlay-add", "0", "0", "0", addrBuf, "0", "bgra",
                                        wBuf, hBuf, strideBuf, nullptr
                                    };
                                    const char** chosenArgs = tryScaled ? addScaledArgs : addBaseArgs;
                                    if (g_mpv_command_async) {
                                        uint64_t seq = g_overlaySeqIssued.fetch_add(1) + 1;
                                        g_overlayAsyncIssuedNs.store(monotonicNowNs());
                                        uint64_t userdata = (kOverlayReplyTag << 32) | (seq & 0xffffffffULL);
                                        rc = g_mpv_command_async(g_mpvHandle, userdata, chosenArgs);
                                        if (rc < 0) {
                                            markOverlaySeqDone(seq);
                                        }
                                    } else {
                                        rc = g_mpv_command(g_mpvHandle, chosenArgs);
                                    }
                                }
                                if (fellBackFromScaling) {
                                    postUiTask([]() {
                                        applyOverlayLayoutAndScaleLocked();
                                        {
                                            std::lock_guard<std::mutex> resetLk(g_overlayUploadMutex);
                                            g_pendingResetDiff = true;
                                        }
                                        noteOverlayActivity();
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
                        if (!hasMpv) {
                            resetLastCompared();
                            lastComparedSurf = cairo_surface_reference(surf);
                            if (g_videoArea) {
                                postUiTask([]() {
                                    if (g_videoArea) gtk_widget_queue_draw(g_videoArea);
                                });
                            }
                        }
                    }
                }
            }
            if (uploaded && !skipReleaseCheck) {
                resetLastCompared();
                lastComparedSurf = cairo_surface_reference(surf);
                if (g_uploadedSurfPrev && g_uploadedSurfPrev != surf) {
                    cairo_surface_destroy(g_uploadedSurfPrev);
                }
                g_uploadedSurfPrev = g_uploadedSurf;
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
        if (!g_overlayThread.joinable()) {
            g_overlayThread = std::thread(overlayUploadLoop);
        }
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

std::string sanitizeJsonLiteralForJs(const std::string& jsonUtf8) {
    // Valid JSON is already a JS object/array literal once raw UTF-8 U+2028/U+2029 are escaped.
    std::string out;
    out.reserve(jsonUtf8.size());
    for (size_t i = 0; i < jsonUtf8.size(); ++i) {
        const unsigned char c = (unsigned char)jsonUtf8[i];
        if (c == 0xE2 && i + 2 < jsonUtf8.size() && (unsigned char)jsonUtf8[i + 1] == 0x80) {
            const unsigned char lo = (unsigned char)jsonUtf8[i + 2];
            if (lo == 0xA8) {
                out += "\\u2028";
                i += 2;
                continue;
            }
            if (lo == 0xA9) {
                out += "\\u2029";
                i += 2;
                continue;
            }
        }
        out.push_back((char)c);
    }
    return out;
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
    const bool isMetadataMsg =
        jsonUtf8.find("\"metadata_update\"") != std::string::npos ||
        jsonUtf8.find("\"metadata_source_chunk\"") != std::string::npos;
    if (isMetadataMsg) {
        LOG_TO_FILE("[NativeBridge:Linux] postJson -> metadata frame bytes=" << jsonUtf8.size()
                    << " ready=" << g_webviewReady.load());
    }
    // Do not reset idle snapshot backoff on periodic state_update payloads;
    // visual mutations in the controls overlay signal overlay_dirty explicitly.
    if (isMetadataMsg || jsonUtf8.find("\"state_update\"") == std::string::npos) {
        noteOverlayActivity(0);
    }
    size_t firstNonWs = 0;
    while (firstNonWs < jsonUtf8.size() &&
           (jsonUtf8[firstNonWs] == ' ' || jsonUtf8[firstNonWs] == '\t' ||
            jsonUtf8[firstNonWs] == '\n' || jsonUtf8[firstNonWs] == '\r')) {
        ++firstNonWs;
    }
    const bool isJsonLiteral = firstNonWs < jsonUtf8.size() &&
        (jsonUtf8[firstNonWs] == '{' || jsonUtf8[firstNonWs] == '[');
    std::string js;
    if (isJsonLiteral) {
        std::string safeExpr = sanitizeJsonLiteralForJs(jsonUtf8);
        js =
            "try{"
            "if(window.chrome&&window.chrome.webview&&window.chrome.webview.__dispatchFromNative){"
            "window.chrome.webview.__dispatchFromNative(" + safeExpr + ");"
            "}"
            "}catch(e){"
            "if(window.chrome&&window.chrome.webview){"
            "window.chrome.webview.postMessage(JSON.stringify({type:'clientError',value:'dispatchFromNative err: '+(e&&(e.stack||e.message)||String(e))}));"
            "}"
            "}";
    } else {
        gchar* b64 = g_base64_encode((const guchar*)jsonUtf8.data(), (gsize)jsonUtf8.size());
        if (!b64) return;
        js =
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
    }
    evalJsInWebView(js);
}

struct SnapshotRequestCtx {
    uint64_t generation = 0;
    uint64_t activitySeq = 0;
    bool fading = false;
    GCancellable* cancellable = nullptr;
};

void triggerOverlaySnapshotIfNeeded(bool force);

void onSnapshotReady(GObject* sourceObject, GAsyncResult* res, gpointer userData) {
    std::unique_ptr<SnapshotRequestCtx> ctx((SnapshotRequestCtx*)userData);
    const uint64_t expectedGen = ctx ? ctx->generation : 0;
    const uint64_t snapSeq = ctx ? ctx->activitySeq : 0;
    const bool currentRequest = ctx && g_snapCancellable == ctx->cancellable;
    if (currentRequest) {
        g_snapCancellable = nullptr;
        g_snapshotInFlight = false;
    }
    if (ctx) g_object_unref(ctx->cancellable);

    GError* err = nullptr;
    cairo_surface_t* surf = webkit_web_view_get_snapshot_finish(WEBKIT_WEB_VIEW(sourceObject), res, &err);
    if (!currentRequest || g_shuttingDown.load() || expectedGen != g_sessionGen.load() ||
        WEBKIT_WEB_VIEW(sourceObject) != g_webView) {
        if (surf) cairo_surface_destroy(surf);
        g_clear_error(&err);
        return;
    }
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
    g_snapshotTimeoutStreak = 0;
    g_snapshotRetryAfterUs = 0;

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
            {
                std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
                if (g_pendingSurf) {
                    cairo_surface_destroy(g_pendingSurf);
                }
                g_pendingSurf = surf;
                g_pendingSurfGen = expectedGen;
                g_pendingSnapSeq = snapSeq;
                g_pendingFade = ctx->fading;
                g_pendingTargetDw = g_targetDisplayW.load();
                g_pendingTargetDh = g_targetDisplayH.load();
                g_requestOverlayRemove = false;
                g_hasPendingOverlay = true;
            }
            g_overlayUploadCv.notify_one();
            return;
        }
    }
    cairo_surface_destroy(surf);
}

void triggerOverlaySnapshotIfNeeded(bool force) {
    if (g_useDirectCompositedOverlay.load() || g_shuttingDown.load() || !g_webView || !g_webviewReady.load()) return;

    const gint64 nowUs = g_get_monotonic_time();
    if (g_snapshotInFlight.load()) {
        if (nowUs - g_snapshotStartedUs < G_USEC_PER_SEC) return;
        g_snapshotTimeoutStreak = std::min(g_snapshotTimeoutStreak + 1, 5);
        const gint64 backoffUs = std::min<gint64>(
            G_USEC_PER_SEC * 2,
            (G_USEC_PER_SEC / 8) * (1 << (g_snapshotTimeoutStreak - 1)));
        g_snapshotRetryAfterUs = nowUs + backoffUs;
        LOG_TO_FILE("[NativeBridge:Linux] WebKitGTK snapshot watchdog timed out (streak="
                    << g_snapshotTimeoutStreak << ", backoffMs=" << (backoffUs / 1000)
                    << "); cancelling in-flight capture");
        if (g_snapCancellable) {
            GCancellable* c = g_snapCancellable;
            g_snapCancellable = nullptr;
            g_object_ref(c);
            g_cancellable_cancel(c);
            g_object_unref(c);
        }
        g_snapshotInFlight = false;
        g_overlayDirty = true;
        return;
    }
    if (!force && g_snapshotRetryAfterUs != 0 && nowUs < g_snapshotRetryAfterUs) {
        return;
    }

    const bool active = g_overlayActive.load();
    const bool dirty = g_overlayDirty.load();
    if (!force && !active && !g_captureThroughUs && !dirty) return;
    const bool fading = nowUs < g_captureThroughUs;
    if (!fading) g_captureThroughUs = 0;
    // Pace snapshots evenly (default 60 fps, override with CS3_LINUX_SNAPSHOT_FPS)
    // so software WebKitGTK has breathing room between frames for CSS animations and input.
    if (!force && g_lastSnapshotAttemptUs != 0 &&
        (nowUs - g_lastSnapshotAttemptUs) < resolveSnapshotIntervalUs()) {
        return;
    }
    if (!force && !dirty && !fading) {
        int skip = g_snapSkip.load();
        while (skip > 0 && !g_snapSkip.compare_exchange_weak(skip, skip - 1)) {}
        if (skip > 0) {
            return;
        }
    }
    g_overlayDirty = false;
    g_lastSnapshotAttemptUs = nowUs;
    g_snapshotStartedUs = nowUs;
    g_snapshotInFlight = true;

    GCancellable* cancellable = g_cancellable_new();
    g_snapCancellable = cancellable;
    auto* ctx = new SnapshotRequestCtx{
        g_sessionGen.load(),
        g_overlayActivitySeq.load(),
        fading,
        cancellable,
    };

    webkit_web_view_get_snapshot(
        g_webView,
        WEBKIT_SNAPSHOT_REGION_VISIBLE,
        WEBKIT_SNAPSHOT_OPTIONS_TRANSPARENT_BACKGROUND,
        cancellable,
        onSnapshotReady,
        ctx);
}

gboolean onOverlayTick(GtkWidget*, GdkFrameClock*, gpointer) {
    if (g_shuttingDown.load() || g_useDirectCompositedOverlay.load() ||
        (!g_overlayActive.load() && !g_captureThroughUs && !g_overlayDirty.load() && !g_snapshotInFlight.load())) {
        g_overlayTickId = 0;
        return G_SOURCE_REMOVE;
    }
    if (g_webView && g_webviewReady.load()) {
        const int pendingSkip = g_snapSkip.load();
        const bool needFrameClock =
            !g_useDirectCompositedOverlay.load() ? false :
            ((g_overlayActive.load() && pendingSkip <= 2) ||
             g_captureThroughUs != 0 ||
             g_overlayDirty.load());
        if (needFrameClock && g_overlayWindow) {
            if (GdkFrameClock* fc = gtk_widget_get_frame_clock(g_overlayWindow)) {
                gdk_frame_clock_request_phase(fc, GDK_FRAME_CLOCK_PHASE_UPDATE);
            }
        }
        triggerOverlaySnapshotIfNeeded(false);
    }
    return G_SOURCE_CONTINUE;
}

void mpvSyncWorkerLoop() {
    uint64_t cachedSessionGen = 0;
    uint64_t cachedMpvGen = 0;
    std::string cachedStateJson;
    std::string cachedStatsJson;
    for (;;) {
        MpvSyncRequest request;
        {
            std::unique_lock<std::mutex> lk(g_syncWorkerMutex);
            g_syncWorkerCv.wait(lk, []() {
                return g_shuttingDown.load() || g_syncRequest.has_value();
            });
            if (g_shuttingDown.load()) return;
            request = *g_syncRequest;
            g_syncRequest.reset();
        }

        if (request.sessionGen != cachedSessionGen || request.mpvGen != cachedMpvGen) {
            cachedSessionGen = request.sessionGen;
            cachedMpvGen = request.mpvGen;
            cachedStateJson.clear();
            cachedStatsJson.clear();
        }

        bool dismissProbing = false;
        std::string stateJson;
        std::string statsJson;
        {
            // Keep libmpv property reads off GTK's frame clock.
            std::lock_guard<std::mutex> lk(g_mpvMutex);
            if (!g_shuttingDown.load() && request.sessionGen == g_sessionGen.load() &&
                request.mpvGen == g_mpvSyncGeneration.load() && g_mpvHandle && ensureMpvSymbolsLocked()) {
                stateJson = buildMpvSyncPayloadsLocked(&dismissProbing, request.readStats ? &statsJson : nullptr);
            }
        }

        const bool stateChanged = !stateJson.empty() && stateJson != cachedStateJson;
        const bool statsChanged = request.readStats && !statsJson.empty() && statsJson != cachedStatsJson;
        if (stateChanged) cachedStateJson = stateJson;
        if (statsChanged) cachedStatsJson = statsJson;

        if (!dismissProbing && !stateChanged && !statsChanged) {
            g_syncPollInFlight.store(false);
            continue;
        }

        std::string stateToSend = stateChanged ? std::move(stateJson) : std::string();
        std::string statsToSend = statsChanged ? std::move(statsJson) : std::string();
        postUiTask([request, dismissProbing, stateChanged, statsChanged,
                    stateToSend = std::move(stateToSend), statsToSend = std::move(statsToSend)]() {
            g_syncPollInFlight.store(false);
            if (request.sessionGen != g_sessionGen.load() || request.mpvGen != g_mpvSyncGeneration.load() ||
                !g_webviewReady.load() || !g_webView || !g_hasMpvActive.load()) return;
            if (dismissProbing) {
                noteOverlayActivity();
                evalJsInWebView("window.__dismissProbingOverlay && window.__dismissProbingOverlay()");
            }
            if (stateChanged && stateToSend != g_lastSyncStateJson) {
                g_lastSyncStateJson = stateToSend;
                postJsonMessageToWebView(stateToSend);
            }
            if (g_statsVisible && statsChanged) {
                g_lastStatsSyncUs = g_get_monotonic_time();
                if (statsToSend != g_lastSyncStatsJson) {
                    g_lastSyncStatsJson = statsToSend;
                    postJsonMessageToWebView(statsToSend);
                }
            }
        });
    }
}

gboolean onMpvSyncTick(gpointer) {
    if (g_shuttingDown.load()) return G_SOURCE_REMOVE;
    if (g_webviewReady.load() && g_webView && g_hasMpvActive.load() && !g_syncPollInFlight.load()) {
        const bool readStats = g_statsVisible &&
            (g_get_monotonic_time() - g_lastStatsSyncUs >= 500 * 1000);
        {
            std::lock_guard<std::mutex> lk(g_syncWorkerMutex);
            if (g_shuttingDown.load()) return G_SOURCE_REMOVE;
            if (!g_syncWorker.joinable()) g_syncWorker = std::thread(mpvSyncWorkerLoop);
            g_syncPollInFlight.store(true);
            g_syncRequest = MpvSyncRequest{g_sessionGen.load(), g_mpvSyncGeneration.load(), readStats};
        }
        g_syncWorkerCv.notify_one();
    }
    return G_SOURCE_CONTINUE;
}

gboolean onReadyFallbackTimeout(gpointer) {
    g_readyFallbackTimerId = 0;
    if (g_shuttingDown.load()) return G_SOURCE_REMOVE;
    if (g_webviewReady.load()) {
        g_uiReady = true;
        g_overlayDirty = true;
        if (g_useDirectCompositedOverlay.load()) {
            GdkDisplay* gd = gdk_display_get_default();
            if (gd && GDK_IS_X11_DISPLAY(gd)) {
                syncCompositedHostGeometry(GDK_DISPLAY_XDISPLAY(gd));
            }
        } else {
            triggerOverlaySnapshotIfNeeded(true);
        }
    }
    return G_SOURCE_REMOVE;
}

void applyLinuxCursorOnGtkThread(const std::string& rawKind, bool force = false);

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
    if (evType == "presentation_painted") {
        g_presentationPainted.store(true);
        if (g_useDirectCompositedOverlay.load()) {
            GdkDisplay* gd = gdk_display_get_default();
            if (gd && GDK_IS_X11_DISPLAY(gd)) {
                syncCompositedHostGeometry(GDK_DISPLAY_XDISPLAY(gd));
            }
        }
    }
    if (evType == "cursor_state") {
        const std::string cursorVal = extractSimpleJsonStringField(jsonUtf8, "value");
        applyLinuxCursorOnGtkThread(cursorVal, false);
        return;
    }
    if (evType == "overlay_dirty") {
        noteOverlayActivity(260);
        return;
    }
    if (evType == "overlay_active") {
        const std::string activeVal = extractSimpleJsonStringField(jsonUtf8, "value");
        const bool nextActive = (activeVal == "true") ||
            (jsonUtf8.find("\"active\":true") != std::string::npos);
        if (nextActive) {
            g_overlayActive = true;
            g_overlayCleared = false;
            noteOverlayActivity();
            if (!g_useDirectCompositedOverlay.load()) {
                triggerOverlaySnapshotIfNeeded(true);
            }
        } else {
            g_overlayActive = false;
            noteOverlayActivity(720);
        }
        return;
    }

    if (jsonUtf8.find("\"metadata_applied\"") != std::string::npos ||
        jsonUtf8.find("\"metadata_source_chunk_applied\"") != std::string::npos ||
        jsonUtf8.find("\"clientError\"") != std::string::npos ||
        jsonUtf8.find("\"ui_ready\"") != std::string::npos) {
        LOG_TO_FILE("[NativeBridge:Linux] js->native: " << jsonUtf8.substr(0, 240));
    }

    if (evType != "clientLog") {
        noteOverlayActivity(0);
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
        noteOverlayActivity(650);
        if (g_useDirectCompositedOverlay.load()) {
            GdkDisplay* gd = gdk_display_get_default();
            if (gd && GDK_IS_X11_DISPLAY(gd)) {
                syncCompositedHostGeometry(GDK_DISPLAY_XDISPLAY(gd));
            }
        } else {
            triggerOverlaySnapshotIfNeeded(true);
        }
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
        noteOverlayActivity(650);
        if (!g_useDirectCompositedOverlay.load()) {
            triggerOverlaySnapshotIfNeeded(true);
        }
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

std::string normalizeCursorKind(const std::string& kind) {
    if (kind == "none" || kind == "pointer" || kind == "text" || kind == "grab") return kind;
    return "default";
}

void applyLinuxCursorOnGtkThread(const std::string& rawKind, bool force) {
    if (g_shuttingDown.load()) return;
    const std::string kind = normalizeCursorKind(rawKind);
    if (!force && kind == g_currentCursorKind) return;
    g_currentCursorKind = kind;

    GdkDisplay* gdkDisp = gdk_display_get_default();
    if (!gdkDisp) return;
    GdkCursor* cursor = g_cursorCache.cursorFor(gdkDisp, kind);
    const bool isX11 = GDK_IS_X11_DISPLAY(gdkDisp);
    if (isX11) {
        gdk_x11_display_error_trap_push(gdkDisp);
    }

    if (g_snapshotInputWin) {
        gdk_window_set_cursor(g_snapshotInputWin, cursor);
    }
    if (g_videoArea) {
        if (GdkWindow* aw = gtk_widget_get_window(g_videoArea)) {
            gdk_window_set_cursor(aw, cursor);
        }
    }
    if (g_videoPlug) {
        if (GdkWindow* pw = gtk_widget_get_window(g_videoPlug)) {
            gdk_window_set_cursor(pw, cursor);
        }
    }
    if (g_useDirectCompositedOverlay.load() && g_overlayWindow) {
        if (GdkWindow* ow = gtk_widget_get_window(g_overlayWindow)) {
            gdk_window_set_cursor(ow, (kind == "none") ? cursor : nullptr);
        }
    }

    if (isX11) {
        if (Display* dpy = GDK_DISPLAY_XDISPLAY(gdkDisp)) {
            XFlush(dpy);
        }
        gdk_x11_display_error_trap_pop_ignored(gdkDisp);
    }
}

void installSnapshotInputWindow(GtkWidget* area) {
    // mpv creates a native child of the drawing area. Keep a separate input-only
    // sibling above it so HTML receives pointer input even while mpv is rendering.
    GdkWindow* video = gtk_widget_get_window(area);
    GdkWindowAttr attr = {};
    attr.window_type = GDK_WINDOW_CHILD;
    attr.wclass = GDK_INPUT_ONLY;
    attr.width = gdk_window_get_width(video);
    attr.height = gdk_window_get_height(video);
    attr.event_mask = gtk_widget_get_events(area);
    GdkWindow* input = gdk_window_new(gdk_window_get_parent(video), &attr, GDK_WA_X | GDK_WA_Y);
    gdk_window_ensure_native(input);
    gtk_widget_register_window(area, input);
    gdk_window_show(input);
    g_snapshotInputWin = input;
    applyLinuxCursorOnGtkThread(g_currentCursorKind, true);
    g_signal_connect(area, "size-allocate", G_CALLBACK(+[](GtkWidget*, GtkAllocation* size, gpointer win) {
        gdk_window_move_resize(GDK_WINDOW(win), size->x, size->y, size->width, size->height);
    }), input);
    g_signal_connect(area, "unrealize", G_CALLBACK(+[](GtkWidget* widget, gpointer win) {
        if (g_snapshotInputWin == GDK_WINDOW(win)) {
            g_snapshotInputWin = nullptr;
        }
        gtk_widget_unregister_window(widget, GDK_WINDOW(win));
        gdk_window_destroy(GDK_WINDOW(win));
    }), input);
}

void focusSnapshotInput(guint32 timestamp) {
    GdkWindow* plug = g_videoPlug ? gtk_widget_get_window(g_videoPlug) : nullptr;
    if (!plug || !gdk_window_is_viewable(plug)) return;
    // GTK sees a popup, but the video plug is an X11 child of the AWT canvas.
    // Give it X input focus so its key handlers can forward shortcuts to WebKit.
    GdkDisplay* display = gdk_window_get_display(plug);
    gdk_x11_display_error_trap_push(display);
    XSetInputFocus(GDK_DISPLAY_XDISPLAY(display), GDK_WINDOW_XID(plug), RevertToParent, timestamp);
    gdk_x11_display_error_trap_pop_ignored(display);
}

bool handleLinuxOverlaySideButton(GdkEvent* event) {
    if (!event) return false;
    const bool isSidePress = (event->type == GDK_BUTTON_PRESS);
    const bool isSideMultiOrRelease =
        (event->type == GDK_2BUTTON_PRESS ||
         event->type == GDK_3BUTTON_PRESS ||
         event->type == GDK_BUTTON_RELEASE);
    if (!isSidePress && !isSideMultiOrRelease) return false;

    const guint btn = event->button.button;
    // X11 / GDK extra mouse buttons: 8 = thumb Back (X1), 9 = thumb Forward (X2)
    if (btn != 8 && btn != 9) return false;

    if (isSidePress) {
        if (!g_useDirectCompositedOverlay.load()) {
            focusSnapshotInput(event->button.time);
        }
        evalJsInWebView(
            btn == 8
                ? "window.__cs3MouseSideSeek&&window.__cs3MouseSideSeek(-1)"
                : "window.__cs3MouseSideSeek&&window.__cs3MouseSideSeek(1)");
        noteOverlayActivity();
    }
    return true;
}

gboolean onForwardPointerOrScrollEvent(GtkWidget*, GdkEvent* event, gpointer) {
    if (!g_webView || !event) return FALSE;
    if (handleLinuxOverlaySideButton(event)) {
        return TRUE;
    }
    if (event->type == GDK_MOTION_NOTIFY &&
        (event->motion.state & (GDK_BUTTON1_MASK | GDK_BUTTON2_MASK | GDK_BUTTON3_MASK)) == 0) {
        static uint64_t s_lastMotionFwdNs = 0;
        static double s_lastMotionX = -1e9;
        static double s_lastMotionY = -1e9;
        const uint64_t nowNs = monotonicNowNs();
        const double dx = event->motion.x - s_lastMotionX;
        const double dy = event->motion.y - s_lastMotionY;
        if ((nowNs - s_lastMotionFwdNs) < 4000000ULL && (dx * dx + dy * dy) < 9.0) {
            return FALSE;
        }
        s_lastMotionFwdNs = nowNs;
        s_lastMotionX = event->motion.x;
        s_lastMotionY = event->motion.y;
    }
    GdkWindow* targetWin = gtk_widget_get_window(GTK_WIDGET(g_webView));
    if (!targetWin) return FALSE;
    if (event->type == GDK_BUTTON_PRESS && !g_useDirectCompositedOverlay.load()) {
        focusSnapshotInput(event->button.time);
    }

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
    noteOverlayActivity();
    return FALSE;
}

gboolean onPlugKeyPress(GtkWidget* srcWidget, GdkEventKey* event, gpointer) {
    if (!event) return FALSE;
    bool isCtrl = (event->state & GDK_CONTROL_MASK) != 0;
    if (isCtrl && (event->keyval == GDK_KEY_plus || event->keyval == GDK_KEY_equal ||
                   event->keyval == GDK_KEY_minus || event->keyval == GDK_KEY_0 ||
                   event->keyval == GDK_KEY_KP_0 || event->keyval == GDK_KEY_KP_Add ||
                   event->keyval == GDK_KEY_KP_Subtract)) {
        return TRUE;
    }
    if (event->keyval == GDK_KEY_F1) {
        evalJsInWebView("window.openShortcutsModal && window.openShortcutsModal()");
        noteOverlayActivity();
        return TRUE;
    }
    if (event->keyval == GDK_KEY_Escape && g_webView && g_webviewReady.load() && g_uiReady.load()) {
        const bool pip = g_pipOwnerXid != None && g_pipOwnerXid == g_topLevelXid;
        evalJsInWebView(pip ? "window.__handleNativeEscape('togglePip')" : "window.__handleNativeEscape('close')");
        noteOverlayActivity();
        return TRUE;
    }
    if (g_pipOwnerXid != None && g_pipOwnerXid == g_topLevelXid &&
        (event->keyval == GDK_KEY_Escape || event->keyval == GDK_KEY_F11)) {
        dispatchPlayerEventUtf8("{\"type\":\"togglePip\",\"value\":\"\"}");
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
    if (srcWidget != g_overlayWindow && g_webView) {
        GdkWindow* targetWin = gtk_widget_get_window(GTK_WIDGET(g_webView));
        if (targetWin) {
            GdkEvent* copy = gdk_event_copy((GdkEvent*)event);
            if (copy->any.window) g_object_unref(copy->any.window);
            copy->any.window = (GdkWindow*)g_object_ref(targetWin);
            gtk_widget_event(GTK_WIDGET(g_webView), copy);
            gdk_event_free(copy);
            noteOverlayActivity();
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
    g_captureThroughUs = 0;
    g_snapStill = 0;
    g_snapSkip = 0;
    g_snapshotInFlight = false;
    g_overlayRevealedOnScreen = false;
    g_presentationPainted = false;
    g_useDirectCompositedOverlay = false;
    g_snapshotInputWin = nullptr;
    g_currentCursorKind = "default";
    g_lastOvScreenX = -32768;
    g_lastOvScreenY = -32768;
    g_lastOvPhysW = 0;
    g_lastOvPhysH = 0;
    g_lastHostPhysW = 0;
    g_lastHostPhysH = 0;
    g_lastHostVisibleOnScreen = false;
    g_overlayFullscreenMonitor = -1;
    if (g_x11FilterInstalled) {
        gdk_window_remove_filter(nullptr, onX11WindowEvent, nullptr);
        g_x11FilterInstalled = false;
    }
    g_hostXid = None;
    g_topLevelXid = None;
    if (g_snapCancellable) {
        GCancellable* c = g_snapCancellable;
        g_snapCancellable = nullptr;
        g_object_ref(c);
        g_cancellable_cancel(c);
        g_object_unref(c);
    }
    g_lastSyncStateJson.clear();
    g_lastSyncStatsJson.clear();
    g_lastStatsSyncUs = 0;
    g_lastSnapshotAttemptUs = 0;
    g_snapshotRetryAfterUs = 0;
    g_snapshotTimeoutStreak = 0;
    g_lastAppliedWebZoom = -1.0;
    g_syncPollInFlight.store(false);
    g_pendingJsCalls.clear();

    if (g_syncTimerId != 0) {
        g_source_remove(g_syncTimerId);
        g_syncTimerId = 0;
    }
    if (g_overlayTickId != 0) {
        if (g_videoPlug) gtk_widget_remove_tick_callback(g_videoPlug, g_overlayTickId);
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
        g_pendingResetDiff = true;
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
  if (window.__cs3SnapshotOverlayMode && document.documentElement) {
    document.documentElement.classList.add('cs3-linux-snapshot-mode');
  }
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

std::string buildDocumentStartShimScript(bool snapshotMode) {
    std::string script = snapshotMode
        ? "window.__cs3SnapshotOverlayMode = true;\n"
        : "window.__cs3SnapshotOverlayMode = false;\n";
    script += WEBVIEW2_SHIM_SCRIPT;
    return script;
}

void destroyWarmupOnGtkThread() {
    if (g_warmupIdleId != 0) {
        g_source_remove(g_warmupIdleId);
        g_warmupIdleId = 0;
    }
    GdkDisplay* gdkDisp = gdk_display_get_default();
    if (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) {
        gdk_x11_display_error_trap_push(gdkDisp);
    }
    if (!g_shuttingDown.load()) {
        if (GtkWidget* w = g_warmupWindow) {
            g_warmupWindow = nullptr;
            g_warmupView = nullptr;
            gtk_widget_destroy(w);
        }
    } else {
        g_warmupWindow = nullptr;
        g_warmupView = nullptr;
    }
    if (g_warmupUcm) {
        g_object_unref(g_warmupUcm);
        g_warmupUcm = nullptr;
    }
    g_warmupSnapshotMode = false;
    if (g_shuttingDown.load()) {
        g_cursorCache.reset();
    }
    if (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) {
        gdk_x11_display_error_trap_pop_ignored(gdkDisp);
    }
}

void ensureWarmWebViewOnGtkThread() {
    if (g_shuttingDown.load() || g_warmupView || g_webView) return;
    GdkDisplay* gdkDisp = gdk_display_get_default();
    Display* dpy = (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) ? GDK_DISPLAY_XDISPLAY(gdkDisp) : nullptr;
    if (!dpy) return;
    GdkScreen* screen = gdk_screen_get_default();
    GdkVisual* rgbaVisual = screen ? gdk_screen_get_rgba_visual(screen) : nullptr;
    const bool useDirectComposited = computeUseDirectComposited(dpy, screen, rgbaVisual);
    const bool forceSoftwareGl = prepareWebKitCompositingEnv(useDirectComposited);

    WebKitUserContentManager* ucm = webkit_user_content_manager_new();
    webkit_user_content_manager_register_script_message_handler(ucm, "cs3");
    std::string shimSrc = buildDocumentStartShimScript(!useDirectComposited);
    WebKitUserScript* shim = webkit_user_script_new(
        shimSrc.c_str(),
        WEBKIT_USER_CONTENT_INJECT_ALL_FRAMES,
        WEBKIT_USER_SCRIPT_INJECT_AT_DOCUMENT_START,
        nullptr,
        nullptr);
    webkit_user_content_manager_add_script(ucm, shim);
    webkit_user_script_unref(shim);

    WebKitWebContext* sharedCtx = getSharedControlsContext();
    WebKitSettings* settings = webkit_settings_new();
    enableWebKitSmoothSettings(settings, forceSoftwareGl);
    WebKitWebView* view = WEBKIT_WEB_VIEW(g_object_new(
        WEBKIT_TYPE_WEB_VIEW,
        "web-context", sharedCtx,
        "user-content-manager", ucm,
        "settings", settings,
        nullptr));
    g_object_unref(settings);

    GdkRGBA transparent = {0.0, 0.0, 0.0, 0.0};
    webkit_web_view_set_background_color(view, &transparent);

    GtkWidget* win = gtk_window_new(GTK_WINDOW_POPUP);
    gtk_window_set_decorated(GTK_WINDOW(win), FALSE);
    gtk_window_set_accept_focus(GTK_WINDOW(win), FALSE);
    gtk_window_set_skip_taskbar_hint(GTK_WINDOW(win), TRUE);
    gtk_window_set_skip_pager_hint(GTK_WINDOW(win), TRUE);
    gtk_widget_set_app_paintable(win, TRUE);
    if (rgbaVisual) {
        gtk_widget_set_visual(win, rgbaVisual);
    }
    gtk_window_move(GTK_WINDOW(win), -32000, -32000);
    gtk_window_resize(GTK_WINDOW(win), 1, 1);
    gtk_container_add(GTK_CONTAINER(win), GTK_WIDGET(view));
    g_signal_connect(win, "destroy", G_CALLBACK(+[](GtkWidget* w, gpointer) {
        if (g_warmupWindow == w) {
            g_warmupWindow = nullptr;
            g_warmupView = nullptr;
        }
    }), nullptr);
    gtk_widget_realize(win);
    gtk_widget_realize(GTK_WIDGET(view));

    // Pre-boot WebKitWebProcess + WebKitNetworkProcess + JS/CSS layout engine while idle.
    webkit_web_view_load_html(
        view,
        "<!DOCTYPE html><html><body style='background:transparent;margin:0'></body></html>",
        "file:///");

    g_warmupWindow = win;
    g_warmupView = view;
    g_warmupUcm = ucm;
    g_warmupSnapshotMode = !useDirectComposited;
    LOG_TO_FILE("[NativeBridge:Linux] Pre-warmed WebKitGTK controls renderer (snapshotMode="
                << g_warmupSnapshotMode << ")");
}

gboolean onIdleWarmupCallback(gpointer) {
    g_warmupIdleId = 0;
    ensureWarmWebViewOnGtkThread();
    return G_SOURCE_REMOVE;
}

void scheduleWarmupOnGtkThread() {
    if (g_shuttingDown.load() || g_warmupIdleId != 0 || g_warmupView || g_webView) return;
    g_warmupIdleId = g_idle_add(onIdleWarmupCallback, nullptr);
}

void sendNetWmFullscreen(Window xid, bool fullscreen) {
    if (!xid) return;
    GdkDisplay* gdkDisp = gdk_display_get_default();
    if (!gdkDisp || !GDK_IS_X11_DISPLAY(gdkDisp)) return;
    Display* dpy = GDK_DISPLAY_XDISPLAY(gdkDisp);
    if (!dpy) return;

    const CachedXAtoms& atoms = getCachedXAtoms(dpy);
    Atom wmState = atoms.wmState;
    Atom wmFs = atoms.wmStateFullscreen;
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

void setPipWindowChrome(Window xid, bool enabled) {
    GdkDisplay* gd = gdk_display_get_default();
    if (xid == None || !gd || !GDK_IS_X11_DISPLAY(gd)) return;
    Display* dpy = GDK_DISPLAY_XDISPLAY(gd);
    const Atom motifHints = getCachedXAtoms(dpy).motifHints;
    gdk_x11_display_error_trap_push(gd);
    if (enabled && g_pipOwnerXid == None) {
        int format = 0;
        unsigned long count = 0, bytesAfter = 0;
        unsigned char* data = nullptr;
        Atom actualType = None;
        if (XGetWindowProperty(dpy, xid, motifHints, 0, 5, False, AnyPropertyType,
                               &actualType, &format, &count, &bytesAfter, &data) == Success &&
            (actualType == None || (format == 32 && bytesAfter == 0))) {
            g_pipOwnerXid = xid;
            g_pipOriginalMotifType = actualType;
            g_pipOriginalMotifHints.clear();
            if (data && count) {
                const auto* hints = reinterpret_cast<const unsigned long*>(data);
                g_pipOriginalMotifHints.assign(hints, hints + count);
            }
            std::vector<unsigned long> borderlessHints = g_pipOriginalMotifHints;
            borderlessHints.resize(5, 0);
            borderlessHints[0] |= 2; // MWM_HINTS_DECORATIONS
            borderlessHints[2] = 0;
            XChangeProperty(dpy, xid, motifHints, motifHints, 32, PropModeReplace,
                            reinterpret_cast<unsigned char*>(borderlessHints.data()), 5);
        }
        if (data) XFree(data);
    } else if (!enabled && xid == g_pipOwnerXid) {
        if (g_pipOriginalMotifType != None) {
            XChangeProperty(dpy, xid, motifHints, g_pipOriginalMotifType, 32, PropModeReplace,
                            reinterpret_cast<unsigned char*>(g_pipOriginalMotifHints.data()),
                            static_cast<int>(g_pipOriginalMotifHints.size()));
        } else {
            XDeleteProperty(dpy, xid, motifHints);
        }
        g_pipOwnerXid = None;
        g_pipOriginalMotifType = None;
        g_pipOriginalMotifHints.clear();
    }
    if (xid == g_topLevelXid && g_useDirectCompositedOverlay.load() && g_overlayWindow) {
        gtk_window_set_keep_above(GTK_WINDOW(g_overlayWindow), enabled);
    }
    XFlush(dpy);
    gdk_x11_display_error_trap_pop_ignored(gd);
}

void beginWindowMoveResize(Window xid, int direction) {
    GdkDisplay* gd = gdk_display_get_default();
    if (xid == None || xid != g_pipOwnerXid || direction < 0 || direction > 8 ||
        !gd || !GDK_IS_X11_DISPLAY(gd)) return;
    Display* dpy = GDK_DISPLAY_XDISPLAY(gd);
    const Window root = DefaultRootWindow(dpy);
    Window rootRet, childRet;
    int rootX, rootY, winX, winY;
    unsigned int mask;
    if (!XQueryPointer(dpy, root, &rootRet, &childRet, &rootX, &rootY, &winX, &winY, &mask) ||
        !(mask & Button1Mask)) return;

    // Release the WebKit pointer grab before handing the drag to the WM.
    XUngrabPointer(dpy, CurrentTime);
    XEvent ev = {};
    ev.xclient.type = ClientMessage;
    ev.xclient.window = xid;
    ev.xclient.message_type = getCachedXAtoms(dpy).netWmMoveResize;
    ev.xclient.format = 32;
    ev.xclient.data.l[0] = rootX;
    ev.xclient.data.l[1] = rootY;
    ev.xclient.data.l[2] = direction;
    ev.xclient.data.l[3] = Button1;
    ev.xclient.data.l[4] = 1; // application request
    XSendEvent(dpy, root, False, SubstructureRedirectMask | SubstructureNotifyMask, &ev);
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
    g_hasMpvActive.store(true);
    if (!g_gtkBooted || !g_gtkInitOk) return;
    postUiTask([]() {
        if (g_syncTimerId == 0) {
            g_syncTimerId = g_timeout_add(100, onMpvSyncTick, nullptr);
        }
        g_lastSyncStateJson.clear();
        g_lastSyncStatsJson.clear();
        if (g_useDirectCompositedOverlay.load()) {
            return;
        }
        cairo_surface_t* cachedRef = nullptr;
        const uint64_t curGen = g_sessionGen.load();
        {
            std::lock_guard<std::mutex> fbLk(g_fallbackMutex);
            if (g_fallbackGen == curGen && g_fallbackSurf) {
                cachedRef = cairo_surface_reference(g_fallbackSurf);
            }
        }
        {
            std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
            g_pendingResetDiff = true;
            if (cachedRef) {
                if (g_pendingSurf) {
                    cairo_surface_destroy(g_pendingSurf);
                }
                g_pendingSurf = cachedRef;
                g_pendingSurfGen = curGen;
                g_pendingSnapSeq = g_overlayActivitySeq.load();
                g_pendingFade = g_get_monotonic_time() < g_captureThroughUs;
                g_pendingTargetDw = g_targetDisplayW.load();
                g_pendingTargetDh = g_targetDisplayH.load();
                g_requestOverlayRemove = false;
                g_hasPendingOverlay = true;
                g_overlayCleared = false;
            }
        }
        g_overlayUploadCv.notify_one();
        noteOverlayActivity();
        triggerOverlaySnapshotIfNeeded(true);
    });
}

void onMpvSyncWillStopLocked(mpv_handle* handle) {
    overlayBarrierLocked(handle);
    // Keep sequence counters monotonic across mpv instances so stale async replies
    // from a torn-down handle can never underflow g_overlaySeqDone past g_overlaySeqIssued.
    const uint64_t issued = g_overlaySeqIssued.load();
    markOverlaySeqDone(issued);
    g_overlayAsyncIssuedNs.store(0);
    g_overlayScalingProbed.store(false);
}

void onMpvSyncStopped() {
    g_hasMpvActive.store(false);
    if (!g_gtkBooted || !g_gtkInitOk) return;
    postUiTask([]() {
        if (g_hasMpvActive.load()) return;
        if (g_syncTimerId != 0) {
            g_source_remove(g_syncTimerId);
            g_syncTimerId = 0;
        }
        if (g_useDirectCompositedOverlay.load()) {
            if (g_videoArea) {
                gtk_widget_queue_draw(g_videoArea);
            }
            return;
        }
        {
            std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
            g_pendingResetDiff = true;
        }
        if (g_videoArea) {
            gtk_widget_queue_draw(g_videoArea);
        }
        noteOverlayActivity();
        triggerOverlaySnapshotIfNeeded(true);
    });
}

gboolean onVideoAreaDraw(GtkWidget* widget, cairo_t* cr, gpointer) {
    if (!cr) return TRUE;
    if (g_hasMpvActive.load()) {
        // Avoid painting solid black over libmpv's active EGL/X11 swapchain surface on expose.
        return TRUE;
    }

    cairo_set_source_rgb(cr, 0.0, 0.0, 0.0);
    cairo_paint(cr);
    if (g_useDirectCompositedOverlay.load()) {
        return TRUE;
    }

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
    g_snapshotTimeoutStreak = 0;
    g_snapshotRetryAfterUs = 0;
    ensureGtkThreadRunning();
    if (!g_gtkInitOk) {
        std::lock_guard<std::mutex> gtkLk(g_gtkLifecycleMutex);
        std::string msg = g_gtkInitDiagnostic.empty() ? "gtk_init_check failed" : g_gtkInitDiagnostic;
        setOverlayDiagnostic(msg);
        LOG_TO_FILE("[NativeBridge:Linux] " << msg << "; cannot initialize playback overlay");
        return 0L;
    }

    struct InitWaitState {
        std::mutex mtx;
        std::condition_variable cv;
        bool done = false;
        jlong resultVideoXid = 0L;
    };
    auto waitState = std::make_shared<InitWaitState>();
    int safeW = (width > 0) ? (int)width : 1280;
    int safeH = (height > 0) ? (int)height : 720;

    postUiTask([waitState, hostHwndPtr, safeW, safeH]() mutable {
        destroySessionOnGtkThread();
        g_acceptUiTasks = true;
        GdkDisplay* gdkDisp = gdk_display_get_default();
        Display* dpy = (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) ? GDK_DISPLAY_XDISPLAY(gdkDisp) : nullptr;
        if (!dpy) {
            std::string msg = "GTK initialized without an active X11 display (GDK_BACKEND=x11 / XWayland required)";
            LOG_TO_FILE("[NativeBridge:Linux] " << msg);
            setOverlayDiagnostic(msg);
            {
                std::lock_guard<std::mutex> lk(waitState->mtx);
                waitState->done = true;
            }
            waitState->cv.notify_all();
            return;
        }
        GdkScreen* screen = gdk_screen_get_default();
        GdkVisual* rgbaVisual = screen ? gdk_screen_get_rgba_visual(screen) : nullptr;
        const bool useDirectComposited = computeUseDirectComposited(dpy, screen, rgbaVisual);

        if (!useDirectComposited) {
            int compEventBase = 0, compErrorBase = 0;
            if (!XCompositeQueryExtension(dpy, &compEventBase, &compErrorBase)) {
                std::string msg = "X11 XComposite extension unavailable on active display; offscreen player overlay cannot render";
                LOG_TO_FILE("[NativeBridge:Linux] " << msg);
                setOverlayDiagnostic(msg);
                {
                    std::lock_guard<std::mutex> lk(waitState->mtx);
                    waitState->done = true;
                }
                waitState->cv.notify_all();
                return;
            }
            ensureOverlayThreadStarted();
        }
        g_useDirectCompositedOverlay.store(useDirectComposited);
        g_hostXid = (Window)hostHwndPtr;
        g_topLevelXid = resolveTopLevelWmXid(dpy, g_hostXid);
        applyDarkX11Background(dpy, g_hostXid, BlackPixel(dpy, DefaultScreen(dpy)));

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
        g_lastHostPhysW = safeW;
        g_lastHostPhysH = safeH;
        g_sessionGen.fetch_add(1);
        g_overlayActive = true;
        g_overlayCleared = false;
        g_captureThroughUs = g_get_monotonic_time() + 600000;
        g_snapStill = 0;
        g_snapSkip = 0;
        g_overlayDirty = true;
        g_overlayActivitySeq.fetch_add(1);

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
        // Keep size_request at 1x1 so shrinking the host window never gets blocked by GTK min-size constraints.
        gtk_widget_set_size_request(g_videoPlug, 1, 1);
        gtk_widget_set_size_request(g_videoArea, 1, 1);
        gtk_window_resize(GTK_WINDOW(g_videoPlug), safeW, safeH);
        gtk_widget_realize(g_videoPlug);
        gtk_widget_realize(g_videoArea);

        GdkWindow* plugGdkWin = gtk_widget_get_window(g_videoPlug);
        // The reparented popup has no window manager to acknowledge X11 frame sync.
        if (!useDirectComposited && plugGdkWin) {
            gdk_x11_window_set_frame_sync_enabled(plugGdkWin, FALSE);
        }
        GdkWindow* videoGdkWin = gtk_widget_get_window(g_videoArea);
        Window plugXid = plugGdkWin ? GDK_WINDOW_XID(plugGdkWin) : 0;
        Window videoXid = videoGdkWin ? GDK_WINDOW_XID(videoGdkWin) : 0;
        if (!plugXid || !videoXid) {
            std::string msg = "GTK video surface realization failed (plugXid or videoXid is 0)";
            LOG_TO_FILE("[NativeBridge:Linux] " << msg);
            setOverlayDiagnostic(msg);
            destroySessionOnGtkThread();
            {
                std::lock_guard<std::mutex> lk(waitState->mtx);
                waitState->done = true;
            }
            waitState->cv.notify_all();
            return;
        }
        applyDarkX11Background(dpy, plugXid, BlackPixel(dpy, DefaultScreen(dpy)));
        applyDarkX11Background(dpy, videoXid, BlackPixel(dpy, DefaultScreen(dpy)));
        if (dpy && plugXid) {
            XReparentWindow(dpy, plugXid, (Window)hostHwndPtr, 0, 0);
            XMoveResizeWindow(dpy, plugXid, 0, 0, (unsigned int)safeW, (unsigned int)safeH);
        }
        if (dpy && videoXid) {
            XMoveResizeWindow(dpy, videoXid, 0, 0, (unsigned int)safeW, (unsigned int)safeH);
        }
        gtk_widget_show_all(g_videoPlug);
        if (!useDirectComposited) {
            installSnapshotInputWindow(g_videoArea);
        }
        if (dpy && plugXid) {
            XMapRaised(dpy, plugXid);
            XMapSubwindows(dpy, plugXid);
            // Synchronize X11 mapping before libmpv receives videoXid so vo=x11/egl never sees an unmapped window.
            XSync(dpy, False);
        }

        const bool forceSoftwareGl = prepareWebKitCompositingEnv(useDirectComposited);

        // WebKitGTK controls overlay (direct composited window on composited desktops, or XComposite snapshot fallback).
        bool adoptedWarmView = false;
        const bool wantSnapshotMode = !useDirectComposited;
        if (g_warmupView && g_warmupUcm) {
            if (g_warmupSnapshotMode == wantSnapshotMode) {
                g_ucm = g_warmupUcm;
                g_webView = g_warmupView;
                g_warmupUcm = nullptr;
                g_warmupView = nullptr;
                g_object_ref(g_webView);
                if (g_warmupWindow) {
                    gtk_container_remove(GTK_CONTAINER(g_warmupWindow), GTK_WIDGET(g_webView));
                    gtk_widget_destroy(g_warmupWindow);
                    g_warmupWindow = nullptr;
                }
                g_warmupSnapshotMode = false;
    if (g_shuttingDown.load()) {
        g_cursorCache.reset();
    }
                adoptedWarmView = true;
            } else {
                destroyWarmupOnGtkThread();
            }
        }
        if (g_warmupIdleId != 0) {
            g_source_remove(g_warmupIdleId);
            g_warmupIdleId = 0;
        }

        if (!adoptedWarmView) {
            g_ucm = webkit_user_content_manager_new();
            webkit_user_content_manager_register_script_message_handler(g_ucm, "cs3");

            std::string shimSrc = buildDocumentStartShimScript(wantSnapshotMode);
            WebKitUserScript* shim = webkit_user_script_new(
                shimSrc.c_str(),
                WEBKIT_USER_CONTENT_INJECT_ALL_FRAMES,
                WEBKIT_USER_SCRIPT_INJECT_AT_DOCUMENT_START,
                nullptr,
                nullptr);
            webkit_user_content_manager_add_script(g_ucm, shim);
            webkit_user_script_unref(shim);

            WebKitWebContext* sharedCtx = getSharedControlsContext();
            WebKitSettings* settings = webkit_settings_new();
            enableWebKitSmoothSettings(settings, forceSoftwareGl);
            g_webView = WEBKIT_WEB_VIEW(g_object_new(
                WEBKIT_TYPE_WEB_VIEW,
                "web-context", sharedCtx,
                "user-content-manager", g_ucm,
                "settings", settings,
                nullptr));
            g_object_unref(settings);

            GdkRGBA transparent = {0.0, 0.0, 0.0, 0.0};
            webkit_web_view_set_background_color(g_webView, &transparent);
        }

        g_scriptMsgSignalId = g_signal_connect(
            g_ucm, "script-message-received::cs3", G_CALLBACK(onScriptMessageReceived), nullptr);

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
                if (error && (g_error_matches(error, WEBKIT_NETWORK_ERROR, WEBKIT_NETWORK_ERROR_CANCELLED) ||
                              g_error_matches(error, G_IO_ERROR, G_IO_ERROR_CANCELLED))) {
                    return FALSE;
                }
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
        g_signal_connect(
            GTK_WIDGET(g_webView),
            "button-press-event",
            G_CALLBACK(+[](GtkWidget*, GdkEventButton* ev, gpointer) -> gboolean {
                return g_useDirectCompositedOverlay.load() && handleLinuxOverlaySideButton((GdkEvent*)ev) ? TRUE : FALSE;
            }),
            nullptr);
        g_signal_connect(
            GTK_WIDGET(g_webView),
            "button-release-event",
            G_CALLBACK(+[](GtkWidget*, GdkEventButton* ev, gpointer) -> gboolean {
                return g_useDirectCompositedOverlay.load() && handleLinuxOverlaySideButton((GdkEvent*)ev) ? TRUE : FALSE;
            }),
            nullptr);

        if (useDirectComposited) {
            g_overlayWindow = gtk_window_new(GTK_WINDOW_TOPLEVEL);
            gtk_window_set_decorated(GTK_WINDOW(g_overlayWindow), FALSE);
            gtk_window_set_accept_focus(GTK_WINDOW(g_overlayWindow), TRUE);
            gtk_window_set_skip_taskbar_hint(GTK_WINDOW(g_overlayWindow), TRUE);
            gtk_window_set_skip_pager_hint(GTK_WINDOW(g_overlayWindow), TRUE);
            if (g_pipOwnerXid == g_topLevelXid) gtk_window_set_keep_above(GTK_WINDOW(g_overlayWindow), TRUE);
            // Utility windows are ineligible for fullscreen in KWin. Keep a
            // normal, undecorated transient with taskbar and pager entries disabled.
            gtk_window_set_type_hint(GTK_WINDOW(g_overlayWindow), GDK_WINDOW_TYPE_HINT_NORMAL);
            gtk_widget_set_app_paintable(g_overlayWindow, TRUE);
            gtk_widget_set_visual(g_overlayWindow, rgbaVisual);
            gtk_widget_set_size_request(g_overlayWindow, 1, 1);
            gtk_widget_set_size_request(GTK_WIDGET(g_webView), 1, 1);

            g_signal_connect(g_overlayWindow, "draw", G_CALLBACK(onOverlayWindowDraw), nullptr);
            g_signal_connect(g_overlayWindow, "window-state-event", G_CALLBACK(+[](GtkWidget*, GdkEventWindowState* ev, gpointer) -> gboolean {
                if (ev->changed_mask & GDK_WINDOW_STATE_FULLSCREEN) {
                    // The window manager restores the old bounds asynchronously.
                    // Reapply the current canvas bounds after that transition.
                    g_lastOvPhysW = 0;
                    g_lastOvPhysH = 0;
                    GdkDisplay* gd = gdk_display_get_default();
                    if (gd && GDK_IS_X11_DISPLAY(gd)) syncCompositedHostGeometry(GDK_DISPLAY_XDISPLAY(gd));
                }
                return FALSE;
            }), nullptr);
            g_signal_connect(g_overlayWindow, "key-press-event", G_CALLBACK(onPlugKeyPress), nullptr);
            g_signal_connect(g_overlayWindow, "button-press-event", G_CALLBACK(+[](GtkWidget*, GdkEventButton*, gpointer) -> gboolean {
                if (g_webView && gtk_widget_get_realized(GTK_WIDGET(g_webView))) {
                    gtk_widget_grab_focus(GTK_WIDGET(g_webView));
                }
                return FALSE;
            }), nullptr);
            g_signal_connect(g_overlayWindow, "destroy", G_CALLBACK(+[](GtkWidget* w, gpointer) {
                if (g_overlayWindow == w) {
                    g_overlayWindow = nullptr;
                    g_overlayFixed = nullptr;
                    g_webView = nullptr;
                }
            }), nullptr);

            gtk_container_add(GTK_CONTAINER(g_overlayWindow), GTK_WIDGET(g_webView));
            if (adoptedWarmView) g_object_unref(g_webView);
            gtk_window_resize(GTK_WINDOW(g_overlayWindow), safeW, safeH);
            gtk_widget_realize(g_overlayWindow);
            GdkWindow* overlayGdkWin = gtk_widget_get_window(g_overlayWindow);
            if (overlayGdkWin) {
                gdk_window_set_event_compression(overlayGdkWin, FALSE);
                Window ovXid = GDK_WINDOW_XID(overlayGdkWin);
                applyDarkX11Background(dpy, ovXid, 0);
                XSetTransientForHint(dpy, ovXid, g_topLevelXid ? g_topLevelXid : g_hostXid);
                // Keep hidden & click-through until host SwingPanel moves onto screen and WebKit is ready.
                gtk_widget_set_opacity(g_overlayWindow, 0.0);
                XShapeCombineRectangles(dpy, ovXid, ShapeInput, 0, 0, nullptr, 0, ShapeSet, Unsorted);
            }
            gtk_widget_show_all(g_overlayWindow);
            if (GdkWindow* wvWin = gtk_widget_get_window(GTK_WIDGET(g_webView))) {
                gdk_window_set_event_compression(wvWin, FALSE);
            }
        } else {
            g_overlayWindow = gtk_window_new(GTK_WINDOW_POPUP);
            gtk_window_set_decorated(GTK_WINDOW(g_overlayWindow), FALSE);
            gtk_window_set_accept_focus(GTK_WINDOW(g_overlayWindow), FALSE);
            gtk_window_set_skip_taskbar_hint(GTK_WINDOW(g_overlayWindow), TRUE);
            gtk_window_set_skip_pager_hint(GTK_WINDOW(g_overlayWindow), TRUE);
            gtk_widget_set_app_paintable(g_overlayWindow, TRUE);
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
            if (adoptedWarmView) g_object_unref(g_webView);
            gtk_container_add(GTK_CONTAINER(g_overlayWindow), g_overlayFixed);
            gtk_window_move(GTK_WINDOW(g_overlayWindow), -32000, -32000);
            gtk_widget_realize(g_overlayWindow);
            GdkWindow* overlayGdkWin = gtk_widget_get_window(g_overlayWindow);
            if (overlayGdkWin) {
                gdk_window_set_event_compression(overlayGdkWin, FALSE);
                if (GDK_IS_X11_WINDOW(overlayGdkWin)) {
                    gdk_x11_window_set_frame_sync_enabled(overlayGdkWin, FALSE);
                }
                // A running compositor already redirects root children. Requesting
                // manual redirection again causes BadAccess on KWin/XWayland.
                if (!screen || !gdk_screen_is_composited(screen)) {
                    XCompositeRedirectWindow(dpy, GDK_WINDOW_XID(overlayGdkWin), CompositeRedirectManual);
                    XFlush(dpy);
                }
            }
            gtk_widget_show_all(g_overlayWindow);
            if (GdkWindow* wvWin = gtk_widget_get_window(GTK_WIDGET(g_webView))) {
                gdk_window_set_event_compression(wvWin, FALSE);
            }
        }

        // Preserve AWT's existing X11 masks while subscribing GTK's filter to StructureNotify on host & frame.
        auto ensureStructureMask = [dpy](Window target) {
            if (!dpy || target == None) return;
            XWindowAttributes wa = {};
            if (XGetWindowAttributes(dpy, target, &wa)) {
                XSelectInput(dpy, target, wa.your_event_mask | StructureNotifyMask |
                    (target == g_topLevelXid ? PropertyChangeMask : 0));
            }
        };
        gdk_x11_display_error_trap_push(gdkDisp);
        ensureStructureMask(g_hostXid);
        if (g_topLevelXid != None && g_topLevelXid != g_hostXid) {
            ensureStructureMask(g_topLevelXid);
        }
        gdk_x11_display_error_trap_pop_ignored(gdkDisp);
        if (!g_x11FilterInstalled) {
            gdk_window_add_filter(nullptr, onX11WindowEvent, nullptr);
            g_x11FilterInstalled = true;
        }

        applyOverlayLayoutAndScaleLocked();
        rememberAppXErrorHandler();
        g_readyFallbackTimerId = g_timeout_add(2500, onReadyFallbackTimeout, nullptr);

        std::string urlToLoad;
        {
            std::lock_guard<std::mutex> urlLk(g_pendingUrlMutex);
            urlToLoad.swap(g_pendingUrl);
        }
        if (!urlToLoad.empty()) {
            webkit_web_view_load_uri(g_webView, urlToLoad.c_str());
        }

        waitState->resultVideoXid = (jlong)videoXid;
        LOG_TO_FILE("[NativeBridge:Linux] Initialized WebKitGTK "
                    << (useDirectComposited ? "composited overlay" : "snapshot overlay-add")
                    << " bridge (adopted=" << adoptedWarmView
                    << ", hostXid=" << hostHwndPtr
                    << ", topXid=" << g_topLevelXid
                    << ", videoXid=" << waitState->resultVideoXid << ")");
        {
            std::lock_guard<std::mutex> lk(waitState->mtx);
            waitState->done = true;
        }
        waitState->cv.notify_all();
    });

    std::unique_lock<std::mutex> waitLk(waitState->mtx);
    if (!waitState->cv.wait_for(waitLk, std::chrono::seconds(5), [&]() { return waitState->done; })) {
        std::string msg = "Timed out waiting 5s for GTK3/WebKitGTK overlay initialization";
        LOG_TO_FILE("[NativeBridge:Linux] " << msg);
        setOverlayDiagnostic(msg);
        return 0L;
    }
    return waitState->resultVideoXid;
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
    struct DoneState {
        std::mutex mtx;
        std::condition_variable cv;
        bool done = false;
    };
    auto doneState = std::make_shared<DoneState>();
    postUiTask([doneState]() {
        destroySessionOnGtkThread();
        scheduleWarmupOnGtkThread();
        {
            std::lock_guard<std::mutex> lk(doneState->mtx);
            doneState->done = true;
        }
        doneState->cv.notify_all();
    });
    std::unique_lock<std::mutex> lk(doneState->mtx);
    doneState->cv.wait_for(lk, std::chrono::seconds(3), [&]() { return doneState->done || g_shuttingDown.load(); });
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
    JNIEnv*, jobject, jlong hwndPtr, jboolean enable)
{
    if (!g_gtkBooted || !g_gtkInitOk || hwndPtr == 0) return;
    postUiTask([hwndPtr, enable]() {
        setPipWindowChrome((Window)hwndPtr, enable == JNI_TRUE);
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_resizeWebView(
    JNIEnv*, jobject, jint width, jint height)
{
    if (!g_gtkBooted || !g_gtkInitOk || width <= 0 || height <= 0) return;
    postUiTask([width, height]() {
        g_curWidth = (int)width;
        g_curHeight = (int)height;
        applyOverlayLayoutAndScaleLocked();
        if (!g_useDirectCompositedOverlay.load()) {
            {
                std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
                g_pendingResetDiff = true;
            }
            noteOverlayActivity();
            triggerOverlaySnapshotIfNeeded(true);
        }
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_focusWebView(
    JNIEnv*, jobject)
{
    if (!g_gtkBooted || !g_gtkInitOk || g_shuttingDown.load()) return;
    postUiTask([]() {
        if (g_useDirectCompositedOverlay.load() && g_overlayWindow && g_overlayRevealedOnScreen.load()) {
            if (g_webView && gtk_widget_get_realized(GTK_WIDGET(g_webView))) {
                gtk_widget_grab_focus(GTK_WIDGET(g_webView));
            }
            if (GdkWindow* ow = gtk_widget_get_window(g_overlayWindow)) {
                gdk_window_focus(ow, GDK_CURRENT_TIME);
            }
            return;
        }
        if (g_videoPlug && gtk_widget_get_realized(g_videoPlug)) {
            gtk_widget_grab_focus(g_videoPlug);
        }
        if (g_webView && gtk_widget_get_realized(GTK_WIDGET(g_webView))) {
            gtk_widget_grab_focus(GTK_WIDGET(g_webView));
        }
        // In snapshot mode the offscreen WebKit widget must not take X input focus
        // away from the visible video plug that forwards its key events.
        if (!g_useDirectCompositedOverlay.load()) {
            focusSnapshotInput(GDK_CURRENT_TIME);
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
        {
            std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
            g_pendingResetDiff = true;
        }
        noteOverlayActivity();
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
    if (g_shuttingDown.load()) return;
    ensureGtkThreadRunning();
    if (!g_gtkInitOk) return;
    postUiTask([]() {
        ensureWarmWebViewOnGtkThread();
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_shutdownWebView2Warmup(
    JNIEnv*, jobject)
{
    if (!g_gtkBooted || !g_gtkInitOk) return;
    struct DoneState {
        std::mutex mtx;
        std::condition_variable cv;
        bool done = false;
    };
    auto doneState = std::make_shared<DoneState>();
    postUiTask([doneState]() {
        destroyWarmupOnGtkThread();
        {
            std::lock_guard<std::mutex> lk(doneState->mtx);
            doneState->done = true;
        }
        doneState->cv.notify_all();
    });
    std::unique_lock<std::mutex> lk(doneState->mtx);
    doneState->cv.wait_for(lk, std::chrono::milliseconds(500), [&]() { return doneState->done || g_shuttingDown.load(); });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeInitGtkEarly(
    JNIEnv*, jobject)
{
    ensureGtkThreadRunning();
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeWarmupOverlay(
    JNIEnv*, jobject)
{
    if (g_shuttingDown.load()) return;
    ensureGtkThreadRunning();
    if (!g_gtkInitOk) return;
    postUiTask([]() {
        ensureWarmWebViewOnGtkThread();
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeShutdownOverlayWarmup(
    JNIEnv*, jobject)
{
    if (!g_gtkBooted || !g_gtkInitOk) return;
    struct DoneState {
        std::mutex mtx;
        std::condition_variable cv;
        bool done = false;
    };
    auto doneState = std::make_shared<DoneState>();
    postUiTask([doneState]() {
        destroyWarmupOnGtkThread();
        {
            std::lock_guard<std::mutex> lk(doneState->mtx);
            doneState->done = true;
        }
        doneState->cv.notify_all();
    });
    std::unique_lock<std::mutex> lk(doneState->mtx);
    doneState->cv.wait_for(lk, std::chrono::milliseconds(500), [&]() { return doneState->done || g_shuttingDown.load(); });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeOnMpvCommandReply(
    JNIEnv*, jobject, jlong replyUserdata)
{
    const uint64_t ud = static_cast<uint64_t>(replyUserdata);
    if ((ud >> 32) == kOverlayReplyTag) {
        uint64_t issued = g_overlaySeqIssued.load();
        uint64_t seq = (issued & ~0xffffffffULL) | (ud & 0xffffffffULL);
        if (seq > issued) {
            if (issued < 0x100000000ULL) return;
            seq -= 0x100000000ULL;
        }
        markOverlaySeqDone(seq);
    }
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeBeginWindowMoveResize(
    JNIEnv*, jobject, jlong ownerXid, jint direction)
{
    if (!g_gtkBooted || !g_gtkInitOk || ownerXid == 0) return;
    postUiTask([ownerXid, direction]() {
        beginWindowMoveResize((Window)ownerXid, direction);
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeApplyDarkBackground(
    JNIEnv*, jobject, jlong ownerXid)
{
    if (ownerXid == 0) return;
    Display* dpy = XOpenDisplay(nullptr);
    if (!dpy) return;
    static std::mutex s_darkBgMutex;
    std::lock_guard<std::mutex> lock(s_darkBgMutex);
    auto prevHandler = XSetErrorHandler(ignoreDarkBgXError);
    unsigned long black = BlackPixel(dpy, DefaultScreen(dpy));
    applyDarkX11BackgroundTree(dpy, (Window)ownerXid, black, 0);
    XSync(dpy, False);
    XSetErrorHandler(prevHandler);
    XCloseDisplay(dpy);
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
        if (!g_shuttingDown.load() && (g_videoPlug || g_overlayWindow)) {
            GdkDisplay* gdkDisp = gdk_display_get_default();
            const bool isX11 = gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp);
            Display* dpy = isX11 ? GDK_DISPLAY_XDISPLAY(gdkDisp) : nullptr;
            if (isX11) {
                gdk_x11_display_error_trap_push(gdkDisp);
            }
            if (g_overlayWindow) {
                if (dpy) {
                    if (GdkWindow* ow = gtk_widget_get_window(g_overlayWindow)) {
                        setOverlayInteractiveAndVisible(dpy, GDK_WINDOW_XID(ow), false);
                    }
                }
                gtk_widget_hide(g_overlayWindow);
            }
            if (g_videoPlug) {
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
            }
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

JNIEXPORT jlong JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeCreateOverlayShield(
    JNIEnv* env, jobject, jlong ownerXid, jint relX, jint relY, jint width, jint height, jintArray argbPixels)
{
    if (ownerXid == 0 || width <= 0 || height <= 0 || !argbPixels || g_shuttingDown.load()) {
        return 0L;
    }
    const jsize expectedCount = (jsize)((int64_t)width * (int64_t)height);
    if (env->GetArrayLength(argbPixels) < expectedCount) {
        return 0L;
    }

    ensureGtkThreadRunning();
    if (!g_gtkInitOk) return 0L;

    std::vector<uint32_t> pixels((size_t)expectedCount);
    env->GetIntArrayRegion(argbPixels, 0, expectedCount, reinterpret_cast<jint*>(pixels.data()));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return 0L;
    }

    struct ShieldWait {
        std::mutex mtx;
        std::condition_variable cv;
        bool done = false;
        bool cancelled = false;
        Window shield = None;
    };
    auto st = std::make_shared<ShieldWait>();

    postUiTask([st, ownerWin = (Window)ownerXid, relX, relY, w = (int)width, h = (int)height,
                buf = std::move(pixels)]() {
        {
            std::lock_guard<std::mutex> lk(st->mtx);
            if (st->cancelled) {
                st->done = true;
                st->cv.notify_all();
                return;
            }
        }
        GdkDisplay* gdkDisp = gdk_display_get_default();
        Display* dpy = (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) ? GDK_DISPLAY_XDISPLAY(gdkDisp) : nullptr;
        if (dpy && !g_shuttingDown.load()) {
            gdk_x11_display_error_trap_push(gdkDisp);
            XWindowAttributes ownerWa = {};
            if (XGetWindowAttributes(dpy, ownerWin, &ownerWa) && ownerWa.map_state == IsViewable) {
                if (g_activeShieldWin != None) {
                    XDestroyWindow(dpy, g_activeShieldWin);
                    g_activeShieldWin = None;
                }
                if (g_activeShieldPixmap != None) {
                    XFreePixmap(dpy, g_activeShieldPixmap);
                    g_activeShieldPixmap = None;
                }

                const int scrIdx = DefaultScreen(dpy);
                Window root = DefaultRootWindow(dpy);
                Visual* vis = DefaultVisual(dpy, scrIdx);
                const int depth = DefaultDepth(dpy, scrIdx);
                Colormap cmap = DefaultColormap(dpy, scrIdx);

                Pixmap pix = XCreatePixmap(dpy, root, (unsigned int)w, (unsigned int)h, (unsigned int)depth);
                XImage* ximg = pix != None
                    ? XCreateImage(dpy, vis, (unsigned int)depth, ZPixmap, 0, nullptr,
                                   (unsigned int)w, (unsigned int)h, 32, 0)
                    : nullptr;
                if (ximg) {
                    ximg->data = (char*)std::calloc((size_t)ximg->bytes_per_line, (size_t)h);
                }
                if (pix != None && ximg && ximg->data) {
                    const bool fastBgrx =
                        ximg->bits_per_pixel == 32 &&
                        ximg->byte_order == LSBFirst &&
                        ximg->red_mask == 0xFF0000UL &&
                        ximg->green_mask == 0xFF00UL &&
                        ximg->blue_mask == 0xFFUL;
                    if (fastBgrx) {
                        for (int y = 0; y < h; ++y) {
                            auto* dst = reinterpret_cast<uint32_t*>(ximg->data + (size_t)y * (size_t)ximg->bytes_per_line);
                            const uint32_t* src = buf.data() + (size_t)y * (size_t)w;
                            std::memcpy(dst, src, (size_t)w * 4);
                        }
                    } else {
                        for (int y = 0; y < h; ++y) {
                            const uint32_t* src = buf.data() + (size_t)y * (size_t)w;
                            for (int x = 0; x < w; ++x) {
                                XPutPixel(ximg, x, y, (unsigned long)(src[x] & 0x00FFFFFFu));
                            }
                        }
                    }
                    GC gc = XCreateGC(dpy, pix, 0, nullptr);
                    XPutImage(dpy, pix, gc, ximg, 0, 0, 0, 0, (unsigned int)w, (unsigned int)h);
                    XFreeGC(dpy, gc);
                    XDestroyImage(ximg);

                    int rootX = 0, rootY = 0;
                    Window childRet = None;
                    XTranslateCoordinates(dpy, ownerWin, root, (int)relX, (int)relY, &rootX, &rootY, &childRet);

                    XSetWindowAttributes swa = {};
                    swa.background_pixmap = pix;
                    swa.override_redirect = True;
                    swa.colormap = cmap;
                    swa.border_pixel = 0;
                    Window shieldWin = XCreateWindow(
                        dpy, root, rootX, rootY, (unsigned int)w, (unsigned int)h,
                        0, depth, InputOutput, vis,
                        CWBackPixmap | CWOverrideRedirect | CWBorderPixel | CWColormap, &swa);
                    if (shieldWin != None) {
                        bool shouldMap = false;
                        {
                            std::lock_guard<std::mutex> lk(st->mtx);
                            shouldMap = !st->cancelled && !g_shuttingDown.load();
                            if (shouldMap) {
                                st->shield = shieldWin;
                            }
                        }
                        if (shouldMap) {
                            XSetTransientForHint(dpy, shieldWin, ownerWin);
                            XMapRaised(dpy, shieldWin);
                            XSync(dpy, False);
                            g_activeShieldWin = shieldWin;
                            g_activeShieldPixmap = pix;
                        } else {
                            // Caller already timed out; never map an orphaned shield window.
                            XDestroyWindow(dpy, shieldWin);
                            XFreePixmap(dpy, pix);
                            XSync(dpy, False);
                        }
                    } else {
                        XFreePixmap(dpy, pix);
                    }
                } else {
                    if (ximg) XDestroyImage(ximg);
                    if (pix != None) XFreePixmap(dpy, pix);
                }
            }
            gdk_x11_display_error_trap_pop_ignored(gdkDisp);
            restoreAppXErrorHandler();
        }
        {
            std::lock_guard<std::mutex> lk(st->mtx);
            st->done = true;
        }
        st->cv.notify_all();
    });

    std::unique_lock<std::mutex> lk(st->mtx);
    if (!st->cv.wait_for(lk, std::chrono::milliseconds(800), [&]() { return st->done || g_shuttingDown.load(); })) {
        st->cancelled = true;
        LOG_TO_FILE("[NativeBridge:Linux] createOverlayShield timed out after 800ms; cancelled orphan shield");
        return 0L;
    }
    return (jlong)st->shield;
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeDestroyOverlayShield(
    JNIEnv*, jobject, jlong shieldHandle)
{
    if (shieldHandle == 0 || !g_gtkBooted || !g_gtkInitOk) return;
    struct DestroyWait {
        std::mutex mtx;
        std::condition_variable cv;
        bool done = false;
    };
    auto st = std::make_shared<DestroyWait>();

    postUiTask([st, shieldWin = (Window)shieldHandle]() {
        GdkDisplay* gdkDisp = gdk_display_get_default();
        Display* dpy = (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) ? GDK_DISPLAY_XDISPLAY(gdkDisp) : nullptr;
        if (dpy) {
            gdk_x11_display_error_trap_push(gdkDisp);
            XUnmapWindow(dpy, shieldWin);
            XDestroyWindow(dpy, shieldWin);
            if (g_activeShieldWin == shieldWin) {
                g_activeShieldWin = None;
                if (g_activeShieldPixmap != None) {
                    XFreePixmap(dpy, g_activeShieldPixmap);
                    g_activeShieldPixmap = None;
                }
            }
            XSync(dpy, False);
            gdk_x11_display_error_trap_pop_ignored(gdkDisp);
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

JNIEXPORT jstring JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxPlayerNativeHost_nativeProbeH264Decoder(
    JNIEnv* env, jobject)
{
    static const char* kAvcodecNames[] = {
        "libavcodec.so.63",
        "libavcodec.so.62",
        "libavcodec.so.61",
        "libavcodec.so.60",
        "libavcodec.so.59",
        "libavcodec.so.58",
        "libavcodec.so",
    };

    void* avHandle = nullptr;
    bool loadedByUs = false;
    for (const char* name : kAvcodecNames) {
        avHandle = dlopen(name, RTLD_LAZY | RTLD_NOLOAD);
        if (avHandle) break;
    }
    if (!avHandle) {
        for (const char* name : kAvcodecNames) {
            avHandle = dlopen(name, RTLD_LAZY | RTLD_LOCAL);
            if (avHandle) {
                loadedByUs = true;
                break;
            }
        }
    }
    if (!avHandle) {
        return env->NewStringUTF("unavailable");
    }

    using FindByNameFn = const void* (*)(const char*);
    using FindByIdFn = const void* (*)(int);
    using AllocCtxFn = void* (*)(const void*);
    using OpenCodecFn = int (*)(void*, const void*, void**);
    using FreeCtxFn = void (*)(void**);

    auto findByName = (FindByNameFn)dlsym(avHandle, "avcodec_find_decoder_by_name");
    auto findById = (FindByIdFn)dlsym(avHandle, "avcodec_find_decoder");
    auto allocCtx = (AllocCtxFn)dlsym(avHandle, "avcodec_alloc_context3");
    auto openCodec = (OpenCodecFn)dlsym(avHandle, "avcodec_open2");
    auto freeCtx = (FreeCtxFn)dlsym(avHandle, "avcodec_free_context");

    std::string status = "unavailable";
    if (allocCtx && openCodec && freeCtx) {
        const char* probeCandidates[] = {"h264", "libopenh264"};
        const char* matchedName = nullptr;
        const void* codec = nullptr;
        if (findByName) {
            for (const char* cname : probeCandidates) {
                codec = findByName(cname);
                if (codec) {
                    matchedName = cname;
                    break;
                }
            }
        }
        if (!codec && findById) {
            constexpr int kAvCodecIdH264 = 27;
            codec = findById(kAvCodecIdH264);
            if (codec) matchedName = "h264_id";
        }
        if (!codec) {
            status = "missing";
        } else {
            void* ctx = allocCtx(codec);
            if (!ctx) {
                status = std::string("failed:") + (matchedName ? matchedName : "alloc");
            } else {
                int rc = openCodec(ctx, codec, nullptr);
                freeCtx(&ctx);
                if (rc >= 0) {
                    status = std::string("ready:") + (matchedName ? matchedName : "h264");
                } else if (matchedName && std::strcmp(matchedName, "libopenh264") == 0) {
                    status = "stub:libopenh264";
                } else {
                    status = std::string("failed:") + (matchedName ? matchedName : "h264");
                }
            }
        }
    }

    if (loadedByUs && avHandle) {
        dlclose(avHandle);
    }
    return env->NewStringUTF(status.c_str());
}

} // extern "C"
#endif
