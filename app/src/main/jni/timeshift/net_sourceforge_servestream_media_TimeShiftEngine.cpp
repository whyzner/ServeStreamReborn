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

/* Between TimeShiftEngine.java and the engine. */

#include "connection.h"
#include "base.h"
#include "output_pull.h"
#include "player.h"

#include <jni.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#ifdef __ANDROID__
#include <android/log.h>
#endif

namespace {

struct Engine {
    ss::PullOutput *output; /* belongs to the player */
    std::unique_ptr<ss::Player> player;
    std::vector<float> pcm; /* of the thread that pulls */
};

Engine *engine(jlong handle)
{
    return reinterpret_cast<Engine *>(static_cast<intptr_t>(handle));
}

void to_log(const std::string &line)
{
#ifdef __ANDROID__
    __android_log_write(ANDROID_LOG_INFO, "TimeShift", line.c_str());
#else
    (void) line;
#endif
}

/* Addresses come as bytes: GetStringUTFChars() has an UTF-8 of its own. */
std::string text(JNIEnv *env, jbyteArray bytes)
{
    std::string s;
    if (bytes) {
        s.resize((size_t) env->GetArrayLength(bytes));
        env->GetByteArrayRegion(bytes, 0, (jsize) s.size(), reinterpret_cast<jbyte *>(&s[0]));
    }
    return s;
}

} // namespace

#define NATIVE(type, name) extern "C" JNIEXPORT type JNICALL Java_net_sourceforge_servestream_media_TimeShiftEngine_##name

NATIVE(jlong, nativeCreate)(JNIEnv *env, jclass, jbyteArray agent)
{
    static std::once_flag once;
    const std::string name = text(env, agent);
    std::call_once(once, [&] {
        ss::set_log(to_log);
        ss::Connection::init("", name);
    });
    std::unique_ptr<Engine> e(new Engine());
    e->output = new ss::PullOutput();
    e->player.reset(new ss::Player(std::unique_ptr<ss::Output>(e->output)));
    return static_cast<jlong>(reinterpret_cast<intptr_t>(e.release()));
}

NATIVE(void, nativeRelease)(JNIEnv *, jclass, jlong handle)
{
    delete engine(handle);
}

NATIVE(void, nativeKeep)(JNIEnv *, jclass, jlong handle, jlong ms, jlong bytes)
{
    engine(handle)->player->set_time_shift(ms * 1000, bytes);
}

NATIVE(void, nativePlay)(JNIEnv *env, jclass, jlong handle, jbyteArray address, jbyteArray found)
{
    engine(handle)->player->play(text(env, address), text(env, found));
}

NATIVE(void, nativeStop)(JNIEnv *, jclass, jlong handle)
{
    engine(handle)->player->stop();
}

NATIVE(void, nativePause)(JNIEnv *, jclass, jlong handle)
{
    engine(handle)->player->pause();
}

NATIVE(void, nativeResume)(JNIEnv *, jclass, jlong handle)
{
    engine(handle)->player->resume();
}

NATIVE(void, nativeShiftTo)(JNIEnv *, jclass, jlong handle, jlong ms)
{
    engine(handle)->player->shift_to(ms * 1000);
}

NATIVE(void, nativeHurry)(JNIEnv *, jclass, jlong handle)
{
    engine(handle)->player->hurry(false);
}

/* The sound card: how many frames a second it takes. */
NATIVE(void, nativeOpened)(JNIEnv *, jclass, jlong handle, jint rate)
{
    engine(handle)->output->opened(rate);
}

/* The next frames as 16 bit stereo in a direct buffer. False when there is nothing to play and nothing to wait for. */
NATIVE(jboolean, nativePull)(JNIEnv *env, jclass, jlong handle, jobject buffer, jint frames, jlong delay_us)
{
    Engine *e = engine(handle);
    int16_t *to = static_cast<int16_t *>(env->GetDirectBufferAddress(buffer));
    if (!to || frames <= 0 || env->GetDirectBufferCapacity(buffer) < (jlong) frames * 4) {
        return JNI_FALSE;
    }
    const size_t n = (size_t) frames * 2;
    e->pcm.resize(n);
    const bool more = e->output->pull(e->pcm.data(), (size_t) frames, delay_us);
    for (size_t i = 0; i < n; i++) {
        to[i] = (int16_t) std::lrintf(std::min(std::max(e->pcm[i] * 32768.f, -32768.f), 32767.f));
    }
    return more ? JNI_TRUE : JNI_FALSE;
}

/* How many frames of sound nativePull() would find now. */
NATIVE(jint, nativeReady)(JNIEnv *, jclass, jlong handle)
{
    return (jint) engine(handle)->output->ready();
}

/* The phone threw away what it had not played yet, for a jump: there is nothing left to fade out. */
NATIVE(void, nativeSilenced)(JNIEnv *, jclass, jlong handle)
{
    engine(handle)->output->silenced();
}

/* In the order of the constants in TimeShiftEngine.java. */
NATIVE(void, nativeStatus)(JNIEnv *env, jclass, jlong handle, jlongArray out)
{
    const ss::Status s = engine(handle)->player->status();
    const jlong v[] = {
        (jlong) s.phase, (jlong) s.trouble, s.live, s.position / 1000, s.shifts, s.shift / 1000, s.most / 1000, s.receiving,
        s.ahead / 1000, s.missed / 1000, s.kbps, s.tries
    };
    const jsize n = (jsize) (sizeof v / sizeof *v);
    if (env->GetArrayLength(out) >= n) {
        env->SetLongArrayRegion(out, 0, n, v);
    }
}

/* What is on where the listener is, as the station wrote it. */
NATIVE(jbyteArray, nativeTitle)(JNIEnv *env, jclass, jlong handle)
{
    const std::string t = engine(handle)->player->status().title;
    jbyteArray bytes = env->NewByteArray((jsize) t.size());
    if (bytes) {
        env->SetByteArrayRegion(bytes, 0, (jsize) t.size(), reinterpret_cast<const jbyte *>(t.data()));
    }
    return bytes;
}
