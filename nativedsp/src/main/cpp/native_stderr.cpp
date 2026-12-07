/**
 * <h1>RF Analyzer - Native stderr to logcat</h1>
 *
 * Module:      native_stderr.cpp
 * Description: An Android app's stdout and stderr go nowhere, so the messages the vendored SDR
 *              drivers print (librtlsdr: the tuner found, "PLL not locked", claim and EEPROM
 *              errors; libhydrasdr's USB errors) would be lost. This sends both into logcat (tag
 *              "native-stderr") through a pipe read by one thread. A line repeated right away is
 *              logged once with its count. The pipe's write end is non-blocking: a driver never
 *              waits for this thread - when it can't keep up, lines are lost, not samples.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <poll.h>
#include <pthread.h>
#include <string>
#include <unistd.h>

#define TAG "native-stderr"

static std::atomic<bool> g_redirected{false};
static int g_readFd = -1;

static void flushRepeats(const std::string& line, int& repeats) {
    if (repeats > 0) {
        __android_log_print(ANDROID_LOG_INFO, TAG, "(the line above %d more times)", repeats);
        repeats = 0;
    }
}

static void* readerThread(void*) {
    char buf[1024];
    std::string pending;   // an incomplete line
    std::string lastLine;  // the last line logged
    int repeats = 0;       // how often lastLine came again since
    struct pollfd pfd = {g_readFd, POLLIN, 0};
    while (true) {
        int r = poll(&pfd, 1, 5000);
        if (r == 0) { // quiet for 5 s: report repeats now
            flushRepeats(lastLine, repeats);
            continue;
        }
        if (r < 0) continue; // EINTR
        ssize_t n = read(g_readFd, buf, sizeof(buf));
        if (n <= 0) break;
        pending.append(buf, static_cast<size_t>(n));
        size_t start = 0;
        size_t nl;
        while ((nl = pending.find('\n', start)) != std::string::npos) {
            std::string line = pending.substr(start, nl - start);
            start = nl + 1;
            if (line.empty()) continue;
            if (line == lastLine) {
                repeats++;
                continue;
            }
            flushRepeats(lastLine, repeats);
            __android_log_write(ANDROID_LOG_INFO, TAG, line.c_str());
            lastLine = line;
        }
        pending.erase(0, start);
        if (pending.size() > 4096) { // a "line" without end
            __android_log_write(ANDROID_LOG_INFO, TAG, pending.c_str());
            pending.clear();
        }
    }
    return nullptr;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_mantz_1it_nativedsp_NativeStderr_nativeRedirectToLogcat(JNIEnv*, jclass) {
    if (g_redirected.exchange(true)) return JNI_TRUE;
    int fds[2];
    if (pipe(fds) != 0) {
        g_redirected = false;
        return JNI_FALSE;
    }
    fcntl(fds[1], F_SETFL, fcntl(fds[1], F_GETFL) | O_NONBLOCK);
    fcntl(fds[0], F_SETFD, FD_CLOEXEC);
    fcntl(fds[1], F_SETFD, FD_CLOEXEC);
    g_readFd = fds[0];
    setvbuf(stdout, nullptr, _IOLBF, 0);
    setvbuf(stderr, nullptr, _IONBF, 0);
    dup2(fds[1], STDOUT_FILENO);
    dup2(fds[1], STDERR_FILENO);
    close(fds[1]);
    pthread_t thread;
    if (pthread_create(&thread, nullptr, readerThread, nullptr) != 0) return JNI_FALSE;
    pthread_detach(thread);
    pthread_setname_np(thread, "native-stderr");
    return JNI_TRUE;
}
