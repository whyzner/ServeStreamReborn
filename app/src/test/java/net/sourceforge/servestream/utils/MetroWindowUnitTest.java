package net.sourceforge.servestream.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** How "now playing" of the Metro look is arranged on real devices, each way they can be held. */
public class MetroWindowUnitTest {
    private static String is(int width, int height, float letters, int sdk) {
        MetroWindow w = new MetroWindow(width, height, letters, sdk);
        return (w.sideBySide() ? "side" : "upright") + (w.oneRow() ? ", one row" : ", two rows") + (w.bigTitle() ? "" : ", no title");
    }

    @Test
    public void upright() {
        // phones from 360x640 dp on, foldables and tablets: as ever
        assertEquals("upright, two rows", is(411, 914, 1, 36));
        assertEquals("upright, two rows", is(360, 780, 1, 34));
        assertEquals("upright, two rows", is(360, 640, 1, 36));
        assertEquals("upright, two rows", is(360, 568, 1, 26));
        assertEquals("upright, two rows", is(344, 882, 1, 34));
        assertEquals("upright, two rows", is(555, 876, 1, 37)); // Galaxy Z Fold8, closed
        assertEquals("upright, two rows", is(821, 1088, 1, 37)); // and open
        assertEquals("upright, two rows", is(800, 1280, 1, 36));
        // two thirds of a Galaxy Z Fold8, closed (split screen): not wide enough for a picture beside the buttons
        assertEquals("upright, one row, no title", is(555, 524, 1, 36));
        assertEquals("upright, one row, no title", is(555, 452, 1, 31));
        // small phones
        assertEquals("upright, one row, no title", is(320, 480, 1, 36));
        assertEquals("upright, one row", is(320, 569, 1, 36));
        assertEquals("upright, one row", is(320, 497, 1, 21));
        // half of a phone, and a closed Galaxy Z Flip
        assertEquals("upright, one row, no title", is(411, 446, 1, 36));
        assertEquals("upright, one row, no title", is(411, 373, 1, 28));
        assertEquals("upright, one row, no title", is(361, 399, 1, 36));
    }

    @Test
    public void onItsSide() {
        assertEquals("side, two rows", is(914, 411, 1, 36));
        assertEquals("side, two rows", is(780, 360, 1, 36));
        assertEquals("side, two rows", is(867, 336, 1, 30));
        assertEquals("side, one row", is(780, 360, 1.15f, 36));
        assertEquals("side, one row", is(882, 344, 1, 34 + 1)); // Galaxy Z Fold4, closed
        assertEquals("side, one row", is(569, 320, 1, 36));
        assertEquals("side, one row", is(533, 296, 1, 26));
        assertEquals("side, one row, no title", is(568, 236, 1, 31));
        assertEquals("side, one row, no title", is(711, 320, 1.3f, 36));
        assertEquals("side, one row", is(914, 411, 2, 36));
        assertEquals("side, one row, no title", is(822, 339, 2, 31));
        assertEquals("side, two rows", is(876, 555, 1, 37)); // Galaxy Z Fold8, closed
        assertEquals("side, two rows", is(1088, 821, 1, 37)); // and open
        assertEquals("side, two rows", is(1280, 800, 1, 36));
        assertEquals("side, two rows", is(704, 845, 1, 34)); // Galaxy Z Fold4, open: nearly square
        assertEquals("side, two rows", is(673, 841, 1, 34)); // Galaxy Z Fold3, Pixel Fold
        // half of a phone on its side
        assertEquals("upright, one row, no title", is(457, 411, 1, 36));
        assertEquals("upright, one row, no title", is(399, 289, 1, 31));
        // small phones with the navigation bar at the side
        assertEquals("side, one row", is(520, 290, 1, 21));
        assertEquals("side, one row", is(480, 296, 1, 26));
        // next to nothing
        assertEquals("upright, one row, no title", is(300, 150, 1, 31));
        assertEquals("upright, one row, no title", is(400, 100, 1, 31));
    }

    /** The picture leaves room for the six round buttons beside it. */
    @Test
    public void widestPicture() {
        assertEquals(128, 496 * new MetroWindow(520, 290, 1, 21).widestPicture(), 0.1);
        assertEquals(88, 456 * new MetroWindow(480, 296, 1, 26).widestPicture(), 0.1);
        assertEquals(0.58, new MetroWindow(1088, 821, 1, 37).widestPicture(), 0.01);
        assertEquals(0.58, new MetroWindow(960, 411, 1, 36).widestPicture(), 0.01);
        // three buttons need 212 dp, and the margins and small buttons 96
        for (int width = 520; width < 1300; width++) {
            MetroWindow w = new MetroWindow(width, 620, 1, 34);
            assertEquals(true, w.sideBySide());
            assertEquals(width + " dp wide", true, width - 96 - (width - 24) * w.widestPicture() >= 212);
        }
    }

    /** A picture that is narrow because of the buttons is too low for the titles and the buttons beside it. */
    @Test
    public void tallerThanPicture() {
        assertEquals(true, new MetroWindow(555, 620, 1, 34).tallerThanPicture());
        assertEquals(false, new MetroWindow(673, 841, 1, 34).tallerThanPicture());
        assertEquals(false, new MetroWindow(1088, 821, 1, 37).tallerThanPicture());
        assertEquals(false, new MetroWindow(780, 360, 1, 36).tallerThanPicture());
    }

    /** Shuffle and repeat are beside each other only where the picture is lower than the two of them. */
    @Test
    public void flat() {
        assertEquals(true, new MetroWindow(399, 289, 1, 31).flat());
        assertEquals(true, new MetroWindow(411, 360, 2, 31).flat());
        assertEquals(false, new MetroWindow(361, 327, 1, 28).flat());
        assertEquals(false, new MetroWindow(399, 361, 1, 35).flat());
        assertEquals(false, new MetroWindow(320, 497, 1, 21).flat());
    }
}
