#include "../include/player_bridge_common.h"

#ifndef _WIN32
#include <GL/gl.h>
#include <GL/glext.h>
#include <GL/glx.h>
#include <X11/Xlib.h>
#include <dlfcn.h>
#include <atomic>
#include <clocale>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <pthread.h>

namespace {

// Minimal stable libmpv render API ABI (frozen since libmpv render API v1.0 / 2018).
// Mirrors surface_linux.cpp by resolving libmpv symbols via dlopen/dlsym so libplayer_bridge.so
// never gains a hard load-time dependency on libmpv.so.
typedef struct mpv_render_context mpv_render_context;
typedef void (*mpv_render_update_fn)(void* cb_ctx);

enum MpvRenderParamType {
    CS3_MPV_RENDER_PARAM_INVALID = 0,
    CS3_MPV_RENDER_PARAM_API_TYPE = 1,
    CS3_MPV_RENDER_PARAM_OPENGL_INIT_PARAMS = 2,
    CS3_MPV_RENDER_PARAM_OPENGL_FBO = 3,
    CS3_MPV_RENDER_PARAM_FLIP_Y = 4,
    CS3_MPV_RENDER_PARAM_DEPTH = 5,
    CS3_MPV_RENDER_PARAM_X11_DISPLAY = 8,
    CS3_MPV_RENDER_PARAM_ADVANCED_CONTROL = 10,
    CS3_MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME = 12,
};

constexpr uint64_t kMpvRenderUpdateFrame = 1ULL;
constexpr const char* kMpvRenderApiTypeOpenGl = "opengl";

struct MpvRenderParam {
    int type;
    void* data;
};

struct MpvOpenGlInitParams {
    void* (*get_proc_address)(void* ctx, const char* name);
    void* get_proc_address_ctx;
};

struct MpvOpenGlFbo {
    int fbo;
    int w;
    int h;
    int internal_format;
};

using mpv_render_context_create_fn = int (*)(mpv_render_context**, mpv_handle*, MpvRenderParam*);
using mpv_render_context_set_update_callback_fn = void (*)(mpv_render_context*, mpv_render_update_fn, void*);
using mpv_render_context_update_fn = uint64_t (*)(mpv_render_context*);
using mpv_render_context_render_fn = int (*)(mpv_render_context*, MpvRenderParam*);
using mpv_render_context_free_fn = void (*)(mpv_render_context*);
using mpv_error_string_fn = const char* (*)(int);

using glGenFramebuffers_fn = void (*)(GLsizei, GLuint*);
using glDeleteFramebuffers_fn = void (*)(GLsizei, const GLuint*);
using glBindFramebuffer_fn = void (*)(GLenum, GLuint);
using glFramebufferTexture2D_fn = void (*)(GLenum, GLenum, GLenum, GLuint, GLint);
using glCheckFramebufferStatus_fn = GLenum (*)(GLenum);
using glIsFramebuffer_fn = GLboolean (*)(GLuint);
using glGetFramebufferAttachmentParameteriv_fn = void (*)(GLenum, GLenum, GLenum, GLint*);
using glUseProgram_fn = void (*)(GLuint);
using glBindVertexArray_fn = void (*)(GLuint);
using glActiveTexture_fn = void (*)(GLenum);
using glBindBuffer_fn = void (*)(GLenum, GLuint);
using glBindSampler_fn = void (*)(GLuint, GLuint);

std::mutex g_glRenderMutex;
void* g_glMpvSo = nullptr;
mpv_render_context_create_fn p_mpv_render_context_create = nullptr;
mpv_render_context_set_update_callback_fn p_mpv_render_context_set_update_callback = nullptr;
mpv_render_context_update_fn p_mpv_render_context_update = nullptr;
mpv_render_context_render_fn p_mpv_render_context_render = nullptr;
mpv_render_context_free_fn p_mpv_render_context_free = nullptr;
mpv_error_string_fn p_mpv_error_string = nullptr;

glGenFramebuffers_fn p_glGenFramebuffers = nullptr;
glDeleteFramebuffers_fn p_glDeleteFramebuffers = nullptr;
glBindFramebuffer_fn p_glBindFramebuffer = nullptr;
glFramebufferTexture2D_fn p_glFramebufferTexture2D = nullptr;
glCheckFramebufferStatus_fn p_glCheckFramebufferStatus = nullptr;
glIsFramebuffer_fn p_glIsFramebuffer = nullptr;
glGetFramebufferAttachmentParameteriv_fn p_glGetFramebufferAttachmentParameteriv = nullptr;
glUseProgram_fn p_glUseProgram = nullptr;
glBindVertexArray_fn p_glBindVertexArray = nullptr;
glActiveTexture_fn p_glActiveTexture = nullptr;
glBindBuffer_fn p_glBindBuffer = nullptr;
glBindSampler_fn p_glBindSampler = nullptr;

jclass g_glBridgeClass = nullptr;
jmethodID g_glOnFrameMethod = nullptr;

mpv_render_context* g_glRenderCtx = nullptr;
Display* g_savedDisplay = nullptr;
GLXDrawable g_savedDrawable = 0;
GLXContext g_savedGlxCtx = nullptr;
GLuint g_glFbos[2] = {0, 0};
GLuint g_glTextures[2] = {0, 0};
int g_glActiveSlot = 0;
std::atomic<int> g_glFrameDirty{0};
std::atomic<bool> g_glActive{false};

int noopXErrorHandler(Display*, XErrorEvent*) {
    return 0;
}

struct SavedGlxBinding {
    Display* prevDpy = nullptr;
    GLXDrawable prevDrawable = 0;
    GLXContext prevCtx = nullptr;
};

void* resolveGlProc(void*, const char* name) {
    void* p = reinterpret_cast<void*>(glXGetProcAddressARB(reinterpret_cast<const GLubyte*>(name)));
    if (!p) {
        p = dlsym(RTLD_DEFAULT, name);
    }
    return p;
}

bool ensureGlFuncs() {
    if (p_glGenFramebuffers && p_glBindFramebuffer && p_glFramebufferTexture2D && p_glCheckFramebufferStatus) {
        return true;
    }
    p_glGenFramebuffers = reinterpret_cast<glGenFramebuffers_fn>(resolveGlProc(nullptr, "glGenFramebuffers"));
    p_glDeleteFramebuffers = reinterpret_cast<glDeleteFramebuffers_fn>(resolveGlProc(nullptr, "glDeleteFramebuffers"));
    p_glBindFramebuffer = reinterpret_cast<glBindFramebuffer_fn>(resolveGlProc(nullptr, "glBindFramebuffer"));
    p_glFramebufferTexture2D = reinterpret_cast<glFramebufferTexture2D_fn>(resolveGlProc(nullptr, "glFramebufferTexture2D"));
    p_glCheckFramebufferStatus = reinterpret_cast<glCheckFramebufferStatus_fn>(resolveGlProc(nullptr, "glCheckFramebufferStatus"));
    p_glIsFramebuffer = reinterpret_cast<glIsFramebuffer_fn>(resolveGlProc(nullptr, "glIsFramebuffer"));
    p_glGetFramebufferAttachmentParameteriv = reinterpret_cast<glGetFramebufferAttachmentParameteriv_fn>(
        resolveGlProc(nullptr, "glGetFramebufferAttachmentParameteriv"));
    p_glUseProgram = reinterpret_cast<glUseProgram_fn>(resolveGlProc(nullptr, "glUseProgram"));
    p_glBindVertexArray = reinterpret_cast<glBindVertexArray_fn>(resolveGlProc(nullptr, "glBindVertexArray"));
    p_glActiveTexture = reinterpret_cast<glActiveTexture_fn>(resolveGlProc(nullptr, "glActiveTexture"));
    p_glBindBuffer = reinterpret_cast<glBindBuffer_fn>(resolveGlProc(nullptr, "glBindBuffer"));
    p_glBindSampler = reinterpret_cast<glBindSampler_fn>(resolveGlProc(nullptr, "glBindSampler"));
    return p_glGenFramebuffers && p_glBindFramebuffer && p_glFramebufferTexture2D && p_glCheckFramebufferStatus;
}

bool ensureMpvRenderSyms(const char* preferredPath) {
    if (p_mpv_render_context_create && p_mpv_render_context_set_update_callback &&
        p_mpv_render_context_update && p_mpv_render_context_render && p_mpv_render_context_free) {
        return true;
    }
    if (!g_glMpvSo) {
        if (preferredPath && *preferredPath) {
            g_glMpvSo = dlopen(preferredPath, RTLD_LAZY | RTLD_NOLOAD);
            if (!g_glMpvSo) g_glMpvSo = dlopen(preferredPath, RTLD_LAZY | RTLD_LOCAL);
        }
        if (!g_glMpvSo) g_glMpvSo = dlopen("libmpv.so.2", RTLD_LAZY | RTLD_NOLOAD);
        if (!g_glMpvSo) g_glMpvSo = dlopen("libmpv.so.2", RTLD_LAZY | RTLD_LOCAL);
        if (!g_glMpvSo) g_glMpvSo = dlopen("libmpv.so.1", RTLD_LAZY | RTLD_LOCAL);
        if (!g_glMpvSo) g_glMpvSo = dlopen("libmpv.so", RTLD_LAZY | RTLD_LOCAL);
        if (!g_glMpvSo) g_glMpvSo = dlopen(nullptr, RTLD_LAZY);
    }
    if (!g_glMpvSo) return false;
    p_mpv_render_context_create = reinterpret_cast<mpv_render_context_create_fn>(dlsym(g_glMpvSo, "mpv_render_context_create"));
    p_mpv_render_context_set_update_callback = reinterpret_cast<mpv_render_context_set_update_callback_fn>(dlsym(g_glMpvSo, "mpv_render_context_set_update_callback"));
    p_mpv_render_context_update = reinterpret_cast<mpv_render_context_update_fn>(dlsym(g_glMpvSo, "mpv_render_context_update"));
    p_mpv_render_context_render = reinterpret_cast<mpv_render_context_render_fn>(dlsym(g_glMpvSo, "mpv_render_context_render"));
    p_mpv_render_context_free = reinterpret_cast<mpv_render_context_free_fn>(dlsym(g_glMpvSo, "mpv_render_context_free"));
    p_mpv_error_string = reinterpret_cast<mpv_error_string_fn>(dlsym(g_glMpvSo, "mpv_error_string"));
    return p_mpv_render_context_create && p_mpv_render_context_set_update_callback &&
           p_mpv_render_context_update && p_mpv_render_context_render && p_mpv_render_context_free;
}

const char* mpvErrStr(int rc) {
    return p_mpv_error_string ? p_mpv_error_string(rc) : "unknown";
}

void drainGlErrors(const char* stage) {
    GLenum err;
    int count = 0;
    while ((err = glGetError()) != GL_NO_ERROR && count < 16) {
        LOG_TO_FILE("[LinuxMpvGl] Drained GL error 0x" << std::hex << err << std::dec << " at " << stage);
        ++count;
    }
}

struct SavedGlState {
    GLint drawFbo = 0;
    GLint readFbo = 0;
    GLint tex2dActive = 0;
    GLint tex2dUnit0 = 0;
    GLint activeTex = GL_TEXTURE0;
    GLint sampler0 = 0;
    GLint arrayBuf = 0;
    GLint elemArrayBuf = 0;
    GLint unpackBuf = 0;
    GLint packBuf = 0;
    GLint unpackAlign = 4;
    GLint unpackRowLen = 0;
    GLint unpackSkipRows = 0;
    GLint unpackSkipPixels = 0;
    GLint unpackImageHeight = 0;
    GLint unpackSkipImages = 0;
    GLint packAlign = 4;
    GLint packRowLen = 0;
    GLint viewport[4] = {0, 0, 0, 0};
    GLint scissorBox[4] = {0, 0, 0, 0};
    GLboolean scissorEnabled = GL_FALSE;
    GLboolean blendEnabled = GL_FALSE;
    GLboolean depthEnabled = GL_FALSE;
    GLboolean stencilEnabled = GL_FALSE;
    GLboolean cullEnabled = GL_FALSE;
    GLboolean ditherEnabled = GL_FALSE;
    GLboolean colorMask[4] = {GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE};
    GLfloat clearColor[4] = {0, 0, 0, 1};
    GLint program = 0;
    GLint vao = 0;
};

void saveGlState(SavedGlState& s) {
    glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &s.drawFbo);
    glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &s.readFbo);
    glGetIntegerv(GL_ACTIVE_TEXTURE, &s.activeTex);
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &s.tex2dActive);
    if (p_glActiveTexture) {
        p_glActiveTexture(GL_TEXTURE0);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &s.tex2dUnit0);
        p_glActiveTexture(static_cast<GLenum>(s.activeTex));
    } else {
        s.tex2dUnit0 = s.tex2dActive;
    }
    if (p_glBindSampler) {
        glGetIntegerv(GL_SAMPLER_BINDING, &s.sampler0);
    }
    glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &s.arrayBuf);
    glGetIntegerv(GL_ELEMENT_ARRAY_BUFFER_BINDING, &s.elemArrayBuf);
    glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &s.unpackBuf);
    glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, &s.packBuf);
    glGetIntegerv(GL_UNPACK_ALIGNMENT, &s.unpackAlign);
    glGetIntegerv(GL_UNPACK_ROW_LENGTH, &s.unpackRowLen);
    glGetIntegerv(GL_UNPACK_SKIP_ROWS, &s.unpackSkipRows);
    glGetIntegerv(GL_UNPACK_SKIP_PIXELS, &s.unpackSkipPixels);
    glGetIntegerv(GL_UNPACK_IMAGE_HEIGHT, &s.unpackImageHeight);
    glGetIntegerv(GL_UNPACK_SKIP_IMAGES, &s.unpackSkipImages);
    glGetIntegerv(GL_PACK_ALIGNMENT, &s.packAlign);
    glGetIntegerv(GL_PACK_ROW_LENGTH, &s.packRowLen);
    glGetIntegerv(GL_VIEWPORT, s.viewport);
    glGetIntegerv(GL_SCISSOR_BOX, s.scissorBox);
    s.scissorEnabled = glIsEnabled(GL_SCISSOR_TEST);
    s.blendEnabled = glIsEnabled(GL_BLEND);
    s.depthEnabled = glIsEnabled(GL_DEPTH_TEST);
    s.stencilEnabled = glIsEnabled(GL_STENCIL_TEST);
    s.cullEnabled = glIsEnabled(GL_CULL_FACE);
    s.ditherEnabled = glIsEnabled(GL_DITHER);
    glGetBooleanv(GL_COLOR_WRITEMASK, s.colorMask);
    glGetFloatv(GL_COLOR_CLEAR_VALUE, s.clearColor);
    glGetIntegerv(GL_CURRENT_PROGRAM, &s.program);
    glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &s.vao);
}

void sanitizeGlStateForMpv() {
    if (p_glActiveTexture) p_glActiveTexture(GL_TEXTURE0);
    if (p_glBindSampler) p_glBindSampler(0, 0);
    if (p_glBindBuffer) {
        p_glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        p_glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
        p_glBindBuffer(GL_ARRAY_BUFFER, 0);
        p_glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
    }
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
    glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
    glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
    glPixelStorei(GL_UNPACK_IMAGE_HEIGHT, 0);
    glPixelStorei(GL_UNPACK_SKIP_IMAGES, 0);
    glPixelStorei(GL_PACK_ALIGNMENT, 4);
    glPixelStorei(GL_PACK_ROW_LENGTH, 0);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_BLEND);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
}

void restoreGlState(const SavedGlState& s) {
    if (p_glBindFramebuffer) {
        p_glBindFramebuffer(GL_DRAW_FRAMEBUFFER, static_cast<GLuint>(s.drawFbo));
        p_glBindFramebuffer(GL_READ_FRAMEBUFFER, static_cast<GLuint>(s.readFbo));
    }
    if (p_glActiveTexture) {
        p_glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(s.tex2dUnit0));
        p_glActiveTexture(static_cast<GLenum>(s.activeTex));
    }
    glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(s.tex2dActive));
    if (p_glBindSampler) p_glBindSampler(0, static_cast<GLuint>(s.sampler0));
    if (p_glBindBuffer) {
        p_glBindBuffer(GL_ARRAY_BUFFER, static_cast<GLuint>(s.arrayBuf));
        p_glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, static_cast<GLuint>(s.elemArrayBuf));
        p_glBindBuffer(GL_PIXEL_UNPACK_BUFFER, static_cast<GLuint>(s.unpackBuf));
        p_glBindBuffer(GL_PIXEL_PACK_BUFFER, static_cast<GLuint>(s.packBuf));
    }
    glPixelStorei(GL_UNPACK_ALIGNMENT, s.unpackAlign);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, s.unpackRowLen);
    glPixelStorei(GL_UNPACK_SKIP_ROWS, s.unpackSkipRows);
    glPixelStorei(GL_UNPACK_SKIP_PIXELS, s.unpackSkipPixels);
    glPixelStorei(GL_UNPACK_IMAGE_HEIGHT, s.unpackImageHeight);
    glPixelStorei(GL_UNPACK_SKIP_IMAGES, s.unpackSkipImages);
    glPixelStorei(GL_PACK_ALIGNMENT, s.packAlign);
    glPixelStorei(GL_PACK_ROW_LENGTH, s.packRowLen);
    glViewport(s.viewport[0], s.viewport[1], s.viewport[2], s.viewport[3]);
    glScissor(s.scissorBox[0], s.scissorBox[1], s.scissorBox[2], s.scissorBox[3]);
    if (s.scissorEnabled) glEnable(GL_SCISSOR_TEST); else glDisable(GL_SCISSOR_TEST);
    if (s.blendEnabled) glEnable(GL_BLEND); else glDisable(GL_BLEND);
    if (s.depthEnabled) glEnable(GL_DEPTH_TEST); else glDisable(GL_DEPTH_TEST);
    if (s.stencilEnabled) glEnable(GL_STENCIL_TEST); else glDisable(GL_STENCIL_TEST);
    if (s.cullEnabled) glEnable(GL_CULL_FACE); else glDisable(GL_CULL_FACE);
    if (s.ditherEnabled) glEnable(GL_DITHER); else glDisable(GL_DITHER);
    glColorMask(s.colorMask[0], s.colorMask[1], s.colorMask[2], s.colorMask[3]);
    glClearColor(s.clearColor[0], s.clearColor[1], s.clearColor[2], s.clearColor[3]);
    if (p_glUseProgram) p_glUseProgram(static_cast<GLuint>(s.program));
    if (p_glBindVertexArray) p_glBindVertexArray(static_cast<GLuint>(s.vao));
}

void onMpvRenderUpdate(void*) {
    if (!g_glActive.load()) return;
    g_glFrameDirty.store(1);
    if (!g_jvm || !g_glBridgeClass || !g_glOnFrameMethod) return;

    JNIEnv* env = nullptr;
    jint status = g_jvm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
    if (status == JNI_EDETACHED) {
        if (g_jvm->AttachCurrentThreadAsDaemon(reinterpret_cast<void**>(&env), nullptr) != JNI_OK) {
            return;
        }
    } else if (status != JNI_OK) {
        return;
    }
    env->CallStaticVoidMethod(g_glBridgeClass, g_glOnFrameMethod);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
}

void destroyRenderContextLocked() {
    g_glActive.store(false);
    g_glFrameDirty.store(0);
    if (!g_glRenderCtx && !g_glFbos[0] && !g_glFbos[1]) {
        return;
    }

    GLXContext prevCtx = glXGetCurrentContext();
    Display* prevDpy = glXGetCurrentDisplay();
    GLXDrawable prevDrawable = glXGetCurrentDrawable();
    bool madeTempCurrent = false;
    bool wrongCtx = false;
    int (*prevErrHandler)(Display*, XErrorEvent*) = nullptr;

    if ((!prevCtx || prevCtx != g_savedGlxCtx) && g_savedDisplay && g_savedDrawable && g_savedGlxCtx) {
        prevErrHandler = XSetErrorHandler(noopXErrorHandler);
        if (glXMakeCurrent(g_savedDisplay, g_savedDrawable, g_savedGlxCtx)) {
            madeTempCurrent = true;
        } else {
            wrongCtx = (prevCtx != nullptr && prevCtx != g_savedGlxCtx);
        }
    }

    const bool hasCtx = (glXGetCurrentContext() != nullptr);
    const bool ownsGlIds = hasCtx && !wrongCtx;
    if (g_glRenderCtx) {
        p_mpv_render_context_set_update_callback(g_glRenderCtx, nullptr, nullptr);
        if (hasCtx) {
            p_mpv_render_context_free(g_glRenderCtx);
        }
        g_glRenderCtx = nullptr;
    }
    if (ownsGlIds && p_glDeleteFramebuffers && (g_glFbos[0] || g_glFbos[1])) {
        p_glDeleteFramebuffers(2, g_glFbos);
    }
    g_glFbos[0] = 0;
    g_glFbos[1] = 0;
    g_glTextures[0] = 0;
    g_glTextures[1] = 0;
    g_glActiveSlot = 0;

    if (madeTempCurrent) {
        if (prevCtx && prevDpy && prevDrawable) {
            glXMakeCurrent(prevDpy, prevDrawable, prevCtx);
        } else {
            glXMakeCurrent(prevDpy ? prevDpy : g_savedDisplay, None, nullptr);
        }
        XSync(g_savedDisplay, False);
    }
    if (prevErrHandler) {
        XSetErrorHandler(prevErrHandler);
    }
    g_savedDisplay = nullptr;
    g_savedDrawable = 0;
    g_savedGlxCtx = nullptr;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxMpvGlBridge_nativePushGlxContext(
    JNIEnv*, jclass, jlong displayPtr, jlong drawable, jlong glxCtxPtrPtr) {
    if (!displayPtr || !drawable || !glxCtxPtrPtr) {
        return 0;
    }
    Display* targetDpy = reinterpret_cast<Display*>(displayPtr);
    GLXDrawable targetDrawable = static_cast<GLXDrawable>(drawable);
    // Skiko's LinuxOpenGLRedrawer.context stores a heap-allocated GLXContext* (8-byte box).
    GLXContext targetCtx = *reinterpret_cast<GLXContext*>(glxCtxPtrPtr);
    if (!targetCtx) {
        return 0;
    }

    GLXContext prevCtx = glXGetCurrentContext();
    Display* prevDpy = glXGetCurrentDisplay();
    GLXDrawable prevDrawable = glXGetCurrentDrawable();
    if (prevCtx == targetCtx && prevDpy == targetDpy && prevDrawable == targetDrawable) {
        return 1;
    }

    int (*prevErrHandler)(Display*, XErrorEvent*) = XSetErrorHandler(noopXErrorHandler);
    const Bool ok = glXMakeCurrent(targetDpy, targetDrawable, targetCtx);
    XSetErrorHandler(prevErrHandler);
    if (!ok) {
        LOG_TO_FILE("[LinuxMpvGl] glXMakeCurrent failed for target ctx=" << targetCtx
                    << " dpy=" << targetDpy << " draw=0x" << std::hex << targetDrawable << std::dec);
        return 0;
    }

    auto* saved = new SavedGlxBinding{prevDpy, prevDrawable, prevCtx};
    return reinterpret_cast<jlong>(saved);
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxMpvGlBridge_nativePopGlxContext(
    JNIEnv*, jclass, jlong token) {
    if (token == 0 || token == 1) {
        return;
    }
    auto* saved = reinterpret_cast<SavedGlxBinding*>(token);
    int (*prevErrHandler)(Display*, XErrorEvent*) = XSetErrorHandler(noopXErrorHandler);
    if (saved->prevCtx && saved->prevDpy && saved->prevDrawable) {
        glXMakeCurrent(saved->prevDpy, saved->prevDrawable, saved->prevCtx);
    } else {
        Display* dpy = glXGetCurrentDisplay();
        glXMakeCurrent(dpy ? dpy : saved->prevDpy, None, nullptr);
    }
    XSetErrorHandler(prevErrHandler);
    delete saved;
}

JNIEXPORT jint JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxMpvGlBridge_nativeInitRenderContext(
    JNIEnv* env, jclass clazz, jlong mpvPtr, jstring jMpvLibPath) {
    std::lock_guard<std::mutex> lk(g_glRenderMutex);
    if (!g_glBridgeClass) {
        g_glBridgeClass = reinterpret_cast<jclass>(env->NewGlobalRef(clazz));
        g_glOnFrameMethod = env->GetStaticMethodID(g_glBridgeClass, "onMpvFrameAvailable", "()V");
    }
    if (!mpvPtr) return -1;

    destroyRenderContextLocked();

    const char* libPath = jMpvLibPath ? env->GetStringUTFChars(jMpvLibPath, nullptr) : nullptr;
    bool symsOk = ensureMpvRenderSyms(libPath);
    if (jMpvLibPath && libPath) env->ReleaseStringUTFChars(jMpvLibPath, libPath);
    if (!symsOk) {
        LOG_TO_FILE("[LinuxMpvGl] Failed resolving mpv_render_context symbols from libmpv");
        return -2;
    }

    GLXContext glxCtx = glXGetCurrentContext();
    Display* dpy = glXGetCurrentDisplay();
    GLXDrawable drawable = glXGetCurrentDrawable();
    if (!glxCtx) {
        LOG_TO_FILE("[LinuxMpvGl] No current GLX context on render thread");
        return -3;
    }
    if (!ensureGlFuncs()) {
        LOG_TO_FILE("[LinuxMpvGl] Failed resolving OpenGL FBO functions");
        return -4;
    }

    const char* renderer = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
    const char* version = reinterpret_cast<const char*>(glGetString(GL_VERSION));
    LOG_TO_FILE("[LinuxMpvGl] Init GL render context | renderer=" << (renderer ? renderer : "null")
                << " | version=" << (version ? version : "null")
                << " | ctx=" << glxCtx << " dpy=" << dpy << " draw=0x" << std::hex << drawable << std::dec
                << " tid=" << reinterpret_cast<unsigned long>(pthread_self()));

    MpvOpenGlInitParams glInit = {
        resolveGlProc,
        nullptr,
    };
    int advanced = 0;
    MpvRenderParam params[5];
    int idx = 0;
    params[idx++] = {CS3_MPV_RENDER_PARAM_API_TYPE, const_cast<char*>(kMpvRenderApiTypeOpenGl)};
    params[idx++] = {CS3_MPV_RENDER_PARAM_OPENGL_INIT_PARAMS, &glInit};
    if (dpy) {
        params[idx++] = {CS3_MPV_RENDER_PARAM_X11_DISPLAY, dpy};
    }
    params[idx++] = {CS3_MPV_RENDER_PARAM_ADVANCED_CONTROL, &advanced};
    params[idx++] = {CS3_MPV_RENDER_PARAM_INVALID, nullptr};

    SavedGlState saved;
    saveGlState(saved);
    sanitizeGlStateForMpv();
    p_glBindFramebuffer(GL_FRAMEBUFFER, 0);
    drainGlErrors("pre-init");
    std::setlocale(LC_NUMERIC, "C");
    int rc = p_mpv_render_context_create(&g_glRenderCtx, reinterpret_cast<mpv_handle*>(mpvPtr), params);
    if (rc < 0) {
        LOG_TO_FILE("[LinuxMpvGl] mpv_render_context_create failed: " << mpvErrStr(rc) << " (" << rc << ")");
        restoreGlState(saved);
        return rc;
    }

    p_glGenFramebuffers(2, g_glFbos);
    g_savedDisplay = dpy;
    g_savedDrawable = drawable;
    g_savedGlxCtx = glxCtx;
    g_glActiveSlot = 0;
    g_glActive.store(true);
    g_glFrameDirty.store(1);
    p_mpv_render_context_set_update_callback(g_glRenderCtx, onMpvRenderUpdate, nullptr);
    LOG_TO_FILE("[LinuxMpvGl] Ready FBOs=[" << g_glFbos[0] << "," << g_glFbos[1] << "] ctx=" << g_savedGlxCtx);
    drainGlErrors("post-init");
    restoreGlState(saved);
    return 0;
}

JNIEXPORT jint JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxMpvGlBridge_nativeCreateAndAttachTexture(
    JNIEnv*, jclass, jint slot, jint width, jint height) {
    std::lock_guard<std::mutex> lk(g_glRenderMutex);
    if (!g_glRenderCtx || slot < 0 || slot > 1 || !g_glFbos[slot] || width <= 0 || height <= 0) {
        return 0;
    }
    if (g_savedGlxCtx && glXGetCurrentContext() != g_savedGlxCtx) {
        LOG_TO_FILE("[LinuxMpvGl] createAndAttachTexture called on wrong GLX context (saved="
                    << g_savedGlxCtx << ", current=" << glXGetCurrentContext() << ")");
        return 0;
    }

    SavedGlState saved;
    saveGlState(saved);
    sanitizeGlStateForMpv();
    drainGlErrors("pre-create-tex");

    GLuint tex = 0;
    glGenTextures(1, &tex);
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);

    p_glBindFramebuffer(GL_FRAMEBUFFER, g_glFbos[slot]);
    p_glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
    GLenum status = p_glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (status != GL_FRAMEBUFFER_COMPLETE) {
        LOG_TO_FILE("[LinuxMpvGl] FBO[" << slot << "] incomplete (0x" << std::hex << status << std::dec << ")");
        p_glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
        glDeleteTextures(1, &tex);
        drainGlErrors("create-tex-incomplete");
        restoreGlState(saved);
        return 0;
    }

    // Clear newly allocated texture to solid black to prevent uninitialized VRAM artifacts.
    glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);
    drainGlErrors("post-create-tex");

    g_glTextures[slot] = tex;
    if (slot == 0) {
        g_glActiveSlot = 0;
    }
    g_glFrameDirty.store(1);
    restoreGlState(saved);
    return static_cast<jint>(tex);
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxMpvGlBridge_nativeDetachFbos(
    JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lk(g_glRenderMutex);
    if (!p_glBindFramebuffer || !p_glFramebufferTexture2D) return;
    SavedGlState saved;
    saveGlState(saved);
    for (int i = 0; i < 2; ++i) {
        if (g_glFbos[i]) {
            p_glBindFramebuffer(GL_FRAMEBUFFER, g_glFbos[i]);
            p_glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
        }
        g_glTextures[i] = 0;
    }
    restoreGlState(saved);
}

JNIEXPORT jint JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxMpvGlBridge_nativeRenderFrame(
    JNIEnv*, jclass, jint width, jint height, jboolean flipY, jboolean forceRender) {
    std::lock_guard<std::mutex> lk(g_glRenderMutex);
    if (!g_glRenderCtx || !g_glFbos[0] || !g_glTextures[0] || !g_glTextures[1] || width <= 0 || height <= 0) {
        return -1;
    }

    GLXContext curCtx = glXGetCurrentContext();
    if (!curCtx || curCtx != g_savedGlxCtx) {
        LOG_TO_FILE("[LinuxMpvGl] GLX context changed (saved=" << g_savedGlxCtx
                    << ", current=" << curCtx
                    << ", savedDpy=" << g_savedDisplay << ", curDpy=" << glXGetCurrentDisplay()
                    << ", savedDraw=0x" << std::hex << g_savedDrawable
                    << ", curDraw=0x" << glXGetCurrentDrawable() << std::dec
                    << ", tid=" << reinterpret_cast<unsigned long>(pthread_self())
                    << "); requesting re-init");
        return -3;
    }

    uint64_t flags = p_mpv_render_context_update(g_glRenderCtx);
    int dirty = g_glFrameDirty.exchange(0);
    if (!forceRender && !dirty && !(flags & kMpvRenderUpdateFrame)) {
        return -1;
    }

    const int targetSlot = 1 - g_glActiveSlot;
    SavedGlState saved;
    saveGlState(saved);
    sanitizeGlStateForMpv();
    p_glBindFramebuffer(GL_FRAMEBUFFER, g_glFbos[targetSlot]);
    GLenum fboStatus = p_glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (fboStatus != GL_FRAMEBUFFER_COMPLETE) {
        const GLboolean isFbo = p_glIsFramebuffer ? p_glIsFramebuffer(g_glFbos[targetSlot]) : GL_TRUE;
        const GLboolean isTex = glIsTexture(g_glTextures[targetSlot]);
        GLint attachedObj = -1;
        if (p_glGetFramebufferAttachmentParameteriv) {
            p_glGetFramebufferAttachmentParameteriv(
                GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME, &attachedObj);
        }
        LOG_TO_FILE("[LinuxMpvGl] render target FBO[" << targetSlot << "] incomplete (0x"
                    << std::hex << fboStatus << std::dec
                    << ", fbo=" << g_glFbos[targetSlot] << ", isFbo=" << static_cast<int>(isFbo)
                    << ", tex=" << g_glTextures[targetSlot] << ", isTex=" << static_cast<int>(isTex)
                    << ", attached=" << attachedObj << ", size=" << width << "x" << height << ")");
        if (isFbo && isTex) {
            p_glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, g_glTextures[targetSlot], 0);
            fboStatus = p_glCheckFramebufferStatus(GL_FRAMEBUFFER);
        }
        if (fboStatus != GL_FRAMEBUFFER_COMPLETE) {
            drainGlErrors("render-fbo-incomplete");
            restoreGlState(saved);
            return -2;
        }
        LOG_TO_FILE("[LinuxMpvGl] Recovered FBO[" << targetSlot << "] by re-attaching texture " << g_glTextures[targetSlot]);
    }
    drainGlErrors("pre-render");

    MpvOpenGlFbo fbo = {
        static_cast<int>(g_glFbos[targetSlot]),
        width,
        height,
        GL_RGBA8,
    };
    int flip = flipY ? 1 : 0;
    int block = 0;
    int depth = 8;
    MpvRenderParam params[] = {
        {CS3_MPV_RENDER_PARAM_OPENGL_FBO, &fbo},
        {CS3_MPV_RENDER_PARAM_FLIP_Y, &flip},
        {CS3_MPV_RENDER_PARAM_DEPTH, &depth},
        {CS3_MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME, &block},
        {CS3_MPV_RENDER_PARAM_INVALID, nullptr},
    };
    int rc = p_mpv_render_context_render(g_glRenderCtx, params);
    if (rc < 0) {
        LOG_TO_FILE("[LinuxMpvGl] mpv_render_context_render failed: " << mpvErrStr(rc));
        drainGlErrors("render-failed");
        restoreGlState(saved);
        return -1;
    }

    drainGlErrors("post-render");
    glFlush();
    g_glActiveSlot = targetSlot;
    restoreGlState(saved);
    return targetSlot;
}

JNIEXPORT jstring JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxMpvGlBridge_nativeGetGlInfo(
    JNIEnv* env, jclass) {
    const char* renderer = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
    const char* version = reinterpret_cast<const char*>(glGetString(GL_VERSION));
    std::string out = std::string(renderer ? renderer : "unknown") + " | " + (version ? version : "unknown");
    return env->NewStringUTF(out.c_str());
}

JNIEXPORT void JNICALL Java_com_lagradost_cloudstream3_desktop_os_linux_player_LinuxMpvGlBridge_nativeDestroyRenderContext(
    JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lk(g_glRenderMutex);
    destroyRenderContextLocked();
}

} // extern "C"

#endif // _WIN32
