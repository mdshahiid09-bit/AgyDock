#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <pty.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

static char **jstringArrayToC(JNIEnv *env, jobjectArray arr) {
    if (arr == NULL) return NULL;
    jsize len = (*env)->GetArrayLength(env, arr);
    char **out = calloc((size_t)len + 1, sizeof(char *));
    if (!out) return NULL;
    for (jsize i = 0; i < len; i++) {
        jstring jstr = (jstring)(*env)->GetObjectArrayElement(env, arr, i);
        const char *utf = (*env)->GetStringUTFChars(env, jstr, NULL);
        out[i] = strdup(utf ? utf : "");
        (*env)->ReleaseStringUTFChars(env, jstr, utf);
        (*env)->DeleteLocalRef(env, jstr);
    }
    out[len] = NULL;
    return out;
}

static void freeCStringArray(char **arr) {
    if (!arr) return;
    for (int i = 0; arr[i] != NULL; i++) free(arr[i]);
    free(arr);
}

JNIEXPORT jintArray JNICALL
Java_com_agydock_shahid_feature_terminal_PtyBridge_createPtyProcess(
    JNIEnv *env, jobject thiz,
    jobjectArray jcmd, jstring jcwd, jobjectArray jenvp, jint rows, jint cols) {
    (void)thiz;
    char **argv = jstringArrayToC(env, jcmd);
    char **envp = jstringArrayToC(env, jenvp);
    const char *cwd = jcwd ? (*env)->GetStringUTFChars(env, jcwd, NULL) : NULL;

    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short)(rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short)(cols > 0 ? cols : 80);

    int master_fd = -1;
    pid_t pid = forkpty(&master_fd, NULL, NULL, &ws);
    if (pid == 0) {
        setsid();
        if (cwd && cwd[0] != '\0') {
            chdir(cwd);
        }
        if (envp) {
            execve(argv[0], argv, envp);
        } else {
            execvp(argv[0], argv);
        }
        _exit(127);
    }

    if (cwd) (*env)->ReleaseStringUTFChars(env, jcwd, cwd);
    freeCStringArray(argv);
    freeCStringArray(envp);

    jintArray result = (*env)->NewIntArray(env, 2);
    jint pair[2] = { (jint)pid, (jint)master_fd };
    (*env)->SetIntArrayRegion(env, result, 0, 2, pair);
    return result;
}

JNIEXPORT void JNICALL
Java_com_agydock_shahid_feature_terminal_PtyBridge_resizePty(
    JNIEnv *env, jobject thiz, jint masterFd, jint rows, jint cols) {
    (void)env;
    (void)thiz;
    if (masterFd < 0) return;
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short)(rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short)(cols > 0 ? cols : 80);
    ioctl(masterFd, TIOCSWINSZ, &ws);
}

JNIEXPORT jint JNICALL
Java_com_agydock_shahid_feature_terminal_PtyBridge_waitForExit(
    JNIEnv *env, jobject thiz, jint pid) {
    (void)env;
    (void)thiz;
    if (pid <= 0) return -1;
    int status = 0;
    if (waitpid((pid_t)pid, &status, 0) < 0) return -1;
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return -1;
}

JNIEXPORT void JNICALL
Java_com_agydock_shahid_feature_terminal_PtyBridge_killPtyProcess(
    JNIEnv *env, jobject thiz, jint pid, jint masterFd) {
    (void)env;
    (void)thiz;
    if (pid > 0) {
        kill(-(pid_t)pid, SIGKILL);
        kill((pid_t)pid, SIGKILL);
    }
    if (masterFd >= 0) {
        close(masterFd);
    }
}
