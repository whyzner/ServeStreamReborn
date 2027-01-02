package net.sourceforge.servestream.keyboard;

import static org.junit.Assert.assertEquals;

import android.view.KeyEvent;

import org.junit.Test;

public class ShortcutsUnitTest {
    @Test
    public void lettersInThePlayer() {
        int[][] keys = {{KeyEvent.KEYCODE_SPACE, ' ', Shortcuts.PLAY_OR_PAUSE}, {KeyEvent.KEYCODE_K, 'k', Shortcuts.PLAY_OR_PAUSE},
                {KeyEvent.KEYCODE_N, 'n', Shortcuts.NEXT}, {KeyEvent.KEYCODE_P, 'p', Shortcuts.PREVIOUS}, {KeyEvent.KEYCODE_R, 'r', Shortcuts.RECORD},
                {KeyEvent.KEYCODE_J, 'j', Shortcuts.BACK}, {KeyEvent.KEYCODE_L, 'l', Shortcuts.ON}, {KeyEvent.KEYCODE_G, 'g', Shortcuts.LIVE},
                {KeyEvent.KEYCODE_S, 's', Shortcuts.SHUFFLE}, {KeyEvent.KEYCODE_E, 'e', Shortcuts.REPEAT}, {KeyEvent.KEYCODE_Q, 'q', Shortcuts.QUEUE},
                {KeyEvent.KEYCODE_Z, 'z', Shortcuts.SLEEP_TIMER}, {KeyEvent.KEYCODE_H, 'h', Shortcuts.HELP}};
        for (int[] key : keys) {
            assertEquals("" + (char) key[1], key[2], Shortcuts.inPlayer(key[0], key[1], false));
            // a big letter, and a keyboard that writes other letters (Russian, Korean)
            assertEquals("" + (char) key[1], key[2], Shortcuts.inPlayer(key[0], Character.toUpperCase(key[1]), false));
            assertEquals("" + (char) key[1], key[2], Shortcuts.inPlayer(key[0], 0x0431, false));
            // with Ctrl or Alt it is not ours
            if (key[1] != ' ') assertEquals("" + (char) key[1], Shortcuts.NOTHING, Shortcuts.inPlayer(key[0], 0, true));
        }
        assertEquals(Shortcuts.NOTHING, Shortcuts.inPlayer(KeyEvent.KEYCODE_ENTER, '\n', false));
        assertEquals(Shortcuts.NOTHING, Shortcuts.inPlayer(KeyEvent.KEYCODE_DPAD_LEFT, 0, false));
        assertEquals(Shortcuts.NOTHING, Shortcuts.inPlayer(KeyEvent.KEYCODE_BACK, 0, false));
        assertEquals(Shortcuts.NOTHING, Shortcuts.inPlayer(KeyEvent.KEYCODE_X, 'x', false));
    }

    /** On these phones a digit is a letter with Alt (Titan 2: W is 1, C is 8, Q is 0). */
    @Test
    public void digits() {
        assertEquals(Shortcuts.STATION, Shortcuts.inPlayer(KeyEvent.KEYCODE_W, '1', true));
        assertEquals(1, Shortcuts.number(KeyEvent.KEYCODE_W, '1'));
        assertEquals(8, Shortcuts.number(KeyEvent.KEYCODE_C, '8'));
        assertEquals(10, Shortcuts.number(KeyEvent.KEYCODE_Q, '0'));
        assertEquals(Shortcuts.STATION, Shortcuts.inList(KeyEvent.KEYCODE_W, '1', false, true));
        // a row of digits, and those at the side
        assertEquals(3, Shortcuts.number(KeyEvent.KEYCODE_3, '3'));
        assertEquals(3, Shortcuts.number(KeyEvent.KEYCODE_3, 0));
        assertEquals(9, Shortcuts.number(KeyEvent.KEYCODE_NUMPAD_9, 0));
        assertEquals(10, Shortcuts.number(KeyEvent.KEYCODE_0, '0'));
        // (shift and 3)
        assertEquals(0, Shortcuts.number(KeyEvent.KEYCODE_3, '#'));
        assertEquals(0, Shortcuts.number(KeyEvent.KEYCODE_W, 'w'));
    }

    @Test
    public void inTheList() {
        assertEquals(Shortcuts.FIND, Shortcuts.inList(KeyEvent.KEYCODE_M, 'm', false, false));
        assertEquals(Shortcuts.FIND, Shortcuts.inList(KeyEvent.KEYCODE_R, 'r', false, false));
        assertEquals(Shortcuts.FIND, Shortcuts.inList(KeyEvent.KEYCODE_R, 'R', false, false));
        assertEquals(Shortcuts.PLAY_OR_PAUSE, Shortcuts.inList(KeyEvent.KEYCODE_SPACE, ' ', false, false));
        assertEquals(Shortcuts.HELP, Shortcuts.inList(KeyEvent.KEYCODE_SLASH, '?', false, false));
        assertEquals(Shortcuts.FIND, Shortcuts.inList(KeyEvent.KEYCODE_SLASH, '/', false, false));
        assertEquals(Shortcuts.NOTHING, Shortcuts.inList(KeyEvent.KEYCODE_ENTER, '\n', false, false));
        assertEquals(Shortcuts.NOTHING, Shortcuts.inList(KeyEvent.KEYCODE_T, '(', false, true));
        assertEquals(Shortcuts.NOTHING, Shortcuts.inList(KeyEvent.KEYCODE_DPAD_DOWN, 0, false, false));
        // once something has been typed, these belong to it
        assertEquals(Shortcuts.FIND, Shortcuts.inList(KeyEvent.KEYCODE_SPACE, ' ', true, false));
        assertEquals(Shortcuts.FIND, Shortcuts.inList(KeyEvent.KEYCODE_W, '1', true, true));
        assertEquals(Shortcuts.FIND, Shortcuts.inList(KeyEvent.KEYCODE_B, '.', true, true));
        assertEquals(Shortcuts.FIND, Shortcuts.inList(KeyEvent.KEYCODE_SLASH, '?', true, false));
        assertEquals(Shortcuts.NOTHING, Shortcuts.inList(KeyEvent.KEYCODE_ENTER, '\n', true, false));
        assertEquals(Shortcuts.NOTHING, Shortcuts.inList(KeyEvent.KEYCODE_DPAD_DOWN, 0, true, false));
        assertEquals(Shortcuts.NOTHING, Shortcuts.inList(KeyEvent.KEYCODE_DEL, 0, true, false));
    }
}
