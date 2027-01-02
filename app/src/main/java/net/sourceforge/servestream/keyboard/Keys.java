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

    /** @return whether the key has been taken */
    public final boolean onKey(KeyEvent event) {
        int key = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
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
            mTaken.delete(key);
        }
        return taken;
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
