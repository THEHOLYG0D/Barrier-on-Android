#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <linux/uinput.h>
#include <sys/ioctl.h>

static void emit(int fd, int type, int code, int val) {
    struct input_event ie;
    memset(&ie, 0, sizeof(ie));
    ie.type = type;
    ie.code = code;
    ie.value = val;
    write(fd, &ie, sizeof(ie));
}

int main(int argc, char *argv[]) {
    int width = 1080;
    int height = 2400;
    if (argc >= 3) {
        width = atoi(argv[1]);
        height = atoi(argv[2]);
    }
    if (width <= 0) width = 1080;
    if (height <= 0) height = 2400;

    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (fd < 0) {
        perror("Failed to open /dev/uinput");
        return 1;
    }

    ioctl(fd, UI_SET_EVBIT, EV_KEY);
    ioctl(fd, UI_SET_KEYBIT, BTN_LEFT);
    ioctl(fd, UI_SET_KEYBIT, BTN_RIGHT);
    ioctl(fd, UI_SET_KEYBIT, BTN_MIDDLE);
    ioctl(fd, UI_SET_KEYBIT, BTN_SIDE);
    ioctl(fd, UI_SET_KEYBIT, BTN_EXTRA);

    for (int k = 1; k < 248; k++) {
        ioctl(fd, UI_SET_KEYBIT, k);
    }

    ioctl(fd, UI_SET_EVBIT, EV_REL);
    ioctl(fd, UI_SET_RELBIT, REL_X);
    ioctl(fd, UI_SET_RELBIT, REL_Y);
    ioctl(fd, UI_SET_RELBIT, REL_WHEEL);
    ioctl(fd, UI_SET_RELBIT, REL_HWHEEL);

    struct uinput_user_dev uud;
    memset(&uud, 0, sizeof(uud));
    snprintf(uud.name, UINPUT_MAX_NAME_SIZE, "Barrier Virtual Input");
    uud.id.bustype = BUS_USB;
    uud.id.vendor = 0x1234;
    uud.id.product = 0x5678;
    uud.id.version = 1;

    if (write(fd, &uud, sizeof(uud)) < 0) {
        perror("Failed to write uinput_user_dev");
        close(fd);
        return 1;
    }

    if (ioctl(fd, UI_DEV_CREATE) < 0) {
        perror("Failed to create uinput device");
        close(fd);
        return 1;
    }

    fprintf(stdout, "READY\n");
    fflush(stdout);

    int last_x = -1, last_y = -1;
    char line[256];
    while (fgets(line, sizeof(line), stdin) != NULL) {
        char cmd;
        int a = 0, b = 0;
        if (sscanf(line, " %c %d %d", &cmd, &a, &b) >= 1) {
            if (cmd == 'M') {
                if (last_x < 0 || last_y < 0) {
                    // Sync cursor to (0,0) first, then move to (a,b)
                    emit(fd, EV_REL, REL_X, -width);
                    emit(fd, EV_REL, REL_Y, -height);
                    emit(fd, EV_SYN, SYN_REPORT, 0);
                    emit(fd, EV_REL, REL_X, a);
                    emit(fd, EV_REL, REL_Y, b);
                    emit(fd, EV_SYN, SYN_REPORT, 0);
                } else {
                    int dx = a - last_x;
                    int dy = b - last_y;
                    if (dx != 0 || dy != 0) {
                        emit(fd, EV_REL, REL_X, dx);
                        emit(fd, EV_REL, REL_Y, dy);
                        emit(fd, EV_SYN, SYN_REPORT, 0);
                    }
                }
                last_x = a;
                last_y = b;
            } else if (cmd == 'B') {
                int btn = BTN_LEFT;
                if (a == 2) btn = BTN_MIDDLE;
                else if (a == 3) btn = BTN_RIGHT;
                else if (a == 4) btn = BTN_SIDE;
                else if (a == 5) btn = BTN_EXTRA;
                emit(fd, EV_KEY, btn, b ? 1 : 0);
                emit(fd, EV_SYN, SYN_REPORT, 0);
            } else if (cmd == 'W') {
                if (b != 0) emit(fd, EV_REL, REL_WHEEL, b / 120);
                if (a != 0) emit(fd, EV_REL, REL_HWHEEL, a / 120);
                emit(fd, EV_SYN, SYN_REPORT, 0);
            } else if (cmd == 'K') {
                emit(fd, EV_KEY, a, b ? 1 : 0);
                emit(fd, EV_SYN, SYN_REPORT, 0);
            } else if (cmd == 'Q') {
                break;
            }
        }
    }

    ioctl(fd, UI_DEV_DESTROY);
    close(fd);
    return 0;
}
