// MicMask (GPL-3.0): small process utility for the Tailscale plugin host process :ts (round 6).
// Go c-shared libraries on Android do not read C environment variables (the runtime uses the hard-coded empty envp in rt0_android_lib),
// so the app-side Os.setenv has no effect on the plugin's os.Getenv; but os.Getwd goes through the getcwd system call. When tailscale logpolicy.LogsDir finds neither
// TS_LOGS_DIR nor UserCacheDir it uses the "current directory (not /)", so doing a chdir to a writable directory before loading the plugin avoids the panic
// ("no safe place found to store log state"). No need to re-release the plugin.
#include <jni.h>
#include <unistd.h>
#include <errno.h>

extern "C" JNIEXPORT jint JNICALL
Java_com_taocrypt_micmask_link_TsProc_chdir(JNIEnv* env, jclass, jstring path) {
    if (path == nullptr) return -EINVAL;
    const char* p = env->GetStringUTFChars(path, nullptr);
    if (p == nullptr) return -ENOMEM;
    int r = ::chdir(p);
    int e = errno;
    env->ReleaseStringUTFChars(path, p);
    return r == 0 ? 0 : -e;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_taocrypt_micmask_link_TsProc_getcwd(JNIEnv* env, jclass) {
    char buf[1024];
    if (::getcwd(buf, sizeof buf) == nullptr) return nullptr;
    return env->NewStringUTF(buf);
}
