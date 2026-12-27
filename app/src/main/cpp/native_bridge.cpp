#include <jni.h>
#include <atomic>
static std::atomic<bool> engine_requested{false};

extern "C" JNIEXPORT jstring JNICALL
Java_com_adguardian_NativeTcpEngine_nativeStatus(JNIEnv* env, jobject) {
    const char* s = engine_requested.load()
        ? "lwIP dependency configured; TUN/netif adapter not yet active"
        : "Native engine not started";
    return env->NewStringUTF(s);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_adguardian_NativeTcpEngine_nativeStart(JNIEnv*, jobject, jint) {
    // Deliberately not claiming to intercept packets: production implementation
    // must attach the VpnService TUN fd to a lwIP netif and pump packets both ways.
    engine_requested.store(false);
    return JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL
Java_com_adguardian_NativeTcpEngine_nativeStop(JNIEnv*, jobject) {
    engine_requested.store(false);
}
