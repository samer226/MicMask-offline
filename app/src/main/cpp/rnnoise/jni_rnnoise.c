// MicMask: RNNoise JNI binding (48 kHz mono, 480 samples per frame = 10 ms)
#include <jni.h>
#include <stdlib.h>
#include "rnnoise.h"

#define FRAME 480

JNIEXPORT jlong JNICALL Java_com_taocrypt_micmask_inject_RnNoise_nCreate(JNIEnv *env, jclass c) {
    return (jlong)(intptr_t)rnnoise_create(NULL);
}

JNIEXPORT void JNICALL Java_com_taocrypt_micmask_inject_RnNoise_nDestroy(JNIEnv *env, jclass c, jlong h) {
    if (h) rnnoise_destroy((DenoiseState *)(intptr_t)h);
}

/** Processes 480 floats (-1..1) in place; returns speech probability 0..1 */
JNIEXPORT jfloat JNICALL Java_com_taocrypt_micmask_inject_RnNoise_nProcess(JNIEnv *env, jclass c, jlong h, jfloatArray buf) {
    if (!h) return 0.f;
    float tmp[FRAME];
    (*env)->GetFloatArrayRegion(env, buf, 0, FRAME, tmp);
    for (int i = 0; i < FRAME; i++) tmp[i] *= 32768.f;   // RNNoise uses floats at 16-bit amplitude
    float vad = rnnoise_process_frame((DenoiseState *)(intptr_t)h, tmp, tmp);
    for (int i = 0; i < FRAME; i++) tmp[i] *= (1.f / 32768.f);
    (*env)->SetFloatArrayRegion(env, buf, 0, FRAME, tmp);
    return vad;
}
