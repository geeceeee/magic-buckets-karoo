/*
 * JNI bridge from NativeXert (XertEngine.kt) to Xert's real-time engine
 * (xert_engine.h). Only the calls the data field needs: the licence, a ride
 * engine for the rider's signature, one power reading a second, and this
 * ride's XSS split into Low, High and Peak.
 */
#include <jni.h>
#include <stdint.h>
#include "xert_engine.h"

#define ENGINE(h) ((XertEngine *)(intptr_t)(h))

/* One of XERT_LICENCE_*: 1 when Xert's engine accepts the licence. */
JNIEXPORT jint JNICALL
Java_dev_magicbuckets_NativeXert_setLicence(JNIEnv *env, jclass cls, jstring licence) {
    const char *s = (*env)->GetStringUTFChars(env, licence, NULL);
    if (s == NULL) return XERT_LICENCE_INVALID;
    int result = xert_licence_set(s);
    (*env)->ReleaseStringUTFChars(env, licence, s);
    return result;
}

/* A new ride engine for the signature (W, W, kJ); 0 without a valid licence. */
JNIEXPORT jlong JNICALL
Java_dev_magicbuckets_NativeXert_create(JNIEnv *env, jclass cls, jdouble pp, jdouble tp, jdouble hie_kj) {
    return (jlong)(intptr_t)xert_engine_create(pp, tp, hie_kj);
}

JNIEXPORT void JNICALL
Java_dev_magicbuckets_NativeXert_push(JNIEnv *env, jclass cls, jlong handle, jlong epoch_sec, jdouble watts) {
    if (handle != 0) xert_engine_push(ENGINE(handle), (double)epoch_sec, watts);
}

/* Fills out with [total, low, high, peak, mpa]; NaN where unknown. */
JNIEXPORT void JNICALL
Java_dev_magicbuckets_NativeXert_metrics(JNIEnv *env, jclass cls, jlong handle, jdoubleArray out) {
    if (handle == 0 || (*env)->GetArrayLength(env, out) < 5) return;
    XertMetrics m;
    xert_engine_metrics(ENGINE(handle), &m);
    jdouble v[5] = { m.xss, m.xss_low, m.xss_high, m.xss_peak, m.mpa };
    (*env)->SetDoubleArrayRegion(env, out, 0, 5, v);
}

JNIEXPORT void JNICALL
Java_dev_magicbuckets_NativeXert_destroy(JNIEnv *env, jclass cls, jlong handle) {
    if (handle != 0) xert_engine_destroy(ENGINE(handle));
}
