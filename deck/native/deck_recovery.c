#include "deck_recovery.h"
#include <fcntl.h>
#include <sys/file.h>
#include <unistd.h>
int tt_claim_recovery(const char *path) {
    int fd = open(path, O_RDWR | O_CREAT | O_CLOEXEC, 0600);
    if (fd >= 0 && flock(fd, LOCK_EX | LOCK_NB) < 0) {
        close(fd);
        return -1;
    }
    return fd;
}
