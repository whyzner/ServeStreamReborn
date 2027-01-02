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

package net.sourceforge.servestream.keyboard;

import android.os.SystemClock;
import android.util.SparseBooleanArray;
import android.view.KeyEvent;

/**
 * Hears every key before the views of a screen do (the activity asks in dispatchKeyEvent). Who takes a key when it
 * goes down gets it when it comes up as well: nobody else is left with the other half of it.
 */
public abstract class Keys {
    /** A screen that has keys of its own. */
    public interface Screen {
        /** @return whether it has taken the key */
        boolean onShortcut(KeyEvent event);
    }

    private final SparseBooleanArray mTaken = new SparseBooleanArray();
    private final SparseBooleanArray mDown = new SparseBooleanArray();
    private int mLate;
    private long mLateUntil;

    /** @return whether the key has been taken */
    public final boolean onKey(KeyEvent event) {
        int key = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (key == mLate && SystemClock.uptimeMillis() < mLateUntil) {
                mLate = 0;
                return true; // (it has done its work already)
            }
            mDown.put(key, true);
            boolean taken = onDown(event);
            if (taken) {
                mTaken.put(key, true);
            } else {
                mTaken.delete(key);
            }
            return taken;
        }
        boolean taken = mTaken.get(key);
        if (event.getAction() == KeyEvent.ACTION_UP) {
            boolean first = !mDown.get(key) && !event.isCanceled();
            mTaken.delete(key);
            mDown.delete(key);
            if (first && onUpFirst(event)) {
                mLate = key;
                mLateUntil = SystemClock.uptimeMillis() + 500;
                return true;
            }
        }
        return taken;
    }

    /**
     * A key has come up that did not go down here. What goes down in a text field is heard by the keyboard app first;
     * some (Gboard on Android 16) keep an Enter for a moment and send it on by another way, so that it comes after this.
     *
     * @return whether that was all there is to do; when it goes down after all, nobody hears of it
     */
    protected boolean onUpFirst(KeyEvent event) {
        return false;
    }

    /** @return whether to take it; then it comes again and again as long as it is held */
    protected abstract boolean onDown(KeyEvent event);

    /** What a key writes together with these counts, and not the key itself. */
    protected static boolean isHeld(KeyEvent event) {
        return event.isCtrlPressed() || event.isAltPressed() || event.isMetaPressed();
    }

    protected static boolean isEnter(int key) {
        return key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER || key == KeyEvent.KEYCODE_DPAD_CENTER;
    }
}
