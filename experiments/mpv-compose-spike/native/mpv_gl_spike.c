#define _GNU_SOURCE
#include <GL/gl.h>
#include <GL/glext.h>
#include <GL/glx.h>
#include <dlfcn.h>
#include <jni.h>
#include <locale.h>
#include <mpv/client.h>
#include <mpv/render.h>
#include <mpv/render_gl.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static JavaVM *g_jvm = NULL;
static jclass g_bridge_class = NULL;
static jmethodID g_on_frame_method = NULL;

static mpv_handle *g_mpv = NULL;
static mpv_render_context *g_render_ctx = NULL;

static GLuint g_fbos[2] = { 0, 0 };
static GLuint g_textures[2] = { 0, 0 };
static int g_active_slot = 0;
static int g_tex_w = 0;
static int g_tex_h = 0;
static atomic_int g_frame_dirty = 0;

/* GL extension function pointers resolved via glXGetProcAddressARB */
typedef void (*glGenFramebuffers_fn)(GLsizei, GLuint *);
typedef void (*glDeleteFramebuffers_fn)(GLsizei, const GLuint *);
typedef void (*glBindFramebuffer_fn)(GLenum, GLuint);
typedef void (*glFramebufferTexture2D_fn)(GLenum, GLenum, GLenum, GLuint, GLint);
typedef GLenum (*glCheckFramebufferStatus_fn)(GLenum);
typedef void (*glUseProgram_fn)(GLuint);
typedef void (*glBindVertexArray_fn)(GLuint);
typedef void (*glActiveTexture_fn)(GLenum);

typedef void (*glBindBuffer_fn)(GLenum, GLuint);

static glGenFramebuffers_fn p_glGenFramebuffers = NULL;
static glDeleteFramebuffers_fn p_glDeleteFramebuffers = NULL;
static glBindFramebuffer_fn p_glBindFramebuffer = NULL;
static glFramebufferTexture2D_fn p_glFramebufferTexture2D = NULL;
static glCheckFramebufferStatus_fn p_glCheckFramebufferStatus = NULL;
static glUseProgram_fn p_glUseProgram = NULL;
static glBindVertexArray_fn p_glBindVertexArray = NULL;
static glActiveTexture_fn p_glActiveTexture = NULL;
static glBindBuffer_fn p_glBindBuffer = NULL;

static void *resolve_gl_proc(void *ctx, const char *name) {
    (void)ctx;
    void *p = (void *)glXGetProcAddressARB((const GLubyte *)name);
    if (!p) {
        p = dlsym(RTLD_DEFAULT, name);
    }
    return p;
}

static int ensure_gl_funcs(void) {
    if (p_glGenFramebuffers && p_glBindFramebuffer && p_glFramebufferTexture2D && p_glCheckFramebufferStatus) {
        return 1;
    }
    p_glGenFramebuffers = (glGenFramebuffers_fn)resolve_gl_proc(NULL, "glGenFramebuffers");
    p_glDeleteFramebuffers = (glDeleteFramebuffers_fn)resolve_gl_proc(NULL, "glDeleteFramebuffers");
    p_glBindFramebuffer = (glBindFramebuffer_fn)resolve_gl_proc(NULL, "glBindFramebuffer");
    p_glFramebufferTexture2D = (glFramebufferTexture2D_fn)resolve_gl_proc(NULL, "glFramebufferTexture2D");
    p_glCheckFramebufferStatus = (glCheckFramebufferStatus_fn)resolve_gl_proc(NULL, "glCheckFramebufferStatus");
    p_glUseProgram = (glUseProgram_fn)resolve_gl_proc(NULL, "glUseProgram");
    p_glBindVertexArray = (glBindVertexArray_fn)resolve_gl_proc(NULL, "glBindVertexArray");
    p_glActiveTexture = (glActiveTexture_fn)resolve_gl_proc(NULL, "glActiveTexture");
    p_glBindBuffer = (glBindBuffer_fn)resolve_gl_proc(NULL, "glBindBuffer");
    return (p_glGenFramebuffers && p_glBindFramebuffer && p_glFramebufferTexture2D && p_glCheckFramebufferStatus);
}

typedef struct {
    GLint draw_fbo;
    GLint read_fbo;
    GLint tex_2d;
    GLint active_tex;
    GLint array_buf;
    GLint unpack_buf;
    GLint pack_buf;
    GLint unpack_align;
    GLint unpack_row_len;
    GLint viewport[4];
    GLint scissor_box[4];
    GLboolean scissor_enabled;
    GLboolean blend_enabled;
    GLboolean depth_enabled;
    GLboolean stencil_enabled;
    GLboolean cull_enabled;
    GLboolean dither_enabled;
    GLboolean color_mask[4];
    GLfloat clear_color[4];
    GLint program;
    GLint vao;
} SavedGlState;

static void save_gl_state(SavedGlState *s) {
    memset(s, 0, sizeof(*s));
    glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &s->draw_fbo);
    glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &s->read_fbo);
    glGetIntegerv(GL_ACTIVE_TEXTURE, &s->active_tex);
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &s->tex_2d);
    glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &s->array_buf);
    glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &s->unpack_buf);
    glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, &s->pack_buf);
    glGetIntegerv(GL_UNPACK_ALIGNMENT, &s->unpack_align);
    glGetIntegerv(GL_UNPACK_ROW_LENGTH, &s->unpack_row_len);
    glGetIntegerv(GL_VIEWPORT, s->viewport);
    glGetIntegerv(GL_SCISSOR_BOX, s->scissor_box);
    s->scissor_enabled = glIsEnabled(GL_SCISSOR_TEST);
    s->blend_enabled = glIsEnabled(GL_BLEND);
    s->depth_enabled = glIsEnabled(GL_DEPTH_TEST);
    s->stencil_enabled = glIsEnabled(GL_STENCIL_TEST);
    s->cull_enabled = glIsEnabled(GL_CULL_FACE);
    s->dither_enabled = glIsEnabled(GL_DITHER);
    glGetBooleanv(GL_COLOR_WRITEMASK, s->color_mask);
    glGetFloatv(GL_COLOR_CLEAR_VALUE, s->clear_color);
    glGetIntegerv(GL_CURRENT_PROGRAM, &s->program);
    glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &s->vao);
}

static void restore_gl_state(const SavedGlState *s) {
    if (p_glBindFramebuffer) {
        p_glBindFramebuffer(GL_DRAW_FRAMEBUFFER, (GLuint)s->draw_fbo);
        p_glBindFramebuffer(GL_READ_FRAMEBUFFER, (GLuint)s->read_fbo);
    }
    if (p_glActiveTexture) p_glActiveTexture((GLenum)s->active_tex);
    glBindTexture(GL_TEXTURE_2D, (GLuint)s->tex_2d);
    if (p_glBindBuffer) {
        p_glBindBuffer(GL_ARRAY_BUFFER, (GLuint)s->array_buf);
        p_glBindBuffer(GL_PIXEL_UNPACK_BUFFER, (GLuint)s->unpack_buf);
        p_glBindBuffer(GL_PIXEL_PACK_BUFFER, (GLuint)s->pack_buf);
    }
    glPixelStorei(GL_UNPACK_ALIGNMENT, s->unpack_align);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, s->unpack_row_len);
    glViewport(s->viewport[0], s->viewport[1], s->viewport[2], s->viewport[3]);
    glScissor(s->scissor_box[0], s->scissor_box[1], s->scissor_box[2], s->scissor_box[3]);
    if (s->scissor_enabled) glEnable(GL_SCISSOR_TEST); else glDisable(GL_SCISSOR_TEST);
    if (s->blend_enabled) glEnable(GL_BLEND); else glDisable(GL_BLEND);
    if (s->depth_enabled) glEnable(GL_DEPTH_TEST); else glDisable(GL_DEPTH_TEST);
    if (s->stencil_enabled) glEnable(GL_STENCIL_TEST); else glDisable(GL_STENCIL_TEST);
    if (s->cull_enabled) glEnable(GL_CULL_FACE); else glDisable(GL_CULL_FACE);
    if (s->dither_enabled) glEnable(GL_DITHER); else glDisable(GL_DITHER);
    glColorMask(s->color_mask[0], s->color_mask[1], s->color_mask[2], s->color_mask[3]);
    glClearColor(s->clear_color[0], s->clear_color[1], s->clear_color[2], s->clear_color[3]);
    if (p_glUseProgram) p_glUseProgram((GLuint)s->program);
    if (p_glBindVertexArray) p_glBindVertexArray((GLuint)s->vao);
}

static void on_mpv_render_update(void *ctx) {
    (void)ctx;
    atomic_store(&g_frame_dirty, 1);
    if (!g_jvm || !g_bridge_class || !g_on_frame_method) return;

    JNIEnv *env = NULL;
    jint status = (*g_jvm)->GetEnv(g_jvm, (void **)&env, JNI_VERSION_1_6);
    if (status == JNI_EDETACHED) {
        if ((*g_jvm)->AttachCurrentThreadAsDaemon(g_jvm, (void **)&env, NULL) != JNI_OK) {
            return;
        }
    } else if (status != JNI_OK) {
        return;
    }
    (*env)->CallStaticVoidMethod(env, g_bridge_class, g_on_frame_method);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
    }
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    g_jvm = vm;
    return JNI_VERSION_1_6;
}

JNIEXPORT jint JNICALL Java_spike_mpv_MpvGlBridge_nativeInitMpv(
    JNIEnv *env, jclass clazz, jstring j_hwdec) {
    if (!g_bridge_class) {
        g_bridge_class = (jclass)(*env)->NewGlobalRef(env, clazz);
        g_on_frame_method = (*env)->GetStaticMethodID(env, g_bridge_class, "onMpvFrameAvailable", "()V");
    }
    setlocale(LC_NUMERIC, "C");

    if (g_mpv) return 0;
    g_mpv = mpv_create();
    if (!g_mpv) {
        fprintf(stderr, "[mpv-spike] mpv_create() returned NULL\n");
        return -1;
    }

    mpv_set_option_string(g_mpv, "terminal", "yes");
    mpv_set_option_string(g_mpv, "msg-level", "all=warn,cplayer=info,vd=info,vo=info,ffmpeg=warn");
    mpv_set_option_string(g_mpv, "vo", "libmpv");
    mpv_set_option_string(g_mpv, "gpu-api", "opengl");
    mpv_set_option_string(g_mpv, "osc", "no");
    mpv_set_option_string(g_mpv, "osd-level", "0");
    mpv_set_option_string(g_mpv, "osd-bar", "no");
    mpv_set_option_string(g_mpv, "input-default-bindings", "no");
    mpv_set_option_string(g_mpv, "input-vo-keyboard", "no");
    mpv_set_option_string(g_mpv, "keep-open", "yes");
    mpv_set_option_string(g_mpv, "idle", "yes");
    mpv_set_option_string(g_mpv, "ytdl", "no");
    mpv_set_option_string(g_mpv, "framedrop", "vo");
    mpv_set_option_string(g_mpv, "cache", "yes");
    mpv_set_option_string(g_mpv, "cache-secs", "30");
    mpv_set_option_string(g_mpv, "user-agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");

    const char *hwdec = j_hwdec ? (*env)->GetStringUTFChars(env, j_hwdec, NULL) : "auto-safe";
    mpv_set_option_string(g_mpv, "hwdec", hwdec ? hwdec : "auto-safe");
    if (j_hwdec && hwdec) (*env)->ReleaseStringUTFChars(env, j_hwdec, hwdec);

    int rc = mpv_initialize(g_mpv);
    if (rc < 0) {
        fprintf(stderr, "[mpv-spike] mpv_initialize failed: %s\n", mpv_error_string(rc));
        mpv_terminate_destroy(g_mpv);
        g_mpv = NULL;
        return rc;
    }
    return 0;
}

JNIEXPORT jint JNICALL Java_spike_mpv_MpvGlBridge_nativeInitGlRenderContext(
    JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    if (!g_mpv) return -1;
    if (g_render_ctx) return 0;

    GLXContext glx_ctx = glXGetCurrentContext();
    Display *dpy = glXGetCurrentDisplay();
    if (!glx_ctx) {
        fprintf(stderr, "[mpv-spike] ERROR: No current GLX context on render thread!\n");
        return -2;
    }
    if (!ensure_gl_funcs()) {
        fprintf(stderr, "[mpv-spike] ERROR: Failed resolving OpenGL FBO functions!\n");
        return -3;
    }

    const char *renderer = (const char *)glGetString(GL_RENDERER);
    const char *version = (const char *)glGetString(GL_VERSION);
    fprintf(stderr, "[mpv-spike] GL_RENDERER=%s | GL_VERSION=%s | dpy=%p | ctx=%p\n",
            renderer ? renderer : "null", version ? version : "null", (void *)dpy, (void *)glx_ctx);

    mpv_opengl_init_params gl_init = {
        .get_proc_address = resolve_gl_proc,
        .get_proc_address_ctx = NULL,
    };
    int advanced = 0;
    mpv_render_param params[5];
    int idx = 0;
    params[idx++] = (mpv_render_param){ MPV_RENDER_PARAM_API_TYPE, (void *)MPV_RENDER_API_TYPE_OPENGL };
    params[idx++] = (mpv_render_param){ MPV_RENDER_PARAM_OPENGL_INIT_PARAMS, &gl_init };
    if (dpy) {
        params[idx++] = (mpv_render_param){ MPV_RENDER_PARAM_X11_DISPLAY, dpy };
    }
    params[idx++] = (mpv_render_param){ MPV_RENDER_PARAM_ADVANCED_CONTROL, &advanced };
    params[idx++] = (mpv_render_param){ MPV_RENDER_PARAM_INVALID, NULL };

    SavedGlState saved;
    save_gl_state(&saved);
    int rc = mpv_render_context_create(&g_render_ctx, g_mpv, params);
    if (rc < 0) {
        fprintf(stderr, "[mpv-spike] mpv_render_context_create failed: %s\n", mpv_error_string(rc));
        restore_gl_state(&saved);
        return rc;
    }

    if (!g_fbos[0]) {
        p_glGenFramebuffers(2, g_fbos);
    }
    mpv_render_context_set_update_callback(g_render_ctx, on_mpv_render_update, NULL);
    restore_gl_state(&saved);
    return 0;
}

/* Allocates a brand new GL_TEXTURE_2D and attaches it to g_fbos[slot].
 * Clears it to opaque black so no uninitialized VRAM ever shows up.
 * Ownership of the returned texture ID is transferred to Skia via Image.adoptTextureFrom().
 * Caller must call nativeDetachFbos() before closing the Skia Images! */
JNIEXPORT jint JNICALL Java_spike_mpv_MpvGlBridge_nativeCreateAndAttachTexture(
    JNIEnv *env, jclass clazz, jint slot, jint width, jint height) {
    (void)env;
    (void)clazz;
    if (!g_render_ctx || slot < 0 || slot > 1 || !g_fbos[slot] || width <= 0 || height <= 0) return 0;

    SavedGlState saved;
    save_gl_state(&saved);

    GLuint tex = 0;
    glGenTextures(1, &tex);
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);

    p_glBindFramebuffer(GL_FRAMEBUFFER, g_fbos[slot]);
    p_glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
    GLenum status = p_glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (status != GL_FRAMEBUFFER_COMPLETE) {
        fprintf(stderr, "[mpv-spike] ERROR: FBO[%d] incomplete (0x%x) for %dx%d\n", slot, status, width, height);
        p_glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
        glDeleteTextures(1, &tex);
        restore_gl_state(&saved);
        return 0;
    }

    glDisable(GL_SCISSOR_TEST);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);

    g_textures[slot] = tex;
    g_tex_w = width;
    g_tex_h = height;
    atomic_store(&g_frame_dirty, 1);

    restore_gl_state(&saved);
    return (jint)tex;
}

JNIEXPORT void JNICALL Java_spike_mpv_MpvGlBridge_nativeDetachFbos(
    JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    if (!p_glBindFramebuffer || !p_glFramebufferTexture2D) return;
    SavedGlState saved;
    save_gl_state(&saved);
    for (int i = 0; i < 2; ++i) {
        if (g_fbos[i]) {
            p_glBindFramebuffer(GL_FRAMEBUFFER, g_fbos[i]);
            p_glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
        }
        g_textures[i] = 0;
    }
    restore_gl_state(&saved);
}

/* Returns active slot index (0 or 1) that holds the newest complete frame, or -1 if unchanged. */
JNIEXPORT jint JNICALL Java_spike_mpv_MpvGlBridge_nativeRenderFrame(
    JNIEnv *env, jclass clazz, jint width, jint height, jboolean flipY, jboolean forceRender, jboolean useFinish) {
    (void)env;
    (void)clazz;
    if (!g_render_ctx || !g_fbos[0] || !g_textures[0] || !g_textures[1] || width <= 0 || height <= 0) {
        return -1;
    }

    uint64_t flags = mpv_render_context_update(g_render_ctx);
    int dirty = atomic_exchange(&g_frame_dirty, 0);
    if (!forceRender && !dirty && !(flags & MPV_RENDER_UPDATE_FRAME)) {
        return -1;
    }

    int target_slot = 1 - g_active_slot;
    SavedGlState saved;
    save_gl_state(&saved);

    // Give mpv clean GL defaults before rendering into the ping-pong FBO
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_BLEND);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    if (p_glBindBuffer) {
        p_glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        p_glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
    }

    mpv_opengl_fbo fbo = {
        .fbo = (int)g_fbos[target_slot],
        .w = width,
        .h = height,
        .internal_format = GL_RGBA8,
    };
    int flip = flipY ? 1 : 0;
    int block = 0;
    int depth = 8;
    mpv_render_param params[] = {
        { MPV_RENDER_PARAM_OPENGL_FBO, &fbo },
        { MPV_RENDER_PARAM_FLIP_Y, &flip },
        { MPV_RENDER_PARAM_DEPTH, &depth },
        { MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME, &block },
        { MPV_RENDER_PARAM_INVALID, NULL },
    };
    int rc = mpv_render_context_render(g_render_ctx, params);
    if (rc < 0) {
        fprintf(stderr, "[mpv-spike] mpv_render_context_render failed: %s\n", mpv_error_string(rc));
        restore_gl_state(&saved);
        return -1;
    }

    if (useFinish) {
        glFinish();
    } else {
        glFlush();
    }

    g_active_slot = target_slot;
    restore_gl_state(&saved);
    return target_slot;
}

JNIEXPORT void JNICALL Java_spike_mpv_MpvGlBridge_nativeLoadUrl(
    JNIEnv *env, jclass clazz, jstring j_url) {
    (void)clazz;
    if (!g_mpv || !j_url) return;
    const char *url = (*env)->GetStringUTFChars(env, j_url, NULL);
    if (!url) return;
    const char *cmd[] = { "loadfile", url, "replace", NULL };
    mpv_command_async(g_mpv, 0, cmd);
    (*env)->ReleaseStringUTFChars(env, j_url, url);
}

JNIEXPORT void JNICALL Java_spike_mpv_MpvGlBridge_nativeCommandString(
    JNIEnv *env, jclass clazz, jstring j_cmd) {
    (void)clazz;
    if (!g_mpv || !j_cmd) return;
    const char *cmd = (*env)->GetStringUTFChars(env, j_cmd, NULL);
    if (!cmd) return;
    mpv_command_string(g_mpv, cmd);
    (*env)->ReleaseStringUTFChars(env, j_cmd, cmd);
}

JNIEXPORT void JNICALL Java_spike_mpv_MpvGlBridge_nativeSetPropertyString(
    JNIEnv *env, jclass clazz, jstring j_name, jstring j_val) {
    (void)clazz;
    if (!g_mpv || !j_name || !j_val) return;
    const char *name = (*env)->GetStringUTFChars(env, j_name, NULL);
    const char *val = (*env)->GetStringUTFChars(env, j_val, NULL);
    if (name && val) {
        mpv_set_property_string(g_mpv, name, val);
    }
    if (name) (*env)->ReleaseStringUTFChars(env, j_name, name);
    if (val) (*env)->ReleaseStringUTFChars(env, j_val, val);
}

JNIEXPORT jdouble JNICALL Java_spike_mpv_MpvGlBridge_nativeGetDouble(
    JNIEnv *env, jclass clazz, jstring j_prop, jdouble fallback) {
    (void)clazz;
    if (!g_mpv || !j_prop) return fallback;
    const char *prop = (*env)->GetStringUTFChars(env, j_prop, NULL);
    double val = fallback;
    if (prop) {
        if (mpv_get_property(g_mpv, prop, MPV_FORMAT_DOUBLE, &val) < 0) val = fallback;
        (*env)->ReleaseStringUTFChars(env, j_prop, prop);
    }
    return val;
}

JNIEXPORT jlong JNICALL Java_spike_mpv_MpvGlBridge_nativeGetLong(
    JNIEnv *env, jclass clazz, jstring j_prop, jlong fallback) {
    (void)clazz;
    if (!g_mpv || !j_prop) return fallback;
    const char *prop = (*env)->GetStringUTFChars(env, j_prop, NULL);
    int64_t val = fallback;
    if (prop) {
        if (mpv_get_property(g_mpv, prop, MPV_FORMAT_INT64, &val) < 0) val = fallback;
        (*env)->ReleaseStringUTFChars(env, j_prop, prop);
    }
    return (jlong)val;
}

JNIEXPORT jboolean JNICALL Java_spike_mpv_MpvGlBridge_nativeGetFlag(
    JNIEnv *env, jclass clazz, jstring j_prop, jboolean fallback) {
    (void)clazz;
    if (!g_mpv || !j_prop) return fallback;
    const char *prop = (*env)->GetStringUTFChars(env, j_prop, NULL);
    int val = fallback ? 1 : 0;
    if (prop) {
        if (mpv_get_property(g_mpv, prop, MPV_FORMAT_FLAG, &val) < 0) val = fallback ? 1 : 0;
        (*env)->ReleaseStringUTFChars(env, j_prop, prop);
    }
    return val ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL Java_spike_mpv_MpvGlBridge_nativeGetString(
    JNIEnv *env, jclass clazz, jstring j_prop) {
    (void)clazz;
    if (!g_mpv || !j_prop) return NULL;
    const char *prop = (*env)->GetStringUTFChars(env, j_prop, NULL);
    jstring result = NULL;
    if (prop) {
        char *val = mpv_get_property_string(g_mpv, prop);
        if (val) {
            result = (*env)->NewStringUTF(env, val);
            mpv_free(val);
        }
        (*env)->ReleaseStringUTFChars(env, j_prop, prop);
    }
    return result;
}

JNIEXPORT jstring JNICALL Java_spike_mpv_MpvGlBridge_nativeGetGlInfo(
    JNIEnv *env, jclass clazz) {
    (void)clazz;
    const char *renderer = (const char *)glGetString(GL_RENDERER);
    const char *version = (const char *)glGetString(GL_VERSION);
    char buf[512];
    snprintf(buf, sizeof(buf), "%s | %s",
             renderer ? renderer : "no-renderer",
             version ? version : "no-version");
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT void JNICALL Java_spike_mpv_MpvGlBridge_nativeDrainEvents(
    JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    if (!g_mpv) return;
    while (1) {
        mpv_event *ev = mpv_wait_event(g_mpv, 0.0);
        if (!ev || ev->event_id == MPV_EVENT_NONE) break;
        if (ev->event_id == MPV_EVENT_END_FILE && ev->data) {
            mpv_event_end_file *ef = (mpv_event_end_file *)ev->data;
            if (ef->reason == MPV_END_FILE_REASON_ERROR) {
                fprintf(stderr, "[mpv-spike] END_FILE ERROR: %s\n", mpv_error_string(ef->error));
            }
        }
    }
}

JNIEXPORT void JNICALL Java_spike_mpv_MpvGlBridge_nativeDestroy(
    JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    if (g_render_ctx) {
        mpv_render_context_set_update_callback(g_render_ctx, NULL, NULL);
        mpv_render_context_free(g_render_ctx);
        g_render_ctx = NULL;
    }
    if (g_fbos[0] && p_glDeleteFramebuffers) {
        p_glDeleteFramebuffers(2, g_fbos);
        g_fbos[0] = 0;
        g_fbos[1] = 0;
    }
    g_textures[0] = 0;
    g_textures[1] = 0;
    if (g_mpv) {
        mpv_terminate_destroy(g_mpv);
        g_mpv = NULL;
    }
}
