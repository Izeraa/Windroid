#include <jni.h>
#include <android/native_window_jni.h>
#include <unistd.h>
#include "wayland_wire_server.h"

static BridgeCompositorState g_state = {
    .lock = PTHREAD_MUTEX_INITIALIZER,
    .lock_initialized = 1,
    .socket_fd = -1,
    .client_fds = {-1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1},
    .client_count = 0,
    .running = 0,
    .width = 0,
    .height = 0,
    .pointer_x = 240.0f,
    .pointer_y = 240.0f,
    .pointer_down = 0,
    .right_click_frames = 0,
    .last_key_code = 0,
    .key_down = 0,
    .frame_count = 0,
    .native_window = NULL
};

JNIEXPORT void JNICALL
Java_org_wayland_xdgbridge_CompositorActivity_nativeStartCompositor(
    JNIEnv *env, jobject thiz, jobject surface, jstring runtime_dir, jint width, jint height) {
    (void)thiz;
    if (!surface || !runtime_dir) return;

    const char *dir = (*env)->GetStringUTFChars(env, runtime_dir, NULL);
    if (!dir) return;

    ANativeWindow *new_win = ANativeWindow_fromSurface(env, surface);

    pthread_mutex_lock(&g_state.lock);
    if (g_state.native_window) {
        ANativeWindow_release(g_state.native_window);
        g_state.native_window = NULL;
    }
    g_state.native_window = new_win;
    g_state.width = width;
    g_state.height = height;
    if (g_state.native_window) {
        ANativeWindow_setBuffersGeometry(g_state.native_window, 0, 0, WINDOW_FORMAT_RGBA_8888);
    }
    int started = bridge_compositor_start(&g_state, dir);
    pthread_mutex_unlock(&g_state.lock);

    (*env)->ReleaseStringUTFChars(env, runtime_dir, dir);
    if (started != 0) {
        return;
    }

    for (;;) {
        pthread_mutex_lock(&g_state.lock);
        int is_running = g_state.running;
        if (is_running) {
            bridge_compositor_poll_clients(&g_state);
            bridge_compositor_render_frame(&g_state);
        }
        pthread_mutex_unlock(&g_state.lock);

        if (!is_running) break;
        usleep(16666);
    }
}

JNIEXPORT void JNICALL
Java_org_wayland_xdgbridge_CompositorActivity_nativeResizeCompositor(
    JNIEnv *env, jobject thiz, jint width, jint height) {
    (void)env;
    (void)thiz;
    pthread_mutex_lock(&g_state.lock);
    g_state.width = width;
    g_state.height = height;
    if (g_state.native_window) {
        ANativeWindow_setBuffersGeometry(g_state.native_window, 0, 0, WINDOW_FORMAT_RGBA_8888);
    }
    pthread_mutex_unlock(&g_state.lock);
}

JNIEXPORT void JNICALL
Java_org_wayland_xdgbridge_CompositorActivity_nativeStopCompositor(JNIEnv *env, jobject thiz) {
    (void)env;
    (void)thiz;
    pthread_mutex_lock(&g_state.lock);
    bridge_compositor_stop(&g_state);
    if (g_state.native_window) {
        ANativeWindow_release(g_state.native_window);
        g_state.native_window = NULL;
    }
    pthread_mutex_unlock(&g_state.lock);
}

JNIEXPORT void JNICALL
Java_org_wayland_xdgbridge_CompositorActivity_nativeSendPointer(
    JNIEnv *env, jobject thiz, jint action, jfloat x, jfloat y) {
    (void)env;
    (void)thiz;
    pthread_mutex_lock(&g_state.lock);
    g_state.pointer_x = x;
    g_state.pointer_y = y;
    if (action == BRIDGE_POINTER_DOWN || action == BRIDGE_POINTER_MOVE) {
        g_state.pointer_down = 1;
    } else if (action == BRIDGE_POINTER_UP || action == BRIDGE_POINTER_CANCEL) {
        g_state.pointer_down = 0;
    } else if (action == BRIDGE_POINTER_RIGHT_CLICK) {
        g_state.right_click_frames = 25;
    }
    pthread_mutex_unlock(&g_state.lock);
}

JNIEXPORT void JNICALL
Java_org_wayland_xdgbridge_CompositorActivity_nativeSendKey(
    JNIEnv *env, jobject thiz, jint key_code, jboolean down) {
    (void)env;
    (void)thiz;
    pthread_mutex_lock(&g_state.lock);
    g_state.last_key_code = (int)key_code;
    g_state.key_down = down ? 1 : 0;
    pthread_mutex_unlock(&g_state.lock);
}

JNIEXPORT jint JNICALL
Java_org_wayland_xdgbridge_CompositorActivity_nativeGetConnectedClients(JNIEnv *env, jobject thiz) {
    (void)env;
    (void)thiz;
    pthread_mutex_lock(&g_state.lock);
    int count = g_state.client_count;
    pthread_mutex_unlock(&g_state.lock);
    return (jint)count;
}
