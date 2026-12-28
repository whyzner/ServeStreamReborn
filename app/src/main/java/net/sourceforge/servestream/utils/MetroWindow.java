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

package net.sourceforge.servestream.utils;

import android.content.res.Configuration;
import android.os.Build;

/**
 * How the Metro panorama and its "now playing" page are arranged. It goes by the room the window
 * has and by the size of the letters, not by the model, so that it is the same on phones, tablets,
 * foldables and in a split screen. (The player has the same in its resources: values/metro_player.xml.)
 */
public final class MetroWindow {
    private final int mWidth;
    private final int mHeight;
    private final int mFree;
    private final float mLetters;

    public MetroWindow(Configuration c) {
        this(c.screenWidthDp, c.screenHeightDp, c.fontScale, Build.VERSION.SDK_INT);
    }

    MetroWindow(int width, int height, float letters, int sdk) {
        mWidth = width;
        mHeight = height;
        // from Android 15 on the height counts the bars of the system, too
        mFree = sdk >= 35 ? height - 48 : height;
        mLetters = letters;
    }

    /** The small sizes count (the resources without "h480dp"): a phone on its side, a split screen. */
    public boolean low() {
        return mHeight < 480;
    }

    /** The picture at the left and everything else beside it, instead of one below the other. */
    public boolean sideBySide() {
        if (!low()) {
            return mWidth >= 520 && mWidth >= mHeight * 0.8f;
        }
        // six round buttons need 294 dp beside the picture, which takes all of the height that is
        // left by the names of the sections and the bar at the bottom
        int picture = mFree - (roomForTitle() ? 162 : 116);
        return mWidth - 96 - picture >= 296;
    }

    /** All six round buttons in one row: two rows would leave no room for the picture or the title. */
    public boolean oneRow() {
        if (sideBySide()) {
            // (a phone of 360 dp and more on its side has room for both, as long as the letters are not large)
            return low() && mFree < 189 + 120 * mLetters;
        }
        return low() || mFree < 560;
    }

    /** Whether there is room for the big "ServeStream" above the names of the sections. */
    public boolean bigTitle() {
        return !low() || sideBySide() && roomForTitle();
    }

    private boolean roomForTitle() {
        return mFree >= 150 + 120 * mLetters;
    }
}
