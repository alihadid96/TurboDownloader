/*
 * JNI bridge between Kotlin (com.turbodownloader.app.convert.LameEncoder) and libmp3lame.
 * Each encoder instance is a lame_global_flags pointer held as a Java long.
 */
#include <jni.h>
#include <stdlib.h>
#include <stdint.h>
#include "lame/lame.h"

#define FN(name) Java_com_turbodownloader_app_convert_LameEncoder_##name

JNIEXPORT jlong JNICALL
FN(nativeInit)(JNIEnv *env, jclass clazz, jint inSampleRate, jint channels, jint outSampleRate,
               jint bitrateKbps, jint quality) {
    lame_global_flags *gf = lame_init();
    if (gf == NULL) return 0;
    lame_set_in_samplerate(gf, inSampleRate);
    lame_set_num_channels(gf, channels);
    lame_set_out_samplerate(gf, outSampleRate);
    lame_set_brate(gf, bitrateKbps);
    lame_set_VBR(gf, vbr_off);
    lame_set_mode(gf, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_quality(gf, quality);
    lame_set_write_id3tag_automatic(gf, 0);
    if (lame_init_params(gf) < 0) {
        lame_close(gf);
        return 0;
    }
    return (jlong) (intptr_t) gf;
}

/* Interleaved 16-bit PCM in, MP3 bytes out. Returns bytes written or a negative LAME error. */
JNIEXPORT jint JNICALL
FN(nativeEncode)(JNIEnv *env, jclass clazz, jlong handle, jshortArray pcm, jint samplesPerChannel,
                 jbyteArray out) {
    lame_global_flags *gf = (lame_global_flags *) (intptr_t) handle;
    if (gf == NULL) return -100;
    jshort *pcmBuf = (*env)->GetShortArrayElements(env, pcm, NULL);
    jbyte *outBuf = (*env)->GetByteArrayElements(env, out, NULL);
    jsize outSize = (*env)->GetArrayLength(env, out);
    int written;
    if (lame_get_num_channels(gf) == 1) {
        written = lame_encode_buffer(gf, pcmBuf, pcmBuf, samplesPerChannel,
                                     (unsigned char *) outBuf, outSize);
    } else {
        written = lame_encode_buffer_interleaved(gf, pcmBuf, samplesPerChannel,
                                                 (unsigned char *) outBuf, outSize);
    }
    (*env)->ReleaseShortArrayElements(env, pcm, pcmBuf, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, out, outBuf, 0);
    return written;
}

JNIEXPORT jint JNICALL
FN(nativeFlush)(JNIEnv *env, jclass clazz, jlong handle, jbyteArray out) {
    lame_global_flags *gf = (lame_global_flags *) (intptr_t) handle;
    if (gf == NULL) return -100;
    jbyte *outBuf = (*env)->GetByteArrayElements(env, out, NULL);
    jsize outSize = (*env)->GetArrayLength(env, out);
    int written = lame_encode_flush(gf, (unsigned char *) outBuf, outSize);
    (*env)->ReleaseByteArrayElements(env, out, outBuf, 0);
    return written;
}

JNIEXPORT void JNICALL
FN(nativeClose)(JNIEnv *env, jclass clazz, jlong handle) {
    lame_global_flags *gf = (lame_global_flags *) (intptr_t) handle;
    if (gf != NULL) lame_close(gf);
}
