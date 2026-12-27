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

package net.sourceforge.servestream.media;

import android.util.Log;

import java.nio.ByteBuffer;

/**
 * The native engine (jni/timeshift) that plays a broadcast and keeps its last minutes. It opens
 * the station again by itself when the connection breaks off. All calls return at once, whatever
 * the network does. nativePull() may run on a thread of its own beside the others, but nothing
 * may run beside nativeRelease().
 */
final class TimeShiftEngine {
    private static final String TAG = "TimeShiftEngine";

    /** Places in the array nativeStatus() fills. */
    static final int PHASE = 0;
    static final int TROUBLE = 1;
    static final int LIVE = 2;       // 0: a file, which has an end
    static final int POSITION = 3;   // how long it was heard, in ms
    static final int SHIFTS = 4;     // one can go back in it
    static final int SHIFT = 5;      // how far the listener is behind the broadcast, in ms
    static final int MOST = 6;       // how far back he could go now, in ms
    static final int RECEIVING = 7;  // the station sends, or is asked to
    static final int AHEAD = 8;
    static final int MISSED = 9;     // what was lost while the connection was away, in ms
    static final int KBPS = 10;
    static final int TRIES = 11;     // to open the station, since it last sent something
    static final int STATUS_SIZE = 12;

    /** Values of PHASE. */
    static final int STOPPED = 0;
    static final int CONNECTING = 1;
    static final int BUFFERING = 2;
    static final int RECONNECTING = 3;
    static final int PLAYING = 4;
    static final int PAUSED = 5;
    static final int ENDED = 6;
    static final int FAILED = 7;

    // dependencies first: Android 5 does not load them on its own
    private static final String[] LIBRARIES = {
            "avutil", "swresample", "avcodec", "avformat", "timeshift_jni"
    };

    private static Boolean sLoaded;

    private TimeShiftEngine() {
    }

    static synchronized boolean load() {
        if (sLoaded == null) {
            try {
                for (String library : LIBRARIES) {
                    System.loadLibrary(library);
                }
                sLoaded = Boolean.TRUE;
            } catch (Throwable t) {
                Log.w(TAG, "the time shift library could not be loaded", t);
                sLoaded = Boolean.FALSE;
            }
        }
        return sLoaded;
    }

    /** @param agent how the app calls itself to a station; the first call decides */
    static native long nativeCreate(byte[] agent);

    static native void nativeRelease(long handle);

    /** How much of a broadcast to keep, in how many bytes at most. */
    static native void nativeKeep(long handle, long ms, long bytes);

    /**
     * Opens a station and collects the first second of sound.
     *
     * @param address of the station; asked again whenever it has to be opened again
     * @param found   the stream it led to just now, or null
     */
    static native void nativePlay(long handle, byte[] address, byte[] found);

    static native void nativeStop(long handle);

    static native void nativePause(long handle);

    static native void nativeResume(long handle);

    /** Goes on this far behind the broadcast, or as far as there is something. 0: back to live. */
    static native void nativeShiftTo(long handle, long ms);

    /** The network came back: do not wait for the next try. */
    static native void nativeHurry(long handle);

    /** How many frames a second nativePull() will ask for. Nothing is decoded before this is known. */
    static native void nativeOpened(long handle, int rate);

    /**
     * Fills a direct buffer with this many frames of 16 bit stereo; silence where there is no sound.
     *
     * @return false when there is nothing to play and nothing to wait for (paused, or at the end)
     */
    static native boolean nativePull(long handle, ByteBuffer pcm, int frames, long delayUs);

    /** How many frames of sound nativePull() would find now. */
    static native int nativeReady(long handle);

    /** What was pulled last is not played: it was thrown away, for a jump to another place. */
    static native void nativeSilenced(long handle);

    static native void nativeStatus(long handle, long[] status);

    /** What is on where the listener is, in the bytes the station sent. */
    static native byte[] nativeTitle(long handle);
}
