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

/**
 * Notices when the phone did not let the app run. Some phones stop an app while the screen is
 * off, although it holds a wake lock in a foreground service (a vivo X300 Ultra did so 30 seconds
 * after the player was paused, in the middle of a recording). Nothing is received meanwhile, and
 * nothing tells the app about it: only a tick that should come every few seconds comes late.
 */
final class Pulse {
    /** How often tick() is to be called, in milliseconds. */
    static final long TICK = 5000;

    /** A tick this late is no longer a busy phone. */
    static final long LATE = 15000;

    /** Less than this is not worth a word: the connection's buffer carries the recording over a short stop. */
    private static final long WORTH_TELLING = 5000;

    private long mLast;
    private long mAsleep;

    /** @param now SystemClock.elapsedRealtime(), which goes on while the phone sleeps */
    synchronized void tick(long now) {
        if (mLast != 0 && now - mLast > LATE) {
            mAsleep += now - mLast;
        }
        mLast = now;
    }

    /** How long the app was stopped, at most TICK too much for each stop. */
    synchronized long asleep() {
        return mAsleep;
    }

    /**
     * How much of a broadcast is missing in the file.
     *
     * @param elapsed how long the recording ran
     * @param length  how much it recorded
     * @param missed  how much is known to be missing because the connection was away; when the
     *                phone stopped the app, that broke the connection too
     */
    synchronized long lost(long elapsed, long length, long missed) {
        long lost = Math.max(missed, Math.min(mAsleep + missed, elapsed - length));
        return lost >= WORTH_TELLING ? lost : 0;
    }
}
