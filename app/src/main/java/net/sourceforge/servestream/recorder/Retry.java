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
 * When to open a broadcast again after its connection broke off. At first every few seconds: an
 * HLS playlist still lists what was sent a moment ago. Later less often, and in the end not at all.
 */
final class Retry {
    static final long GIVE_UP = 60 * 60 * 1000L;

    /** A connection that held this long was a good one: the next break starts from the beginning. */
    static final long GOOD = 30 * 1000L;

    /** One try takes no longer than this; the rest is the phone having stopped the app. */
    private static final long LONGEST = 60 * 1000L;

    private int mTries;
    private long mSpent;

    /** How long to wait before the next try, or -1 to give up. */
    long next() {
        if (mSpent >= GIVE_UP) {
            return -1;
        }
        int tries = mTries++;
        return mSpent < 60 * 1000L ? Math.min(tries, 5) * 1000L : mSpent < 5 * 60 * 1000L ? 10000 : 30000;
    }

    /** How long the wait and the try took. */
    void spent(long ms) {
        mSpent += Math.min(ms, LONGEST);
    }

    /** How long a connection held until it broke off. */
    void held(long ms) {
        if (ms >= GOOD) {
            mTries = 0;
            mSpent = 0;
        }
    }
}
