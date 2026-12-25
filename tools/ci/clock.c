/*
 * The clock on the wall for the test processes, put there by LD_PRELOAD: it starts at STARTS_AT, in seconds since 1970, and goes on from there.
 * The clock that measures how long things take isn't touched, so no wait gets longer or shorter. clock.sh makes the library.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <sys/time.h>
#include <time.h>

static int (*real_clock_gettime)(clockid_t, struct timespec *);
static time_t ahead;

__attribute__((constructor)) static void start(void) {
    struct timespec now;
    if (real_clock_gettime) return;
    real_clock_gettime = dlsym(RTLD_NEXT, "clock_gettime");
    real_clock_gettime(CLOCK_REALTIME, &now);
    ahead = STARTS_AT - now.tv_sec;
}

int clock_gettime(clockid_t clock, struct timespec *time) {
    int result;
    start();
    result = real_clock_gettime(clock, time);
    if (result == 0 && (clock == CLOCK_REALTIME || clock == CLOCK_REALTIME_COARSE)) time->tv_sec += ahead;
    return result;
}

int gettimeofday(struct timeval *restrict time, void *restrict zone) {
    struct timespec now;
    (void) zone;
    clock_gettime(CLOCK_REALTIME, &now);
    time->tv_sec = now.tv_sec;
    time->tv_usec = now.tv_nsec / 1000;
    return 0;
}

time_t time(time_t *out) {
    struct timespec now;
    clock_gettime(CLOCK_REALTIME, &now);
    if (out) *out = now.tv_sec;
    return now.tv_sec;
}
