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

package net.sourceforge.servestream.recorder;

import android.util.Log;

/**
 * The native recorder (jni/recorder): copies the audio of a stream into a
 * file without re-encoding it. One handle records one stream once.
 */
final class StreamRecorder {
    private static final String TAG = "StreamRecorder";

    /** nativeRun() results that are not errors (errors are negative). */
    static final int STOPPED = 0;
    static final int ENDED = 1;

    // dependencies first: Android 5 does not load them on its own
    private static final String[] LIBRARIES = {
            "avutil", "swresample", "avcodec", "avformat", "ffmpeg_recorder_jni"
    };

    private static Boolean sLoaded;

    private StreamRecorder() {
    }

    static synchronized boolean load() {
        if (sLoaded == null) {
            try {
                for (String library : LIBRARIES) {
                    System.loadLibrary(library);
                }
                sLoaded = Boolean.TRUE;
            } catch (Throwable t) {
                Log.w(TAG, "the recorder library could not be loaded", t);
                sLoaded = Boolean.FALSE;
            }
        }
        return sLoaded;
    }

    static native long nativeCreate();

    /** Blocks while it connects. 0 or a negative error. */
    static native int nativeOpen(long handle, byte[] url, byte[] userAgent);

    /** File extension for the stream that was opened: mp3, aac, ogg, flac, mp2 or mka. */
    static native String nativeExtension(long handle);

    /** Blocks until the recording is stopped, ends or fails. The descriptor stays open. */
    static native int nativeRun(long handle, int fd, byte[] title);

    /** May be called from any thread while the handle exists. */
    static native void nativeStop(long handle);

    static native long nativeBytes(long handle);

    static native long nativeMediaMs(long handle);

    /** After nativeRun() failed: true when the file could not be written (storage full, card removed). */
    static native boolean nativeWriteFailed(long handle);

    static native String nativeError(int code);

    static native void nativeRelease(long handle);
}
