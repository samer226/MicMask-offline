// MicMask — GPL-3.0-or-later
// Zygisk stage marks (for start-up and in-process feeding diagnosis): appends a line to /dev/micmask/zyg. Shared by loader and backend.
// post-fs-data.sh creates the file (0666, micmask_shm label, sepolicy lets zygote and appdomain append),
// service.sh collects it as cur/zyg.txt in the diagnosis folder. One open+write+close each; nothing more once the file exceeds 64 KB.
// Line: <unix seconds> <pid> <text>
#pragma once
#include <cstdarg>
#include <cstdio>
#include <ctime>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

namespace mm {
constexpr const char* ZYG_MARK = "/dev/micmask/zyg";

inline void zmark(const char* fmt, ...) __attribute__((format(printf, 1, 2)));
inline void zmark(const char* fmt, ...) {
    int fd = open(ZYG_MARK, O_WRONLY | O_APPEND | O_CLOEXEC);
    if (fd < 0) return;
    struct stat st {};
    if (fstat(fd, &st) != 0 || st.st_size > 65536) { close(fd); return; }
    char b[320];
    int n = snprintf(b, sizeof(b), "%ld %d ", long(time(nullptr)), int(getpid()));
    if (n < 0) n = 0;
    va_list ap;
    va_start(ap, fmt);
    int m = vsnprintf(b + n, sizeof(b) - size_t(n), fmt, ap);
    va_end(ap);
    if (m > 0) n += m;
    if (n > int(sizeof(b)) - 2) n = int(sizeof(b)) - 2;
    b[n++] = '\n';
    ssize_t w = write(fd, b, size_t(n));
    (void)w;
    close(fd);
}

/** CLOCK_MONOTONIC in milliseconds (to measure times) */
inline long long monoMs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}
/** CLOCK_MONOTONIC in microseconds */
inline long long monoUs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long)ts.tv_sec * 1000000 + ts.tv_nsec / 1000;
}
}  // namespace mm
