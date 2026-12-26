/*
 * ServeStream: A HTTP stream browser/player for Android
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include <libavutil/error.h>

#include "stream_recorder.h"

#define SR_CLASS(name) Java_net_sourceforge_servestream_recorder_StreamRecorder_##name

static SRContext *sr_from(jlong handle)
{
    return (SRContext *) (intptr_t) handle;
}

/* Text arrives as UTF-8 bytes: JNI strings are not real UTF-8 for characters outside the BMP. */
static char *sr_text(JNIEnv *env, jbyteArray bytes)
{
    jsize length;
    char *text;

    if (!bytes) {
        return NULL;
    }
    length = (*env)->GetArrayLength(env, bytes);
    text = malloc((size_t) length + 1);
    if (!text) {
        return NULL;
    }
    (*env)->GetByteArrayRegion(env, bytes, 0, length, (jbyte *) text);
    text[length] = 0;
    return text;
}

JNIEXPORT jlong JNICALL SR_CLASS(nativeCreate)(JNIEnv *env, jclass clazz)
{
    return (jlong) (intptr_t) sr_create();
}

JNIEXPORT jint JNICALL SR_CLASS(nativeOpen)(JNIEnv *env, jclass clazz, jlong handle,
        jbyteArray url, jbyteArray userAgent)
{
    char *curl = sr_text(env, url);
    char *cagent = sr_text(env, userAgent);
    jint ret = curl ? sr_open(sr_from(handle), curl, cagent) : AVERROR(ENOMEM);
    free(curl);
    free(cagent);
    return ret;
}

JNIEXPORT jstring JNICALL SR_CLASS(nativeExtension)(JNIEnv *env, jclass clazz, jlong handle)
{
    return (*env)->NewStringUTF(env, sr_extension(sr_from(handle)));
}

JNIEXPORT jint JNICALL SR_CLASS(nativeBegin)(JNIEnv *env, jclass clazz, jlong handle, jint fd,
        jbyteArray title)
{
    char *ctitle = sr_text(env, title);
    jint ret = sr_begin(sr_from(handle), fd, ctitle);
    free(ctitle);
    return ret;
}

JNIEXPORT jint JNICALL SR_CLASS(nativeCopy)(JNIEnv *env, jclass clazz, jlong handle)
{
    return sr_copy(sr_from(handle));
}

JNIEXPORT jboolean JNICALL SR_CLASS(nativeIsLive)(JNIEnv *env, jclass clazz, jlong handle)
{
    return sr_is_live(sr_from(handle)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL SR_CLASS(nativeFinish)(JNIEnv *env, jclass clazz, jlong handle)
{
    return sr_finish(sr_from(handle));
}

JNIEXPORT void JNICALL SR_CLASS(nativeStop)(JNIEnv *env, jclass clazz, jlong handle)
{
    sr_stop(sr_from(handle));
}

JNIEXPORT jlong JNICALL SR_CLASS(nativeBytes)(JNIEnv *env, jclass clazz, jlong handle)
{
    return sr_bytes(sr_from(handle));
}

JNIEXPORT jlong JNICALL SR_CLASS(nativeMediaMs)(JNIEnv *env, jclass clazz, jlong handle)
{
    return sr_media_ms(sr_from(handle));
}

JNIEXPORT jlong JNICALL SR_CLASS(nativeGapMs)(JNIEnv *env, jclass clazz, jlong handle)
{
    return sr_gap_ms(sr_from(handle));
}

JNIEXPORT jlong JNICALL SR_CLASS(nativeSilentMs)(JNIEnv *env, jclass clazz, jlong handle)
{
    return sr_silent_ms(sr_from(handle));
}

JNIEXPORT jboolean JNICALL SR_CLASS(nativeWriteFailed)(JNIEnv *env, jclass clazz, jlong handle)
{
    return sr_write_failed(sr_from(handle)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL SR_CLASS(nativeError)(JNIEnv *env, jclass clazz, jint code)
{
    char text[128];
    if (av_strerror(code, text, sizeof(text)) < 0) {
        strcpy(text, "unknown error");
    }
    return (*env)->NewStringUTF(env, text);
}

JNIEXPORT void JNICALL SR_CLASS(nativeRelease)(JNIEnv *env, jclass clazz, jlong handle)
{
    sr_release(sr_from(handle));
}
