package net.sourceforge.servestream.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import net.sourceforge.servestream.utils.MetroNowPlayingPlan.Box;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The "now playing" page of Metro, and its player, in real windows and in thousands of made-up ones: nothing covers
 * anything else or is cut off, a finger hits every button, and the picture is as large as it can be.
 */
public class MetroNowPlayingPlanUnitTest {
    /** A font that is about as wide and as high as those of the phones. */
    private static final class Letters implements MetroNowPlayingPlan.Name {
        private final String text;
        private final float dp;
        private final float scale;
        private String written = "";
        private float size;
        private int lines;
        private boolean cut;

        Letters(String text, float dp, float scale) {
            this.text = text;
            this.dp = dp;
            this.scale = scale;
        }

        static float width(String text, float size) {
            float width = 0;
            for (char c : text.toCharArray()) width += width(c);
            return width * size;
        }

        private static float width(char c) {
            return c > 0x2e80 ? 0.92f : c == ' ' ? 0.25f : Character.isDigit(c) ? 0.56f : 0.53f;
        }

        private boolean wide() {
            for (char c : written.toCharArray()) if (c > 0x2e80) return true;
            return false;
        }

        @Override
        public float pixels(float sp) {
            return sp * scale * dp;
        }

        @Override
        public String text() {
            return text;
        }

        @Override
        public float[] widths() {
            float[] widths = new float[text.length()];
            for (int i = 0; i < widths.length; i++) widths[i] = width(text.charAt(i));
            return widths;
        }

        @Override
        public void write(String what, float size, int room, int most) {
            this.size = size;
            written = what;
            lines = 0;
            for (String line : what.split("\n")) lines += (int) Math.ceil(width(line, size) / room - 1e-4);
            cut = lines > most;
            lines = Math.min(lines, most);
        }

        @Override
        public int height() {
            return Math.round((lines * (wide() ? 1.45f : 1.17f) + 0.15f) * size);
        }

        @Override
        public int baseline() {
            return Math.round((wide() ? 1.24f : 1.01f) * size);
        }
    }

    /** What is said about what plays. */
    private static final class Playing {
        String name = "Radio Korea";
        boolean live = true;
        boolean by;
        boolean stations = true;
        boolean alone;
        String elapsed = "8:47";
        String recording = "";
        String rest = "";
        String position = "1 / 1";

        static Playing station(String name) {
            Playing playing = new Playing();
            playing.name = name;
            return playing;
        }

        static Playing file() {
            Playing playing = new Playing();
            playing.name = "20270102_Radio Korea";
            playing.live = playing.stations = false;
            playing.elapsed = "12:02";
            playing.rest = "-1:03:33";
            playing.position = "3 / 12";
            return playing;
        }
    }

    /** The page, when the window has the title, the sections, the bar and the bars of the system, too. */
    private static MetroNowPlayingPlan plan(int width, int height, float dp, float scale, Playing playing) {
        int free = height - 48;
        boolean low = free < 480;
        boolean title = new MetroWindow(width, height, scale, 36).bigTitle();
        float above = 2 + Math.max(low ? 40 : 48, 1.172f * (low ? 20 : 26) * scale + 12) + (title ? 6 + 1.17f * (low ? 30 : 46) * scale : 0);
        return page(width, Math.round(free - above - (low ? 52 : 60)), (float) width / height, low, dp, scale, playing);
    }

    /** The player: below the bar of the app, and in a high window below the big title, too (values-h540dp-port). */
    private static MetroNowPlayingPlan player(int width, int height, float dp, float scale, Playing playing) {
        int free = height - 48;
        float title = height > width && free >= 540 ? (1.172f * 56 + 1.33f * 15) * scale + 6 : 0;
        return page(width, Math.round(free - 64 - title), (float) width / height, free < 480, dp, scale, playing);
    }

    private static Letters last; // the name as it was written at last

    private static MetroNowPlayingPlan page(int width, int high, float ratio, boolean low, float dp, float scale, Playing playing) {
        MetroNowPlayingPlan plan = new MetroNowPlayingPlan(dp);
        float numbers = (low ? 13 : 15) * scale * dp, live = (low ? 14 : 18) * scale * dp;
        if (playing.live) {
            plan.liveWidth = Math.round(Letters.width("LIVE", live));
            plan.liveHeight = Math.round(1.33f * live);
            plan.liveBaseline = Math.round(1.05f * live);
        }
        plan.byHeight = playing.by ? Math.round(1.33f * (low ? 14 : 16) * scale * dp) : 0;
        plan.elapsedWidth = Math.round(Letters.width(playing.elapsed, numbers));
        plan.recordingWidth = Math.round(Letters.width(playing.recording, numbers) * 1.1f);
        plan.restWidth = Math.round(Letters.width(playing.rest, numbers));
        plan.positionWidth = Math.round(Letters.width(playing.position, numbers));
        plan.numberHeight = Math.round(1.33f * numbers);
        plan.stationRow = playing.stations;
        plan.stations = !playing.alone;
        last = new Letters(playing.name, dp, scale);
        plan.arrange(Math.round(width * dp), Math.round(high * dp), ratio, last);
        return plan;
    }

    private static String what(MetroNowPlayingPlan p, float dp) {
        return new String[] {"upright", "beside", "square", "no picture"}[p.form] + (p.oneRow ? ", one row" : "") + ", picture "
                + Math.round(p.picture.width / dp) + ", name " + Math.round(p.nameSize / dp) + ", buttons " + Math.round(p.circles[5] / dp);
    }

    // ---- the twenty windows of the design, each of them as large as such a device is

    private static final int[][] DESIGN = {{411, 905}, {411, 891}, {384, 832}, {360, 740}, {720, 1152}, {924, 1480}, {555, 876},
            {411, 960}, {821, 1088}, {859, 954}};

    @Test
    public void design() {
        String[] upright = {
                "upright, picture 343, name 40, buttons 66", "upright, picture 343, name 40, buttons 64",
                "upright, picture 316, name 40, buttons 57", "upright, picture 292, name 40, buttons 42",
                "upright, picture 652, name 52, buttons 52", "upright, picture 856, name 60, buttons 80",
                "upright, picture 400, name 46, buttons 47", "upright, picture 343, name 40, buttons 66",
                "upright, picture 590, name 56, buttons 50", "square, picture 525, name 64, buttons 56"};
        String[] side = {
                "beside, picture 215, name 40, buttons 41", "beside, picture 215, name 40, buttons 41",
                "beside, picture 188, name 40, buttons 38", "beside, picture 164, name 37, buttons 38",
                "beside, picture 478, name 56, buttons 92", "beside, picture 682, name 68, buttons 104",
                "beside, picture 313, name 46, buttons 60", "beside, picture 215, name 40, buttons 41",
                "beside, picture 579, name 62, buttons 96", "beside, picture 617, name 56, buttons 57"};
        StringBuilder wrong = new StringBuilder();
        for (int i = 0; i < DESIGN.length; i++) {
            for (int turned = 0; turned < 2; turned++) {
                int width = DESIGN[i][turned], height = DESIGN[i][1 - turned];
                MetroNowPlayingPlan p = plan(width, height, 3, 1, new Playing());
                String is = what(p, 3), expected = (turned == 0 ? upright : side)[i];
                if (!is.equals(expected)) wrong.append("\n").append(width).append("x").append(height).append(": ").append(is);
                check(width + "x" + height, p, width, 3, true);
            }
        }
        assertEquals("", wrong.toString());
    }

    /** Density changes nothing but the sharpness. */
    @Test
    public void density() {
        for (int[] size : DESIGN) {
            for (int turned = 0; turned < 2; turned++) {
                MetroNowPlayingPlan one = plan(size[turned], size[1 - turned], 4, 1, new Playing());
                for (float dp : new float[] {1.5f, 2, 2.625f, 3.5f}) {
                    MetroNowPlayingPlan other = plan(size[turned], size[1 - turned], dp, 1, new Playing());
                    assertEquals(one.form, other.form);
                    assertEquals(size[turned] + " " + dp, one.picture.width / 4f, other.picture.width / dp, 1.5);
                    assertEquals(one.buttons[4].top / 4f, other.buttons[4].top / dp, 1.5);
                }
            }
        }
    }

    private static String name(String name, int width, int height) {
        plan(width, height, 3, 1, Playing.station(name));
        return last.written + (last.cut ? " ..." : "");
    }

    /** One line while that is large, else two that are about as long as each other, and no word is torn for it. */
    @Test
    public void linesOfTheName() {
        assertEquals("Radio Korea", name("Radio Korea", 335, 736));
        assertEquals("KBS 클래식FM", name("KBS 클래식FM", 411, 914));
        assertEquals("TBN 한국교통방송\n경인", name("TBN 한국교통방송 경인", 335, 736));
        assertEquals("TBN 한국교통방송\n경인 표준FM 100.5", name("TBN 한국교통방송 경인 표준FM 100.5", 335, 736));
        assertEquals("Radio Seoul\nAM 1650", name("Radio Seoul AM 1650", 1088, 821));
        // a word with a hyphen is one word, and where letters can be much larger for it the name has two lines
        assertEquals("Korean-American\nRadio", name("Korean-American Radio", 1536, 960));
        assertEquals("Korean-American Radio", name("Korean-American Radio", 960, 1536));
        assertEquals("The Best Of Classical Music And\nJazz Around The Clock From Vienna",
                name("The Best Of Classical Music And Jazz Around The Clock From Vienna", 1088, 821));
        // one word that is too long for it
        assertEquals("한국교통방송대구\n경북본부제1라디오", name("한국교통방송대구경북본부제1라디오", 335, 736));
        assertEquals("中央人民广播\n电台音乐之声", name("中央人民广播电台音乐之声", 335, 736));
        // (where an address is broken is up to the phone)
        assertEquals("http://radio.example.com/listen.mp3", name("http://radio.example.com/listen.mp3", 335, 736).replace("\n", ""));
        // longer than two lines of small letters
        assertTrue(name("The Best Of Classical Music And Jazz Around The Clock From Vienna And From Salzburg And Graz", 335, 736).endsWith(" ..."));
        assertTrue(name("국립국악원 국악방송 서울 경기 99.1MHz 전주 남원 95.3MHz 남도 107.7MHz 경주 포항 107.9MHz", 335, 736).startsWith("국립국악원 국악방송 서울\n경기"));
    }

    /** Upright the second line of the name is at the expense of the picture: not for letters that are hardly any larger. */
    @Test
    public void secondLineIsWorthIt() {
        int two = 0;
        for (int width = 320; width < 1000; width += 11) {
            for (int height = width * 5 / 4 + 1; height < width * 9 / 4; height += 23) {
                for (String name : new String[] {"Korean-American Radio", "K-Radio 1230 (우리방송)", "TBN 한국교통방송 경인", "Radio Seoul AM 1650"}) {
                    MetroNowPlayingPlan p = plan(width, height, 3, 1, Playing.station(name));
                    float one = 0.99f * (p.name.width) / Letters.width(name, 1);
                    if (p.form != MetroNowPlayingPlan.UPRIGHT || !last.written.contains("\n") || one < 20 * 3) continue;
                    two++;
                    assertTrue(width + "x" + height + " " + name + ": " + what(p, 3) + ", in one line " + one / 3, p.nameSize >= 1.19f * one);
                }
            }
        }
        assertTrue("" + two, two > 50);
    }

    // ---- the owner's devices

    /** vivo X300 Ultra, Galaxy Z Fold8 folded and open, Galaxy Tab S10 FE, Galaxy XCover 5. */
    private static final int[][] OWNERS = {{411, 905}, {555, 876}, {821, 1088}, {960, 1536}, {384, 789}};

    /**
     * A recording has three buttons and a lot of room: none of them is small (they were 38 dp on a folded Galaxy
     * Z Fold8), the name of the station is no smaller for it, and the picture stays large.
     */
    @Test
    public void recordings() {
        Playing recording = Playing.file();
        recording.name = "K-Radio 1230 (우리방송) 2027-01-02 22.48.05";
        recording.elapsed = "0:18";
        recording.rest = "-0:52";
        recording.position = "1 / 1";
        for (int[] size : OWNERS) {
            for (int turned = 0; turned < 2; turned++) {
                int width = size[turned], height = size[1 - turned];
                for (MetroNowPlayingPlan p : new MetroNowPlayingPlan[] {plan(width, height, 3, 1, recording), player(width, height, 3, 1, recording)}) {
                    String is = width + "x" + height + ": " + what(p, 3);
                    check(is, p, width, 3, true);
                    assertTrue(is, p.circles[5] >= 52 * 3);
                    assertTrue(is, p.nameSize >= (turned == 0 ? 30 : 28) * 3);
                    if (turned == 0) assertTrue(is, p.picture.width >= 0.75f * (width - 68) * 3);
                }
            }
        }
    }

    /** The player has less room than the page where it has its big title, and more where it lies on its side. */
    @Test
    public void player() {
        String[] upright = {"upright, picture 343, name 40, buttons 66", "upright, picture 414, name 46, buttons 47",
                "upright, picture 601, name 56, buttons 51", "upright, picture 892, name 62, buttons 88", "upright, picture 316, name 40, buttons 50"};
        String[] side = {"beside, picture 286, name 44, buttons 55", "beside, picture 419, name 52, buttons 80",
                "beside, picture 685, name 69, buttons 72", "beside, picture 824, name 77, buttons 104", "beside, picture 259, name 43, buttons 50"};
        StringBuilder wrong = new StringBuilder();
        for (int i = 0; i < OWNERS.length; i++) {
            for (int turned = 0; turned < 2; turned++) {
                int width = OWNERS[i][turned], height = OWNERS[i][1 - turned];
                MetroNowPlayingPlan p = player(width, height, 3, 1, new Playing());
                String is = what(p, 3);
                if (!is.equals((turned == 0 ? upright : side)[i])) wrong.append("\n").append(width).append("x").append(height).append(": ").append(is);
                check(width + "x" + height, p, width, 3, true);
            }
        }
        assertEquals("", wrong.toString());
    }

    /** Unihertz Titan, Titan 2, Titan Pocket and Titan Slim, Zinwa Q25 and P26, Minimal Phone; the Q25 with everything large. */
    private static final int[][] KEYBOARDS = {{477, 479}, {480, 480}, {521, 524}, {384, 640}, {597, 597}, {554, 554}, {533, 711}, {411, 411}, {360, 360}};

    /** A small, mostly square screen above a keyboard: the picture stays the largest thing on it, and no button is lost. */
    @Test
    public void keyboardPhones() {
        String[] page = {"square, picture 236, name 41, buttons 41", "square, picture 238, name 41, buttons 41",
                "square, picture 265, name 44, buttons 45", "upright, one row, picture 255, name 40, buttons 38",
                "square, picture 290, name 51, buttons 50", "square, picture 251, name 47, buttons 49",
                "upright, one row, picture 331, name 45, buttons 45", "square, picture 183, name 40, buttons 38", "square, picture 132, name 40, buttons 38"};
        String[] player = {page[0], page[1], page[2], "upright, one row, picture 269, name 40, buttons 38",
                "square, picture 316, name 51, buttons 46", "square, picture 287, name 47, buttons 46",
                "upright, one row, picture 345, name 45, buttons 45", page[7], page[8]};
        StringBuilder wrong = new StringBuilder();
        for (int i = 0; i < KEYBOARDS.length; i++) {
            int width = KEYBOARDS[i][0], height = KEYBOARDS[i][1];
            MetroNowPlayingPlan p = plan(width, height, 3, 1, new Playing());
            String is = what(p, 3);
            if (!is.equals(page[i])) wrong.append("\n").append(width).append("x").append(height).append(": ").append(is);
            check(width + "x" + height, p, width, 3, true);
            p = player(width, height, 3, 1, new Playing());
            is = what(p, 3);
            if (!is.equals(player[i])) wrong.append("\n").append(width).append("x").append(height).append(", player: ").append(is);
            check("player " + width + "x" + height, p, width, 3, true);
        }
        assertEquals("", wrong.toString());
    }

    // ---- every window

    private static final String[] NAMES = {"KBS", "Radio Korea", "Radio Seoul AM 1650", "TBN 한국교통방송 경인", "한국교통방송대구경북본부제1라디오",
            "The Best Of Classical Music And Jazz Around The Clock From Vienna", "아이유 - 밤편지 (Through the Night) 리마스터 2024 라이브", "中央人民广播电台音乐之声"};

    private static List<Playing> everything() {
        List<Playing> all = new ArrayList<Playing>();
        for (String name : NAMES) {
            Playing playing = Playing.station(name);
            all.add(playing);
            playing = Playing.station(name);
            playing.by = true;
            playing.recording = "REC  12:04";
            playing.elapsed = "1:02:10";
            all.add(playing);
        }
        all.add(Playing.file());
        Playing both = Playing.file();
        both.stations = true;
        both.recording = "REC  1:12:04";
        both.elapsed = "1:12:02";
        both.position = "123 / 456";
        both.alone = true;
        all.add(both);
        return all;
    }

    /** Phones, foldables, tablets and halves of them, both ways, with small and with the largest letters. */
    @Test
    public void everyWindow() {
        int[][] windows = {{320, 480}, {320, 569}, {320, 711}, {335, 736}, {344, 882}, {360, 640}, {360, 780}, {361, 399}, {411, 446},
                {411, 914}, {524, 555}, {555, 876}, {600, 960}, {673, 841}, {707, 823}, {750, 832}, {800, 1280}, {821, 1088}, {859, 954}};
        for (int[] window : windows) {
            for (int turned = 0; turned < 2; turned++) {
                int width = window[turned], height = window[1 - turned];
                for (float scale : new float[] {0.85f, 1, 1.15f, 1.3f, 1.5f, 2}) {
                    for (Playing playing : everything()) {
                        MetroNowPlayingPlan p = plan(width, height, 2.625f, scale, playing);
                        check(width + "x" + height + " x" + scale + " " + playing.name, p, width, 2.625f, true);
                        p = player(width, height, 2.625f, scale, playing);
                        check("the player in " + width + "x" + height + " x" + scale + " " + playing.name, p, width, 2.625f, true);
                    }
                }
            }
        }
    }

    @Test
    public void anyWindow() {
        Random random = new Random(1);
        List<Playing> all = everything();
        for (int i = 0; i < 60000; i++) {
            int width = 300 + random.nextInt(1700), high = 130 + random.nextInt(1300);
            float ratio = (float) width / (high + 150 + random.nextInt(70)), dp = 1 + random.nextInt(25) / 8f, scale = 0.85f + random.nextInt(8) * 0.1f;
            Playing playing = all.get(random.nextInt(all.size()));
            MetroNowPlayingPlan p = page(width, high, ratio, high < 340, dp, scale, playing);
            check("a page of " + width + "x" + high + ", ratio " + ratio + ", dp " + dp + ", x" + scale + " " + playing.name, p, width, dp, false);
        }
    }

    /** Whatever the size is, it does not fail. */
    @Test
    public void nextToNothing() {
        for (int width = 0; width < 420; width += 7) {
            for (int high = 0; high < 200; high += 7) {
                for (Playing playing : everything()) {
                    page(width, high, width / (high + 100f), true, 2, 1, playing);
                }
            }
        }
    }

    private static boolean over(Box a, Box b, float by) {
        return a.width > 0 && b.width > 0 && a.left + by < b.right() && b.left + by < a.right() && a.top + by < b.bottom() && b.top + by < a.bottom();
    }

    private static void check(String on, MetroNowPlayingPlan p, int width, float dp, boolean real) {
        on += ": " + what(p, dp);
        int high = p.height();
        boolean small = p.form == MetroNowPlayingPlan.NO_PICTURE;
        // it is a square, and shuffle, repeat and the queue are right beside it
        assertEquals(on, p.picture.width, p.picture.height);
        List<Box> touched = new ArrayList<Box>();
        for (Box icon : new Box[] {p.shuffle, p.repeat, p.queue}) {
            if (!small) assertTrue(on + ": an icon at " + icon, icon.left == p.picture.right() || icon.top == p.shuffle.top);
            assertTrue(on + ": an icon of " + icon, icon.width >= 48 * dp - 1 && icon.height >= (p.form == MetroNowPlayingPlan.UPRIGHT ? 48 : 40) * dp - 1);
            touched.add(icon);
        }
        for (int i = p.stationRow ? 0 : 3; i < 6; i++) {
            if (!p.stations && p.oneRow && (i == 0 || i == 2)) continue;
            Box button = p.buttons[i];
            assertTrue(on + ": button " + i + " " + button, button.height >= 48 * dp - 1 && button.width >= Math.min(48, (width - 16) / 6f) * dp - 1);
            assertTrue(on + ": a circle of " + p.circles[i], p.circles[i] >= 38 * dp - 1 && p.circles[i] <= button.height + 1);
            touched.add(button);
        }
        assertEquals(on, 1.22 * p.circles[5], p.circles[4], 1.5);
        for (Box button : touched) {
            assertTrue(on + ": " + button + " is not on the page", button.left >= 0 && button.top >= 0 && button.right() <= p.width() && button.bottom() <= high);
            for (Box other : touched) {
                assertTrue(on + ": " + button + " covers " + other, button == other || !over(button, other, 1.5f));
            }
            assertTrue(on + ": " + button + " covers the picture", !over(button, p.picture, 1.5f));
            assertTrue(on + ": " + button + " covers the line " + p.line, !over(button, p.line, 1.5f));
            for (Box text : new Box[] {p.elapsed, p.recording, p.rest, p.position}) {
                assertTrue(on + ": " + button + " covers the numbers " + text, !over(button, text, 2 * dp));
            }
        }
        // three columns: the buttons of one stand right below each other, as far from each other as from the next
        if (!p.oneRow && p.stationRow) {
            for (int i = 0; i < 3; i++) assertEquals(on, middle(p.buttons[i]), middle(p.buttons[i + 3]), 1.5);
        }
        assertEquals(on, middle(p.buttons[4]) - middle(p.buttons[3]), middle(p.buttons[5]) - middle(p.buttons[4]), 2);
        // the numbers do not meet, and there is a line
        Box[] numbers = {p.elapsed, p.recording, p.rest, p.position};
        for (Box number : numbers) {
            for (Box other : numbers) assertTrue(on + ": the numbers " + number + ", " + other, number == other || !over(number, other, 1));
            assertTrue(on + ": " + number + " covers the picture", !over(number, p.picture, 2));
            assertTrue(on + ": " + number + " is not on the page", number.width == 0 || number.left >= 0 && number.right() <= p.width() && number.bottom() <= high);
        }
        assertTrue(on + ": a line of " + p.line, p.line.width - 2 * MetroNowPlayingPlan.LINE_ENDS * dp >= 46 * dp && p.line.height >= 24 * dp - 1);
        // the name and LIVE
        assertTrue(on + ": the name " + p.name, p.name.width > 40 * dp && p.nameSize >= 16 * dp);
        assertTrue(on + ": LIVE covers the name", !over(p.name, p.live, 1));
        assertTrue(on + ": the name " + p.name + " covers the picture " + p.picture, !over(p.name, p.picture, 2 * dp));
        assertTrue(on + ": the line below the name covers the picture", !over(p.by, p.picture, 2 * dp));
        Box numbersRow = p.elapsed;
        assertTrue(on + ": the name " + p.name + " covers the time " + numbersRow, !over(p.name, numbersRow, 4 * dp));
        assertTrue(on + ": the line below the name covers the time", !over(p.by, numbersRow, 2 * dp));
        if (small) return;
        assertTrue(on + ": the picture is not on the page", p.picture.top >= 0 && p.picture.bottom() <= high && p.picture.right() <= p.width());
        assertTrue(on + ": a picture of " + p.picture.width / dp, p.picture.width >= 60 * dp);
    }

    private static float middle(Box box) {
        return box.left + box.width / 2f;
    }
}
