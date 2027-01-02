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

import android.view.KeyEvent;

/**
 * What the keys of a keyboard do. Two kinds of screens have them: where a list of stations is, letters find a
 * station; in the player (and on "now playing" of Metro) they stand for its buttons.
 *
 * Phones with a keyboard have neither arrows nor a row of digits, and some no Tab, Esc or Ctrl (Unihertz Titan 2,
 * Zinwa Q25, Minimal Phone): all that matters is on a letter, the space bar or Enter, and a digit is a letter
 * with Alt.
 *
 * (No Android in here but the numbers of the keys: ShortcutsUnitTest.)
 */
public final class Shortcuts {
    public static final int NOTHING = 0;
    public static final int PLAY_OR_PAUSE = 1;
    public static final int NEXT = 2;
    public static final int PREVIOUS = 3;
    public static final int RECORD = 4;
    /** Ten seconds back, or on. */
    public static final int BACK = 5;
    public static final int ON = 6;
    public static final int LIVE = 7;
    public static final int SHUFFLE = 8;
    public static final int REPEAT = 9;
    public static final int QUEUE = 10;
    public static final int SLEEP_TIMER = 11;
    public static final int HELP = 12;
    /** The station with a number: {@link #number}. */
    public static final int STATION = 13;
    /** What is typed finds a station. */
    public static final int FIND = 14;

    private Shortcuts() {
    }

    /**
     * @param letter what the key writes, with the keys held with it: KeyEvent.getUnicodeChar()
     * @param held   Ctrl, Alt or the key of the system is held: what it writes counts, and not the key itself
     */
    public static int inPlayer(int key, int letter, boolean held) {
        int common = anywhere(key, letter);
        if (common != NOTHING || held) {
            return common;
        }
        switch (key) {
            case KeyEvent.KEYCODE_SPACE:
            case KeyEvent.KEYCODE_K:
                return PLAY_OR_PAUSE;
            case KeyEvent.KEYCODE_N:
                return NEXT;
            case KeyEvent.KEYCODE_P:
                return PREVIOUS;
            case KeyEvent.KEYCODE_R:
                return RECORD;
            case KeyEvent.KEYCODE_J:
                return BACK;
            case KeyEvent.KEYCODE_L:
                return ON;
            case KeyEvent.KEYCODE_G:
                return LIVE;
            case KeyEvent.KEYCODE_S:
                return SHUFFLE;
            case KeyEvent.KEYCODE_E:
                return REPEAT;
            case KeyEvent.KEYCODE_Q:
                return QUEUE;
            case KeyEvent.KEYCODE_Z:
                return SLEEP_TIMER;
            case KeyEvent.KEYCODE_H:
                return HELP;
            default:
                return NOTHING;
        }
    }

    /**
     * @param typing something has been typed already: then a space, a digit and a sign belong to it
     */
    public static int inList(int key, int letter, boolean typing, boolean held) {
        boolean writes = letter > ' ' && Character.isDefined(letter) && !Character.isISOControl(letter);
        if (typing) {
            return writes || key == KeyEvent.KEYCODE_SPACE && !held ? FIND : NOTHING;
        }
        int common = anywhere(key, letter);
        if (common != NOTHING) {
            return common;
        }
        if (key == KeyEvent.KEYCODE_SPACE && !held) {
            return PLAY_OR_PAUSE;
        }
        // (a stroke begins it, too: then the first thing that is typed may be a digit)
        return writes && (Character.isLetter(letter) || letter == '/') ? FIND : NOTHING;
    }

    private static int anywhere(int key, int letter) {
        if (number(key, letter) > 0) {
            return STATION;
        }
        return letter == '?' ? HELP : NOTHING;
    }

    /** 1 to 9, and 10 for the 0; 0: no digit. */
    public static int number(int key, int letter) {
        int digit = letter >= '0' && letter <= '9' ? letter - '0' : letter != 0 ? -1
                : key >= KeyEvent.KEYCODE_0 && key <= KeyEvent.KEYCODE_9 ? key - KeyEvent.KEYCODE_0
                : key >= KeyEvent.KEYCODE_NUMPAD_0 && key <= KeyEvent.KEYCODE_NUMPAD_9 ? key - KeyEvent.KEYCODE_NUMPAD_0 : -1;
        return digit == 0 ? 10 : Math.max(0, digit);
    }
}
