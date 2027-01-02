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
 * Whether the Metro panorama has room for the big "ServeStream" above the names of its sections. It goes by
 * the room the window has and by the size of the letters, not by the model, so that it is the same on
 * phones, tablets, foldables and in a split screen. (Where everything stands on the "now playing" page is the
 * business of MetroNowPlayingPlan, and the player has its arrangement in its resources: values/metro_player.xml.)
 */
public final class MetroWindow {
    /** What stands beside a picture in a low window: margins, small buttons, and six round buttons in a row. */
    private static final int BESIDE_LOW = 96 + 296;

    private final int mWidth;
    private final int mFree;
    private final float mLetters;

    public MetroWindow(Configuration c) {
        this(c.screenWidthDp, c.screenHeightDp, c.fontScale, Build.VERSION.SDK_INT);
    }

    MetroWindow(int width, int height, float letters, int sdk) {
        mWidth = width;
        // from Android 15 on the height counts the bars of the system, too
        mFree = sdk >= 35 ? height - 48 : height;
        mLetters = letters;
    }

    public boolean bigTitle() {
        // high enough: the same as the resources with "h480dp", from Android 15 on "h528dp"
        return mFree >= 480 || wide() && roomForTitle();
    }

    /** A phone on its side, a wide half of a split screen: where a picture is larger with everything else beside it than below it. */
    private boolean wide() {
        // beside it the names of the sections and the bar at the bottom are all that takes from its height,
        // but the round buttons take from its width
        int high = mFree - (roomForTitle() ? 160 : 114), wide = mWidth - BESIDE_LOW;
        return wide >= 48 && Math.min(high, wide) >= mFree - 167 - 60 * mLetters;
    }

    private boolean roomForTitle() {
        return mFree >= 170 + 96 * mLetters;
    }
}
