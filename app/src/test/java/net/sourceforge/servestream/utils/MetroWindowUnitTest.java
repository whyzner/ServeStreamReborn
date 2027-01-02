package net.sourceforge.servestream.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Whether the big "ServeStream" stands above the sections of the Metro look, on real devices each way they can be held. */
public class MetroWindowUnitTest {
    private static void title(boolean expected, int width, int height, float letters, int sdk) {
        assertEquals(width + "x" + height + " x" + letters + ", Android API " + sdk, expected, new MetroWindow(width, height, letters, sdk).bigTitle());
    }

    @Test
    public void realWindows() {
        // phones from 360x640 dp on, foldables and tablets: as ever
        title(true, 411, 914, 1, 36);
        title(true, 360, 780, 1, 34);
        title(true, 360, 640, 1, 36);
        title(true, 360, 568, 1, 26);
        title(true, 344, 882, 1, 34);
        title(true, 555, 876, 1, 37); // Galaxy Z Fold8, closed
        title(true, 821, 1088, 1, 37); // and open
        title(true, 800, 1280, 1, 36);
        // two thirds of a Galaxy Z Fold8, closed (split screen): not wide enough for a picture beside the buttons
        title(false, 555, 524, 1, 36);
        title(false, 555, 452, 1, 31);
        // small phones
        title(false, 320, 480, 1, 36);
        title(true, 320, 569, 1, 36);
        title(true, 320, 497, 1, 21);
        // half of a phone, and a closed Galaxy Z Flip
        title(false, 411, 446, 1, 36);
        title(false, 411, 373, 1, 28);
        title(false, 361, 399, 1, 36);
    }

    @Test
    public void onItsSide() {
        title(true, 914, 411, 1, 36);
        title(true, 780, 360, 1, 36);
        title(true, 867, 336, 1, 30);
        title(true, 780, 360, 1.15f, 36);
        title(true, 882, 344, 1, 34 + 1); // Galaxy Z Fold4, closed
        title(true, 569, 320, 1, 36);
        title(true, 533, 296, 1, 26);
        title(false, 568, 236, 1, 31);
        title(false, 711, 320, 1.3f, 36);
        title(true, 914, 411, 2, 36);
        title(false, 822, 339, 2, 31);
        title(true, 876, 555, 1, 37); // Galaxy Z Fold8, closed
        title(true, 1088, 821, 1, 37); // and open
        title(true, 1280, 800, 1, 36);
        title(true, 704, 845, 1, 34); // Galaxy Z Fold4, open: nearly square
        title(true, 673, 841, 1, 34); // Galaxy Z Fold3, Pixel Fold
        // half of a phone on its side
        title(false, 457, 411, 1, 36);
        title(false, 399, 289, 1, 31);
        // small phones with the navigation bar at the side
        title(true, 520, 290, 1, 21);
        title(true, 480, 296, 1, 26);
        // next to nothing
        title(false, 300, 150, 1, 31);
        title(false, 400, 100, 1, 31);
    }
}
