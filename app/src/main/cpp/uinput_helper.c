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

static int create_touch_device(int width, int height) {
    int tfd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (tfd < 0) return -1;

    ioctl(tfd, UI_SET_PROPBIT, INPUT_PROP_DIRECT);
    ioctl(tfd, UI_SET_EVBIT, EV_KEY);
    ioctl(tfd, UI_SET_KEYBIT, BTN_TOUCH);
    ioctl(tfd, UI_SET_EVBIT, EV_ABS);
    ioctl(tfd, UI_SET_ABSBIT, ABS_MT_SLOT);
    ioctl(tfd, UI_SET_ABSBIT, ABS_MT_TRACKING_ID);
    ioctl(tfd, UI_SET_ABSBIT, ABS_MT_POSITION_X);
    ioctl(tfd, UI_SET_ABSBIT, ABS_MT_POSITION_Y);

    struct uinput_user_dev uud;
    memset(&uud, 0, sizeof(uud));
    snprintf(uud.name, UINPUT_MAX_NAME_SIZE, "Barrier Virtual Touch");
    uud.id.bustype = BUS_VIRTUAL;
    uud.id.vendor = 0x1234;
    uud.id.product = 0x5679;
    uud.id.version = 1;

    uud.absmin[ABS_MT_SLOT] = 0;
    uud.absmax[ABS_MT_SLOT] = 9;
    uud.absmin[ABS_MT_TRACKING_ID] = 0;
    uud.absmax[ABS_MT_TRACKING_ID] = 65535;
    uud.absmin[ABS_MT_POSITION_X] = 0;
    uud.absmax[ABS_MT_POSITION_X] = width - 1;
    uud.absmin[ABS_MT_POSITION_Y] = 0;
    uud.absmax[ABS_MT_POSITION_Y] = height - 1;

    if (write(tfd, &uud, sizeof(uud)) < 0 || ioctl(tfd, UI_DEV_CREATE) < 0) {
        close(tfd);
        return -1;
    }
    return tfd;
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

    int min_dim = width < height ? width : height;
    int max_dim = width > height ? width : height;
    int tfd = create_touch_device(min_dim, max_dim);
    int active_touches = 0;
    int slot_active[10] = {0};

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
            } else if (cmd == 'T' && tfd >= 0) {
                int slot = 0, tx = 0, ty = 0, down = 0;
                if (sscanf(line, " T %d %d %d %d", &slot, &tx, &ty, &down) == 4 && slot >= 0 && slot < 10) {
                    emit(tfd, EV_ABS, ABS_MT_SLOT, slot);
                    if (down) {
                        if (!slot_active[slot]) {
                            slot_active[slot] = 1;
                            active_touches++;
                        }
                        emit(tfd, EV_ABS, ABS_MT_TRACKING_ID, slot + 1);
                        emit(tfd, EV_ABS, ABS_MT_POSITION_X, tx);
                        emit(tfd, EV_ABS, ABS_MT_POSITION_Y, ty);
                        if (active_touches == 1) emit(tfd, EV_KEY, BTN_TOUCH, 1);
                    } else {
                        if (slot_active[slot]) {
                            slot_active[slot] = 0;
                            if (active_touches > 0) active_touches--;
                        }
                        emit(tfd, EV_ABS, ABS_MT_TRACKING_ID, -1);
                        if (active_touches == 0) emit(tfd, EV_KEY, BTN_TOUCH, 0);
                    }
                    emit(tfd, EV_SYN, SYN_REPORT, 0);
                }
            } else if (cmd == 'S' && tfd >= 0) {
                int x1 = 0, y1 = 0, x2 = 0, y2 = 0, dur = 120;
                if (sscanf(line, " S %d %d %d %d %d", &x1, &y1, &x2, &y2, &dur) >= 4) {
                    int steps = 8;
                    int delay_us = (dur * 1000) / steps;
                    emit(tfd, EV_ABS, ABS_MT_SLOT, 9);
                    emit(tfd, EV_ABS, ABS_MT_TRACKING_ID, 10);
                    emit(tfd, EV_ABS, ABS_MT_POSITION_X, x1);
                    emit(tfd, EV_ABS, ABS_MT_POSITION_Y, y1);
                    if (active_touches == 0) emit(tfd, EV_KEY, BTN_TOUCH, 1);
                    emit(tfd, EV_SYN, SYN_REPORT, 0);
                    for (int i = 1; i <= steps; i++) {
                        usleep(delay_us);
                        int cx = x1 + ((x2 - x1) * i) / steps;
                        int cy = y1 + ((y2 - y1) * i) / steps;
                        emit(tfd, EV_ABS, ABS_MT_SLOT, 9);
                        emit(tfd, EV_ABS, ABS_MT_POSITION_X, cx);
                        emit(tfd, EV_ABS, ABS_MT_POSITION_Y, cy);
                        emit(tfd, EV_SYN, SYN_REPORT, 0);
                    }
                    emit(tfd, EV_ABS, ABS_MT_SLOT, 9);
                    emit(tfd, EV_ABS, ABS_MT_TRACKING_ID, -1);
                    if (active_touches == 0) emit(tfd, EV_KEY, BTN_TOUCH, 0);
                    emit(tfd, EV_SYN, SYN_REPORT, 0);
                }
            } else if (cmd == 'Q') {
                break;
            }
        }
    }

    if (tfd >= 0) {
        ioctl(tfd, UI_DEV_DESTROY);
        close(tfd);
    }
    ioctl(fd, UI_DEV_DESTROY);
    close(fd);
    return 0;
}
