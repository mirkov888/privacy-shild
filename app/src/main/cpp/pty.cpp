// PTY asli untuk Mora Shield: buka pseudo-terminal, fork shell,
// atur ukuran jendela. Dipakai tab Terminal mode PTY (TUI).
#include <jni.h>
#include <fcntl.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>
#include <signal.h>
#include <android/log.h>

#define LOG_TAG "MoraPty"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static void set_winsize(int fd, int rows, int cols) {
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short) rows;
    ws.ws_col = (unsigned short) cols;
    ioctl(fd, TIOCSWINSZ, &ws);
}

// Mengembalikan intArray {masterFd, pid} atau null bila gagal.
extern "C" JNIEXPORT jintArray JNICALL
Java_com_mora_shield_PtyNative_create(JNIEnv *env, jobject /*thiz*/, jstring cmd, jint rows, jint cols) {
    const char *cmdStr = env->GetStringUTFChars(cmd, nullptr);
    if (cmdStr == nullptr) return nullptr;

    int master = posix_openpt(O_RDWR | O_NOCTTY);
    if (master < 0) {
        LOGE("posix_openpt gagal");
        env->ReleaseStringUTFChars(cmd, cmdStr);
        return nullptr;
    }
    if (grantpt(master) != 0 || unlockpt(master) != 0) {
        LOGE("grantpt/unlockpt gagal");
        close(master);
        env->ReleaseStringUTFChars(cmd, cmdStr);
        return nullptr;
    }
    char *slaveName = ptsname(master);
    if (slaveName == nullptr) {
        LOGE("ptsname gagal");
        close(master);
        env->ReleaseStringUTFChars(cmd, cmdStr);
        return nullptr;
    }
    int slave = open(slaveName, O_RDWR);
    if (slave < 0) {
        LOGE("open slave gagal");
        close(master);
        env->ReleaseStringUTFChars(cmd, cmdStr);
        return nullptr;
    }
    set_winsize(master, rows, cols);

    pid_t pid = fork();
    if (pid < 0) {
        LOGE("fork gagal");
        close(master);
        close(slave);
        env->ReleaseStringUTFChars(cmd, cmdStr);
        return nullptr;
    }
    if (pid == 0) {
        // Anak: jadikan slave sebagai controlling terminal + stdio.
        close(master);
        setsid();
        ioctl(slave, TIOCSCTTY, 0);
        dup2(slave, STDIN_FILENO);
        dup2(slave, STDOUT_FILENO);
        dup2(slave, STDERR_FILENO);
        if (slave > STDERR_FILENO) close(slave);
        setenv("TERM", "xterm-256color", 1);
        setenv("COLORTERM", "truecolor", 1);
        setenv("PATH", "/product/bin:/system/bin:/system/xbin:/odm/bin:/vendor/bin:/data/adb/ksu/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", 1);
        setenv("HOME", "/root", 1);
        setenv("TMPDIR", "/tmp", 1);
        execl("/system/bin/sh", "sh", "-c", cmdStr, (char *) nullptr);
        _exit(127);
    }
    close(slave);
    env->ReleaseStringUTFChars(cmd, cmdStr);

    jintArray result = env->NewIntArray(2);
    if (result == nullptr) return nullptr;
    jint values[2] = {master, (jint) pid};
    env->SetIntArrayRegion(result, 0, 2, values);
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_mora_shield_PtyNative_resize(JNIEnv * /*env*/, jobject /*thiz*/, jint fd, jint rows, jint cols) {
    if (fd >= 0) set_winsize(fd, rows, cols);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_mora_shield_PtyNative_waitPid(JNIEnv * /*env*/, jobject /*thiz*/, jint pid) {
    int status = 0;
    pid_t r = waitpid((pid_t) pid, &status, 0);
    if (r < 0) return -1;
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return 0;
}

extern "C" JNIEXPORT void JNICALL
Java_com_mora_shield_PtyNative_closeFd(JNIEnv * /*env*/, jobject /*thiz*/, jint fd) {
    if (fd >= 0) close(fd);
}

extern "C" JNIEXPORT void JNICALL
Java_com_mora_shield_PtyNative_killPid(JNIEnv * /*env*/, jobject /*thiz*/, jint pid, jint sig) {
    if (pid > 0) kill((pid_t) pid, sig);
}
