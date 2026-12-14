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

#include <atomic>
#include <chrono>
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

struct OverlayFrame {
    uint64_t generation = 0;
    int width = 0;
    int height = 0;
    int stride = 0;
    std::vector<uint8_t> pixels;
};

// Protected by g_fallbackMutex for Cairo painting when libmpv is absent or failed.
std::mutex g_fallbackMutex;
OverlayFrame g_fallbackFrame;

std::mutex g_gtkLifecycleMutex;
std::thread g_gtkThread;
GMainLoop* g_mainLoop = nullptr;
bool g_gtkBooted = false;
bool g_gtkInitOk = false;
std::string g_gtkInitDiagnostic;
std::condition_variable g_gtkBootCv;

std::mutex g_uiTaskMutex;
std::deque<std::function<void()>> g_uiTasks;

// Session state accessed strictly on GTK UI thread unless protected by mutexes below.
std::atomic<uint64_t> g_sessionGen{0};
std::atomic<bool> g_webviewReady{false};
std::atomic<bool> g_uiReady{false};
std::atomic<bool> g_overlayDirty{true};
std::atomic<bool> g_snapshotInFlight{false};
std::atomic<uint64_t> g_lastOverlayUploadNs{0};
std::atomic<uint64_t> g_lastFrameHash{0};

std::mutex g_pendingUrlMutex;
std::string g_pendingUrl;
std::deque<std::string> g_pendingJsCalls;

GtkWidget* g_videoPlug = nullptr;
GtkWidget* g_videoArea = nullptr;
GtkWidget* g_overlayWindow = nullptr;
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
        ctx = webkit_web_context_new();
        // Keep shared WebKitWebContext alive for process lifetime to avoid exit-time teardown aborts.
        g_object_ref_sink(ctx);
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
OverlayFrame g_pendingOverlay;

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

uint64_t hashBgraPixels(const uint8_t* data, size_t byteLen) {
    uint64_t h = 14695981039346656037ULL;
    // Sample every 16th byte for fast change detection alongside size/byte-boundary mix.
    for (size_t i = 0; i < byteLen; i += 16) {
        h ^= data[i];
        h *= 1099511628211ULL;
    }
    h ^= (uint64_t)byteLen;
    return h;
}

void overlayUploadLoop() {
    while (true) {
        OverlayFrame frame;
        bool doUpload = false;
        bool doRemove = false;
        {
            std::unique_lock<std::mutex> lk(g_overlayUploadMutex);
            g_overlayUploadCv.wait(lk, []() {
                return !g_overlayThreadRunning || g_shuttingDown.load() || g_hasPendingOverlay || g_requestOverlayRemove;
            });
            if (!g_overlayThreadRunning || g_shuttingDown.load()) break;
            if (g_requestOverlayRemove) {
                g_requestOverlayRemove = false;
                g_hasPendingOverlay = false;
                doRemove = true;
            } else if (g_hasPendingOverlay) {
                frame = std::move(g_pendingOverlay);
                g_hasPendingOverlay = false;
                doUpload = true;
            }
        }

        std::lock_guard<std::mutex> mpvLk(g_mpvMutex);
        if (!g_mpvHandle || !ensureMpvSymbolsLocked()) continue;

        if (doRemove) {
            const char* rmArgs[] = {"overlay-remove", "0", nullptr};
            g_mpv_command(g_mpvHandle, rmArgs);
        } else if (doUpload && frame.generation == g_sessionGen.load() &&
                   frame.width > 0 && frame.height > 0 && !frame.pixels.empty()) {
            std::string addrStr = "&" + std::to_string((uintptr_t)frame.pixels.data());
            std::string wStr = std::to_string(frame.width);
            std::string hStr = std::to_string(frame.height);
            std::string strideStr = std::to_string(frame.stride);
            const char* addArgs[] = {
                "overlay-add",
                "0",
                "0",
                "0",
                addrStr.c_str(),
                "0",
                "bgra",
                wStr.c_str(),
                hStr.c_str(),
                strideStr.c_str(),
                nullptr
            };
            // Synchronous mpv_command guarantees mpv reads pixels before frame vector goes out of scope.
            int rc = g_mpv_command(g_mpvHandle, addArgs);
            if (rc < 0) {
                LOG_TO_FILE("[NativeBridge:Linux] overlay-add failed rc=" << rc
                            << " (" << frame.width << "x" << frame.height << ", stride=" << frame.stride << ")");
            } else {
                static std::atomic<uint64_t> lastLoggedGen{0};
                if (lastLoggedGen.exchange(frame.generation) != frame.generation) {
                    LOG_TO_FILE("[NativeBridge:Linux] overlay-add ok (" << frame.width << "x" << frame.height << ")");
                }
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
        int argc = 0;
        char** argv = nullptr;
        bool ok = gtk_init_check(&argc, &argv) == TRUE;
        if (ok) {
            rememberAppXErrorHandler();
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
    g_overlayDirty = true;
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

void onSnapshotReady(GObject* sourceObject, GAsyncResult* res, gpointer userData) {
    g_snapshotInFlight = false;
    if (g_shuttingDown.load()) return;
    uint64_t expectedGen = (uint64_t)(uintptr_t)userData;
    if (expectedGen != g_sessionGen.load() || !g_webView || (WebKitWebView*)sourceObject != g_webView) {
        return;
    }

    GError* err = nullptr;
    cairo_surface_t* surf = webkit_web_view_get_snapshot_finish(g_webView, res, &err);
    if (err) {
        std::string errMsg = err->message ? err->message : "unknown";
        int errCount = g_snapshotErrCount.fetch_add(1) + 1;
        if (errCount == 1 || errCount % 30 == 0) {
            LOG_TO_FILE("[NativeBridge:Linux] snapshot error (#" << errCount << "): " << errMsg);
        }
        if (errCount == 1) {
            setOverlayDiagnostic("WebKitGTK snapshot capture failed: " + errMsg);
        }
        g_error_free(err);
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
            size_t totalBytes = (size_t)stride * (size_t)h;
            uint64_t hVal = hashBgraPixels(data, totalBytes);
            if (hVal != g_lastFrameHash.exchange(hVal)) {
                OverlayFrame frame;
                frame.generation = expectedGen;
                frame.width = w;
                frame.height = h;
                frame.stride = stride;
                frame.pixels.assign(data, data + totalBytes);
                {
                    std::lock_guard<std::mutex> fbLk(g_fallbackMutex);
                    g_fallbackFrame = frame;
                }
                bool hasMpv = false;
                {
                    std::lock_guard<std::mutex> mpvLk(g_mpvMutex);
                    hasMpv = (g_mpvHandle != nullptr);
                }
                if (hasMpv) {
                    {
                        std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
                        g_pendingOverlay = std::move(frame);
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
    if (g_snapshotInFlight.load()) return;

    auto nowNs = (uint64_t)std::chrono::duration_cast<std::chrono::nanoseconds>(
                     std::chrono::steady_clock::now().time_since_epoch())
                     .count();
    uint64_t prevNs = g_lastOverlayUploadNs.load();
    uint64_t minIntervalNs = force ? 16000000ULL : 33000000ULL;
    if (nowNs - prevNs < minIntervalNs) return;

    if (!force && !g_overlayDirty.load()) {
        // Periodic gentle refresh while visible so CSS transitions / spinners never stall.
        if (nowNs - prevNs < 120000000ULL) return;
    }

    g_overlayDirty = false;
    g_lastOverlayUploadNs = nowNs;
    g_snapshotInFlight = true;
    uint64_t gen = g_sessionGen.load();
    webkit_web_view_get_snapshot(
        g_webView,
        WEBKIT_SNAPSHOT_REGION_VISIBLE,
        WEBKIT_SNAPSHOT_OPTIONS_TRANSPARENT_BACKGROUND,
        nullptr,
        onSnapshotReady,
        (gpointer)(uintptr_t)gen);
}

gboolean onOverlayTick(gpointer) {
    if (g_shuttingDown.load()) return G_SOURCE_REMOVE;
    if (g_webView && g_webviewReady.load()) {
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
        if (!stateJson.empty()) {
            postJsonMessageToWebView(stateJson);
        }
        if (!statsJson.empty()) {
            postJsonMessageToWebView(statsJson);
        }
        triggerOverlaySnapshotIfNeeded(false);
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
        triggerOverlaySnapshotIfNeeded(true);
    });
    g_uiReady = uiReady;
    g_overlayDirty = true;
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
        webkit_web_view_set_zoom_level(view, g_pendingZoom);
        flushPendingJsCalls();
        g_overlayDirty = true;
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
    if (!g_webView) return FALSE;
    GdkWindow* targetWin = gtk_widget_get_window(GTK_WIDGET(g_webView));
    if (!targetWin) return FALSE;

    GdkEvent* copy = gdk_event_copy(event);
    if (copy->any.window) g_object_unref(copy->any.window);
    copy->any.window = (GdkWindow*)g_object_ref(targetWin);
    gtk_widget_event(GTK_WIDGET(g_webView), copy);
    gdk_event_free(copy);
    g_overlayDirty = true;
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
        }
    }
    return FALSE;
}

void destroySessionOnGtkThread() {
    g_sessionGen.fetch_add(1);
    g_webviewReady = false;
    g_uiReady = false;
    g_snapshotInFlight = false;
    g_lastFrameHash = 0;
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
        g_fallbackFrame = OverlayFrame{};
    }
    {
        std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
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
        g_ucm = nullptr;
    }
    GdkDisplay* gdkDisp = gdk_display_get_default();
    if (gdkDisp && GDK_IS_X11_DISPLAY(gdkDisp)) {
        gdk_x11_display_error_trap_push(gdkDisp);
    }
    if (!g_shuttingDown.load()) {
        if (GtkWidget* ov = g_overlayWindow) {
            g_overlayWindow = nullptr;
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
            g_syncTimerId = g_timeout_add(16, onMpvSyncTick, nullptr);
        }
        OverlayFrame cached;
        const uint64_t curGen = g_sessionGen.load();
        {
            std::lock_guard<std::mutex> fbLk(g_fallbackMutex);
            if (g_fallbackFrame.generation == curGen && g_fallbackFrame.width > 0 &&
                g_fallbackFrame.height > 0 && !g_fallbackFrame.pixels.empty()) {
                cached = g_fallbackFrame;
            }
        }
        if (!cached.pixels.empty()) {
            std::lock_guard<std::mutex> lk(g_overlayUploadMutex);
            g_pendingOverlay = std::move(cached);
            g_hasPendingOverlay = true;
        }
        g_overlayUploadCv.notify_one();
        if (g_videoArea) {
            gtk_widget_queue_draw(g_videoArea);
        }
        g_lastFrameHash = 0;
        g_overlayDirty = true;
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
        triggerOverlaySnapshotIfNeeded(true);
    });
}

gboolean onVideoAreaDraw(GtkWidget*, cairo_t* cr, gpointer) {
    if (!cr) return TRUE;
    cairo_set_source_rgb(cr, 0.0, 0.0, 0.0);
    cairo_paint(cr);

    bool hasMpv = false;
    {
        std::lock_guard<std::mutex> mpvLk(g_mpvMutex);
        hasMpv = (g_mpvHandle != nullptr);
    }
    if (!hasMpv) {
        OverlayFrame snap;
        {
            std::lock_guard<std::mutex> fbLk(g_fallbackMutex);
            snap = g_fallbackFrame;
        }
        if (snap.width > 0 && snap.height > 0 && !snap.pixels.empty() && snap.stride >= snap.width * 4) {
            cairo_surface_t* img = cairo_image_surface_create_for_data(
                snap.pixels.data(),
                CAIRO_FORMAT_ARGB32,
                snap.width,
                snap.height,
                snap.stride);
            if (img && cairo_surface_status(img) == CAIRO_STATUS_SUCCESS) {
                cairo_set_source_surface(cr, img, 0.0, 0.0);
                cairo_paint(cr);
            }
            if (img) {
                cairo_surface_destroy(img);
            }
        }
    }
    return TRUE;
}

extern "C" {

JNIEXPORT jlong JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_initWebView(
    JNIEnv*, jobject, jlong hostHwndPtr, jint width, jint height)
{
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
        g_object_unref(g_ucm);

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
                g_webView = nullptr;
            }
        }), nullptr);
        gtk_container_add(GTK_CONTAINER(g_overlayWindow), GTK_WIDGET(g_webView));
        gtk_widget_set_size_request(GTK_WIDGET(g_webView), safeW, safeH);
        gtk_window_resize(GTK_WINDOW(g_overlayWindow), safeW, safeH);
        gtk_window_move(GTK_WINDOW(g_overlayWindow), -32000, -32000);
        gtk_widget_show_all(g_overlayWindow);

        GdkWindow* overlayGdkWin = gtk_widget_get_window(g_overlayWindow);
        if (overlayGdkWin) {
            gdk_window_set_event_compression(overlayGdkWin, FALSE);
            if (GDK_IS_X11_WINDOW(overlayGdkWin)) {
                gdk_x11_window_set_frame_sync_enabled(overlayGdkWin, FALSE);
            }
            if (dpy) {
                Window ovXid = GDK_WINDOW_XID(overlayGdkWin);
                XMoveResizeWindow(dpy, ovXid, -32000, -32000, (unsigned int)safeW, (unsigned int)safeH);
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
        Display* dpy = GDK_DISPLAY_XDISPLAY(gdk_display_get_default());
        if (g_videoPlug) {
            gtk_widget_set_size_request(g_videoPlug, g_curWidth, g_curHeight);
            gtk_window_resize(GTK_WINDOW(g_videoPlug), g_curWidth, g_curHeight);
            if (GdkWindow* pw = gtk_widget_get_window(g_videoPlug)) {
                gdk_window_move_resize(pw, 0, 0, g_curWidth, g_curHeight);
                if (dpy) {
                    XMoveResizeWindow(dpy, GDK_WINDOW_XID(pw), 0, 0, (unsigned int)g_curWidth, (unsigned int)g_curHeight);
                }
            }
        }
        if (g_videoArea) {
            gtk_widget_set_size_request(g_videoArea, g_curWidth, g_curHeight);
            if (GdkWindow* aw = gtk_widget_get_window(g_videoArea)) {
                gdk_window_move_resize(aw, 0, 0, g_curWidth, g_curHeight);
                if (dpy) {
                    XMoveResizeWindow(dpy, GDK_WINDOW_XID(aw), 0, 0, (unsigned int)g_curWidth, (unsigned int)g_curHeight);
                }
            }
        }
        if (g_webView) {
            gtk_widget_set_size_request(GTK_WIDGET(g_webView), g_curWidth, g_curHeight);
        }
        if (g_overlayWindow) {
            gtk_window_resize(GTK_WINDOW(g_overlayWindow), g_curWidth, g_curHeight);
            gtk_window_move(GTK_WINDOW(g_overlayWindow), -32000, -32000);
            if (GdkWindow* ow = gtk_widget_get_window(g_overlayWindow)) {
                gdk_window_move_resize(ow, -32000, -32000, g_curWidth, g_curHeight);
                if (dpy) {
                    XMoveResizeWindow(dpy, GDK_WINDOW_XID(ow), -32000, -32000, (unsigned int)g_curWidth, (unsigned int)g_curHeight);
                }
            }
        }
        if (dpy) {
            XFlush(dpy);
        }
        g_lastFrameHash = 0;
        g_overlayDirty = true;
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
    const char* raw = env->GetStringUTFChars(script, nullptr);
    if (!raw) return;
    std::string scriptUtf8(raw);
    env->ReleaseStringUTFChars(script, raw);

    postUiTask([scriptUtf8]() {
        evalJsInWebView(scriptUtf8);
    });
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_player_webview_NativePlayerBridge_loadUrl(
    JNIEnv* env, jobject, jstring url)
{
    if (!url || !g_gtkBooted || !g_gtkInitOk) return;
    const char* raw = env->GetStringUTFChars(url, nullptr);
    if (!raw) return;
    std::string urlUtf8(raw);
    env->ReleaseStringUTFChars(url, raw);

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
    const char* raw = env->GetStringUTFChars(message, nullptr);
    if (!raw) return;
    std::string msgUtf8(raw);
    env->ReleaseStringUTFChars(message, raw);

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
    postUiTask([clamped]() {
        if (g_webView) {
            webkit_web_view_set_zoom_level(g_webView, clamped);
            g_overlayDirty = true;
            triggerOverlaySnapshotIfNeeded(true);
        }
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
    const char* raw = env->GetStringUTFChars(path, nullptr);
    if (!raw) return;
    std::string pathStr(raw);
    env->ReleaseStringUTFChars(path, raw);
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
