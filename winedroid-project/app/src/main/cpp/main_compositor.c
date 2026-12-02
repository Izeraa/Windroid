#include "wayland_wire_server.h"
#include <android/log.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

#define LOG_TAG "WineDroidWayland"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static void close_all_clients_locked(BridgeCompositorState *state) {
    for (int i = 0; i < BRIDGE_MAX_CLIENTS; i++) {
        if (state->client_fds[i] >= 0) {
            close(state->client_fds[i]);
            state->client_fds[i] = -1;
        }
    }
    state->client_count = 0;
}

int bridge_compositor_start(BridgeCompositorState *state, const char *runtime_dir) {
    if (!state || !runtime_dir) {
        return -1;
    }

    for (int i = 0; i < BRIDGE_MAX_CLIENTS; i++) {
        state->client_fds[i] = -1;
    }
    state->client_count = 0;

    setenv("XDG_RUNTIME_DIR", runtime_dir, 1);
    setenv("WAYLAND_DISPLAY", "wayland-0", 1);

    char sock_path[256];
    snprintf(sock_path, sizeof(sock_path), "%s/wayland-0", runtime_dir);
    unlink(sock_path);

    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
    if (fd < 0) {
        LOGE("Falha ao criar socket Unix Wayland: %s", strerror(errno));
        return -1;
    }

    struct sockaddr_un addr;
    memset(&addr, 0, sizeof(addr));
    addr.sun_family = AF_UNIX;
    if (strlen(sock_path) >= sizeof(addr.sun_path)) {
        LOGE("Caminho do socket excede sun_path: %s", sock_path);
        close(fd);
        return -1;
    }
    strncpy(addr.sun_path, sock_path, sizeof(addr.sun_path) - 1);

    if (bind(fd, (struct sockaddr *)&addr, sizeof(addr)) < 0) {
        LOGE("Falha ao vincular socket em %s: %s", sock_path, strerror(errno));
        close(fd);
        return -1;
    }

    if (listen(fd, 16) < 0) {
        LOGE("Falha em listen() no socket %s: %s", sock_path, strerror(errno));
        close(fd);
        return -1;
    }

    if (state->socket_fd >= 0) {
        close(state->socket_fd);
    }
    state->socket_fd = fd;
    state->running = 1;
    LOGI("Servidor Wayland + xdg-shell escutando em %s", sock_path);
    return 0;
}

void bridge_compositor_poll_clients(BridgeCompositorState *state) {
    if (!state || state->socket_fd < 0 || !state->running) {
        return;
    }

    /* Accept any pending Wayland client connections without blocking. */
    for (;;) {
        int cfd = accept(state->socket_fd, NULL, NULL);
        if (cfd < 0) {
            break;
        }
        int flags = fcntl(cfd, F_GETFL, 0);
        if (flags >= 0) {
            fcntl(cfd, F_SETFL, flags | O_NONBLOCK);
        }
        int stored = 0;
        for (int i = 0; i < BRIDGE_MAX_CLIENTS; i++) {
            if (state->client_fds[i] < 0) {
                state->client_fds[i] = cfd;
                state->client_count++;
                stored = 1;
                LOGI("Cliente Wayland conectado (fd=%d, total=%d)", cfd, state->client_count);
                break;
            }
        }
        if (!stored) {
            LOGI("Limite de clientes Wayland atingido; recusando fd=%d", cfd);
            close(cfd);
        }
    }

    /* Drain non-blocking wire frames and reap disconnected clients. */
    uint8_t scratch[512];
    for (int i = 0; i < BRIDGE_MAX_CLIENTS; i++) {
        int cfd = state->client_fds[i];
        if (cfd < 0) continue;

        ssize_t n = recv(cfd, scratch, sizeof(scratch), MSG_DONTWAIT);
        if (n == 0) {
            close(cfd);
            state->client_fds[i] = -1;
            if (state->client_count > 0) state->client_count--;
            LOGI("Cliente Wayland desconectado (fd=%d)", cfd);
        } else if (n < 0 && errno != EAGAIN && errno != EWOULDBLOCK) {
            close(cfd);
            state->client_fds[i] = -1;
            if (state->client_count > 0) state->client_count--;
        }
    }
}

void bridge_compositor_render_frame(BridgeCompositorState *state) {
    if (!state || !state->native_window || !state->running) {
        return;
    }

    ANativeWindow_Buffer buffer;
    if (ANativeWindow_lock(state->native_window, &buffer, NULL) != 0) {
        return;
    }

    if (!buffer.bits || buffer.width <= 0 || buffer.height <= 0 || buffer.stride < buffer.width) {
        ANativeWindow_unlockAndPost(state->native_window);
        return;
    }

    uint32_t *pixels = (uint32_t *)buffer.bits;
    int px = (int)state->pointer_x;
    int py = (int)state->pointer_y;
    if (px < 0) px = 0;
    if (py < 0) py = 0;
    if (px >= buffer.width) px = buffer.width - 1;
    if (py >= buffer.height) py = buffer.height - 1;

    const int is_down = state->pointer_down;
    const int is_right = state->right_click_frames > 0;
    const int client_bars = state->client_count > 8 ? 8 : state->client_count;

    for (int y = 0; y < buffer.height; y++) {
        uint32_t *row = pixels + y * buffer.stride;
        int grid_y = (y % 48 == 0);
        for (int x = 0; x < buffer.width; x++) {
            uint32_t color = 0xFF1A100C; /* Fundo slate escuro (#0C101A em ABGR) */
            if (grid_y || (x % 48 == 0)) {
                color = 0xFF2C1F19; /* Grade discreta 48px */
            }

            /* Indicadores discretos de clientes Wayland conectados no canto inferior esquerdo */
            if (y >= buffer.height - 18 && y <= buffer.height - 10 && client_bars > 0) {
                int slot = (x - 16) / 14;
                int offset = (x - 16) % 14;
                if (x >= 16 && slot >= 0 && slot < client_bars && offset < 10) {
                    color = 0xFF81B910; /* Verde esmeralda */
                }
            }

            int dx = x - px;
            int dy = y - py;
            int d2 = dx * dx + dy * dy;

            if (is_right && d2 <= 400 && d2 >= 225) {
                color = 0xFF0BB5F5; /* Anel âmbar para clique direito BTN_RIGHT */
            } else if (is_down && d2 <= 256 && d2 >= 144) {
                color = 0xFFFFFFFF; /* Halo branco quando pressionado */
            } else if (d2 <= 100) {
                color = 0xFFF6823B; /* Ponteiro azul (#3B82F6 em ABGR) */
            } else if (d2 <= 144) {
                color = 0xFFE2E8F0; /* Borda clara de alto contraste no ponteiro */
            }

            row[x] = color;
        }
    }

    if (state->right_click_frames > 0) {
        state->right_click_frames--;
    }
    state->frame_count++;

    ANativeWindow_unlockAndPost(state->native_window);
}

void bridge_compositor_stop(BridgeCompositorState *state) {
    if (!state) return;
    state->running = 0;
    close_all_clients_locked(state);
    if (state->socket_fd >= 0) {
        close(state->socket_fd);
        state->socket_fd = -1;
    }
}
