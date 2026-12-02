#ifndef WAYLAND_WIRE_SERVER_H
#define WAYLAND_WIRE_SERVER_H

#include <android/native_window.h>
#include <pthread.h>
#include <stdint.h>

#define BRIDGE_MAX_CLIENTS 16
#define BRIDGE_POINTER_DOWN 0
#define BRIDGE_POINTER_UP 1
#define BRIDGE_POINTER_MOVE 2
#define BRIDGE_POINTER_CANCEL 3
#define BRIDGE_POINTER_RIGHT_CLICK 99

typedef struct {
    pthread_mutex_t lock;
    int lock_initialized;
    int socket_fd;
    int client_fds[BRIDGE_MAX_CLIENTS];
    int client_count;
    int running;
    int width;
    int height;
    float pointer_x;
    float pointer_y;
    int pointer_down;
    int right_click_frames;
    int last_key_code;
    int key_down;
    uint64_t frame_count;
    ANativeWindow *native_window;
} BridgeCompositorState;

int bridge_compositor_start(BridgeCompositorState *state, const char *runtime_dir);
void bridge_compositor_poll_clients(BridgeCompositorState *state);
void bridge_compositor_render_frame(BridgeCompositorState *state);
void bridge_compositor_stop(BridgeCompositorState *state);

#endif
