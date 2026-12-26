#include <jni.h>
#include <cstdint>
#include <vector>
#include <limits>
#include "adb_pairing.h"
#define LOG_TAG "AdbPairClient"
#include "logging.h"

extern "C" {
void *shizuku_pairing_new(bool, const uint8_t *, size_t);
intptr_t shizuku_pairing_msg(void *, uint8_t *, size_t);
bool shizuku_pairing_init_cipher(void *, const uint8_t *, size_t);
intptr_t shizuku_pairing_encrypt(void *, const uint8_t *, size_t, uint8_t *, size_t);
intptr_t shizuku_pairing_decrypt(void *, const uint8_t *, size_t, uint8_t *, size_t);
void shizuku_pairing_destroy(void *);
}

static jlong PairingContext_Constructor(JNIEnv *env, jclass, jboolean isClient, jbyteArray password) {
    if (!password) return 0;
    const jsize len = env->GetArrayLength(password);
    jbyte *bytes = env->GetByteArrayElements(password, nullptr);
    if (!bytes && len != 0) return 0;
    void *ctx = shizuku_pairing_new(isClient == JNI_TRUE,
        reinterpret_cast<const uint8_t *>(bytes), static_cast<size_t>(len));
    if (bytes) env->ReleaseByteArrayElements(password, bytes, JNI_ABORT);
    if (!ctx) LOGE("Unable to create SPAKE2 pairing context.");
    return reinterpret_cast<jlong>(ctx);
}
static jbyteArray PairingContext_Msg(JNIEnv *env, jobject, jlong ptr) {
    if (!ptr) return nullptr;
    uint8_t msg[256];
    intptr_t len = shizuku_pairing_msg(reinterpret_cast<void *>(ptr), msg, sizeof(msg));
    if (len <= 0 || len > static_cast<intptr_t>(sizeof(msg))) return nullptr;
    jbyteArray result = env->NewByteArray(static_cast<jsize>(len));
    if (result) env->SetByteArrayRegion(result, 0, static_cast<jsize>(len), reinterpret_cast<jbyte *>(msg));
    return result;
}
static jboolean PairingContext_InitCipher(JNIEnv *env, jobject, jlong ptr, jbyteArray theirMsg) {
    if (!ptr || !theirMsg) return JNI_FALSE;
    jsize len = env->GetArrayLength(theirMsg);
    jbyte *bytes = env->GetByteArrayElements(theirMsg, nullptr);
    if (!bytes && len != 0) return JNI_FALSE;
    bool ok = shizuku_pairing_init_cipher(reinterpret_cast<void *>(ptr),
        reinterpret_cast<const uint8_t *>(bytes), static_cast<size_t>(len));
    if (bytes) env->ReleaseByteArrayElements(theirMsg, bytes, JNI_ABORT);
    if (!ok) LOGE("Unable to initialize pairing cipher.");
    return ok ? JNI_TRUE : JNI_FALSE;
}
static jbyteArray PairingContext_Crypt(JNIEnv *env, jlong ptr, jbyteArray input, bool encrypt) {
    if (!ptr || !input) return nullptr;
    jsize len = env->GetArrayLength(input);
    jbyte *bytes = env->GetByteArrayElements(input, nullptr);
    if (!bytes && len != 0) return nullptr;
    std::vector<uint8_t> out(static_cast<size_t>(len) + (encrypt ? 64 : 0));
    intptr_t written = encrypt
        ? shizuku_pairing_encrypt(reinterpret_cast<void *>(ptr), reinterpret_cast<const uint8_t *>(bytes), len, out.data(), out.size())
        : shizuku_pairing_decrypt(reinterpret_cast<void *>(ptr), reinterpret_cast<const uint8_t *>(bytes), len, out.data(), out.size());
    if (bytes) env->ReleaseByteArrayElements(input, bytes, JNI_ABORT);
    if (written < 0 || written > static_cast<intptr_t>(out.size()) ||
        written > static_cast<intptr_t>(std::numeric_limits<jsize>::max())) return nullptr;
    jbyteArray result = env->NewByteArray(static_cast<jsize>(written));
    if (result && written) env->SetByteArrayRegion(result, 0, static_cast<jsize>(written), reinterpret_cast<jbyte *>(out.data()));
    return result;
}
static jbyteArray PairingContext_Encrypt(JNIEnv *env, jobject, jlong ptr, jbyteArray input) {
    return PairingContext_Crypt(env, ptr, input, true);
}
static jbyteArray PairingContext_Decrypt(JNIEnv *env, jobject, jlong ptr, jbyteArray input) {
    return PairingContext_Crypt(env, ptr, input, false);
}
static void PairingContext_Destroy(JNIEnv *, jobject, jlong ptr) {
    if (ptr) shizuku_pairing_destroy(reinterpret_cast<void *>(ptr));
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return -1;
    jclass clazz = env->FindClass("moe/shizuku/manager/adb/PairingContext");
    if (!clazz) return -1;
    JNINativeMethod methods[] = {
        {const_cast<char *>("nativeConstructor"), const_cast<char *>("(Z[B)J"), reinterpret_cast<void *>(PairingContext_Constructor)},
        {const_cast<char *>("nativeMsg"), const_cast<char *>("(J)[B"), reinterpret_cast<void *>(PairingContext_Msg)},
        {const_cast<char *>("nativeInitCipher"), const_cast<char *>("(J[B)Z"), reinterpret_cast<void *>(PairingContext_InitCipher)},
        {const_cast<char *>("nativeEncrypt"), const_cast<char *>("(J[B)[B"), reinterpret_cast<void *>(PairingContext_Encrypt)},
        {const_cast<char *>("nativeDecrypt"), const_cast<char *>("(J[B)[B"), reinterpret_cast<void *>(PairingContext_Decrypt)},
        {const_cast<char *>("nativeDestroy"), const_cast<char *>("(J)V"), reinterpret_cast<void *>(PairingContext_Destroy)},
    };
    if (env->RegisterNatives(clazz, methods, sizeof(methods) / sizeof(methods[0])) != JNI_OK) return -1;
    return JNI_VERSION_1_6;
}
