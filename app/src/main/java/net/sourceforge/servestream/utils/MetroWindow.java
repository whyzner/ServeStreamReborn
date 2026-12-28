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
    /** What stands beside the picture: margins and small buttons (96 dp), and three round buttons in a row. */
    private static final int BESIDE = 96 + 216;
    /** The same in a low window: six smaller round buttons in a row. */
    private static final int BESIDE_LOW = 96 + 296;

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

    /** The small sizes count (the resources without "h480dp", from Android 15 on "h528dp"): a phone on its side, a split screen. */
    public boolean low() {
        return mFree < 480;
    }

    /** The picture at the left and everything else beside it, instead of one below the other. */
    public boolean sideBySide() {
        if (!low()) {
            return mWidth >= 520 && mWidth >= mHeight * 0.8f;
        }
        // whichever gives the larger picture. Beside it the names of the sections and the bar at the
        // bottom are all that takes from its height, but the round buttons take from its width
        int high = mFree - (roomForTitle() ? 160 : 114), wide = mWidth - BESIDE_LOW;
        return wide >= 48 && Math.min(high, wide) >= pictureUpright();
    }

    /** The share of the page (which has margins of 24 dp) the picture may take when everything else stands beside it. */
    public float widestPicture() {
        return Math.min(0.58f, (mWidth - (low() ? BESIDE_LOW : BESIDE)) / (mWidth - 24f));
    }

    /** In a high window: what stands beside the picture needs more height than such a narrow one has. */
    public boolean tallerThanPicture() {
        return !low() && mWidth - BESIDE < 330;
    }

    /** About how high the picture is in a low window with everything else above and below it. */
    private float pictureUpright() {
        return mFree - 167 - 60 * mLetters;
    }

    /** Shuffle and repeat side by side: the picture is not as high as the two of them one below the other. */
    public boolean flat() {
        return low() && pictureUpright() < 80;
    }

    /** All six round buttons in one row: two rows would leave no room for the picture or the title. */
    public boolean oneRow() {
        if (sideBySide()) {
            // (a phone of 360 dp and more on its side has room for both, as long as the letters are not large)
            return low() && mFree < 212 + 96 * mLetters;
        }
        return low() || mFree < 560;
    }

    /** Whether there is room for the big "ServeStream" above the names of the sections. */
    public boolean bigTitle() {
        return !low() || sideBySide() && roomForTitle();
    }

    private boolean roomForTitle() {
        return mFree >= 170 + 96 * mLetters;
    }
}
