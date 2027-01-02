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

import java.text.BreakIterator;

/**
 * Where everything stands on the "now playing" page of Metro: the name of the station and LIVE, the
 * picture with shuffle, repeat and the queue right beside it, the time with its line, and the six round
 * buttons. There is one page for every window, and for dark and light: it goes by the shape of the
 * window and by the room that is left for the page, never by a model, a density or a list of screens.
 *
 * What fills the room: first the letters and everything a finger has to hit (48 dp) get theirs, then the
 * picture grows until it meets them. The name is as large as the rest of the room allows.
 *
 * Nothing in here knows Android, so that the unit test can go through thousands of windows.
 * All sizes are pixels.
 */
public final class MetroNowPlayingPlan {
    /** One thing below the other: a window that is clearly higher than wide. */
    public static final int UPRIGHT = 0;
    /** The picture fills the height and everything else stands beside it. */
    public static final int BESIDE = 1;
    /**
     * Nearly square (an open foldable, half of a split screen): the buttons stand beside the picture, but
     * the name has the whole width above them. Else a strip above and below the picture would be empty.
     */
    public static final int SQUARE = 2;
    /** What is left of a small phone in a split screen: no picture. */
    public static final int NO_PICTURE = 3;

    /** Up to this width / height of the whole window one thing stands below the other. */
    public static final float UPRIGHT_UP_TO = 0.8f;

    /** The places in {@link #buttons} and {@link #circles}. */
    public static final int PREVIOUS_STATION = 0, RECORD = 1, NEXT_STATION = 2, PREVIOUS = 3, PLAY = 4, NEXT = 5;

    /** Play is that much larger than the others. */
    private static final float PLAY_IS_LARGER = 1.22f;
    /** A round button and the distance to the row below it. */
    private static final float CIRCLE_TO_ROW = 0.78f;
    /** The height of a capital letter, from the line it stands on. */
    private static final float CAPITAL = 0.72f;

    /** The name of the station. The page asks the text itself, the unit test makes it up. */
    public interface Name {
        /** So many sp with the size of the letters that is set for the phone. */
        float pixels(float sp);

        String text();

        /** How wide each character of it is where the letters are one pixel high. */
        float[] widths();

        /** Write this into that room, with letters of that size and in no more than so many lines. */
        void write(String text, float size, int room, int lines);

        int height();

        /** From its top to the line on which the letters of the first line stand. */
        int baseline();
    }

    public static final class Box {
        public int left;
        public int top;
        public int width;
        public int height;

        private void set(float x, float y, float w, float h) {
            left = Math.round(x);
            top = Math.round(y);
            width = Math.max(0, Math.round(w));
            height = Math.max(0, Math.round(h));
        }

        public int right() {
            return left + width;
        }

        public int bottom() {
            return top + height;
        }

        @Override
        public String toString() {
            return left + "," + top + " " + width + "x" + height;
        }
    }

    // ---- what the page says

    private final float mDp;

    /** LIVE; no width: what plays is no broadcast. */
    public int liveWidth, liveHeight, liveBaseline;
    /** The line below the name; 0: there is none. */
    public int byHeight;
    /** The numbers at the line, each 0 when it is not there: the time, REC, what is left of a file, "1 / 1". */
    public int elapsedWidth, recordingWidth, restWidth, positionWidth, numberHeight;
    /** Whether there is a row for the stations and the recording, and whether the stations can be switched. */
    public boolean stationRow = true, stations = true;

    // ---- where things stand

    public int form;
    /** Whether all six round buttons stand in one row. */
    public boolean oneRow;
    /** The size of the letters of the name. */
    public float nameSize;
    public final Box name = new Box(), by = new Box(), live = new Box(), picture = new Box();
    public final Box shuffle = new Box(), repeat = new Box(), queue = new Box();
    /** The line of the progress; there is {@link #LINE_ENDS} dp at each of its ends for the thumb. */
    public final Box line = new Box();
    public final Box elapsed = new Box(), recording = new Box(), rest = new Box(), position = new Box();
    /** What a finger hits. */
    public final Box[] buttons = {new Box(), new Box(), new Box(), new Box(), new Box(), new Box()};
    /** The round outlines in the middle of it. */
    public final int[] circles = new int[6];

    public static final int LINE_ENDS = 12;

    private static final int MARGIN = 16, ICON = 48, ICONS = 52, TOUCH = 48, REC = 10;
    /** The sign of a button begins that far inside of what a finger hits. */
    private static final int OVER = 8;
    /** The outline of a button is never smaller than this; then play can just be larger within its 48 dp. */
    private static final int SMALLEST = 38;
    /** Three icons, one below the other, in the lowest windows. */
    private static final int ICONS_LEAST = 120;

    private int mWidth, mHeight, mTop, mBottom;
    private Name mName;
    private float mNameVisible;     // from the top of its capitals to its end
    private float mNameAbove;       // what is empty above them
    private boolean mInline;        // the numbers stand at the ends of the line, not below it
    private boolean mThird;         // REC has a row of its own below the other numbers
    private int mRecording, mRest, mPosition; // the widths of these numbers, 0: there is no room for them
    private float mLineHeight;      // the line with its numbers

    public MetroNowPlayingPlan(float dp) {
        mDp = dp;
    }

    /**
     * @param width  of the page, and its height
     * @param window width / height of the whole window
     */
    public void arrange(int width, int height, float window, Name name) {
        mWidth = width;
        mHeight = height;
        mName = name;
        boolean low = height < dp(300);
        mTop = Math.round(dp(low ? 8 : 14));
        mBottom = Math.round(dp(low ? 5 : 10));
        if (window <= UPRIGHT_UP_TO) {
            if (upright(true)) {
                // the window is low for its width (the screen above a keyboard): two rows of buttons are crowded there,
                // and leave a small picture
                int two = picture.width;
                if (stationRow && circles[NEXT] < dp(42) && two < 0.77f * (width - dp(MARGIN + ICONS))
                        && !(upright(false) && picture.width >= 1.1f * two)) {
                    upright(true);
                }
            } else if (!upright(false)) {
                noPicture();
            }
            return;
        }
        // the larger picture, as long as it is not at the expense of the name; and no empty strip above and
        // below the picture where the name could be
        float beside = besidePicture(true), strip = mHeight - mTop - mBottom - beside;
        boolean first = strip < 0.7f * (1.05f * widestName() + dp(12))
                && beside * limit(pictureBesideName() / dp(40), 0.1f, 1) >= squarePicture();
        if (first ? beside(true) || square() : square() || beside(true)) return;
        if (beside(false) || upright(false)) return;
        noPicture();
    }

    public int width() {
        return mWidth;
    }

    public int height() {
        return mHeight;
    }

    private float dp(float dp) {
        return dp * mDp;
    }

    private static float limit(float value, float least, float most) {
        return Math.max(least, Math.min(most, value));
    }

    /** Letters that are set large for the whole phone need more room beside the picture. */
    private float letters() {
        return limit(mName.pixels(13) / dp(13), 1, 1.4f);
    }

    // ---- the name

    private float liveRoom() {
        return liveWidth > 0 ? liveWidth + dp(12) : 0;
    }

    /** What the letters may measure at most, for some of them to fit next to each other. */
    private float largest(float sp, float room, float letters) {
        return Math.min(mName.pixels(sp), Math.max(room / letters, dp(20)));
    }

    /**
     * Writes the name as large as it can be: in one line while that costs it little of its size, otherwise
     * in two. A name that is too long even so ends with dots.
     *
     * @param one    how high it may be in one line, and two: in two lines
     * @param rather how high two lines may be before the letters get smaller than is good to read
     * @param share  of its full size that one line is worth
     * @param gain   how much larger the letters have to be in two lines, where the second one is at the expense of the picture
     */
    private void write(float most, float room, float one, float two, float rather, float share, float gain) {
        String text = mName.text();
        float[] widths = mName.widths();
        int width = Math.round(room);
        float high = Math.max(one, two), least = Math.min(most, mName.pixels(20)), floor = Math.min(least, Math.max(0.75f * least, dp(18)));
        float size = Math.min(most, fits(width, widths, 0, text.length()));
        if (size >= share * most && asHighAs(text, 1, size, least, width, high) >= share * most) return;
        // in two lines, if that makes it larger
        int at = half(text, widths);
        String first = text.substring(0, at).trim(), lines = at > 0 ? first + "\n" + text.substring(at) : text;
        float half = at > 0 ? Math.min(most, Math.min(fits(width, widths, 0, first.length()), fits(width, widths, at, text.length()))) : 0;
        float large = asHighAs(lines, 2, half, floor, width, two);
        if (size >= least && gain * size >= large) {
            if (asHighAs(text, 1, size, least, width, high) > 0) return;
        }
        if (large > 0) {
            written(lines, large, width, 2);
            return;
        }
        if (asHighAs(lines, 2, half, floor, width, rather) > 0) return;
        // too long even so: as much of it as there is room for
        int full = lastWord(text, widths, width, least);
        written(full > 0 ? text.substring(0, full).trim() + "\n" + text.substring(full) : text, least, width, 2);
        if (mNameVisible <= Math.max(two, rather)) return;
        if (asHighAs(text, 1, Math.min(most, 1.3f * least), least, width, high) == 0) written(text, least, width, 1);
    }

    /** The size of the letters with which a part of the name is as wide as that. */
    private static float fits(int width, float[] widths, int from, int to) {
        float all = 0;
        for (int i = from; i < to; i++) all += widths[i];
        return 0.99f * width / Math.max(0.01f, all);
    }

    /**
     * Where the second line begins: both are as even as they can be, or the first is a little longer. Words
     * stay whole (Android would break Korean ones, too, and "Korean-American"), unless the longer line were
     * much longer for it.
     */
    private static int half(String text, float[] widths) {
        BreakIterator breaks = BreakIterator.getLineInstance();
        breaks.setText(text);
        float all = 0, before = 0, word = Float.MAX_VALUE, any = Float.MAX_VALUE;
        for (float width : widths) all += width;
        int atWord = 0, atAny = 0, from = 0;
        for (int i = breaks.next(); i != BreakIterator.DONE && i < text.length(); i = breaks.next()) {
            while (from < i) before += widths[from++];
            float longer = Math.max(before - (text.charAt(i - 1) == ' ' ? widths[i - 1] : 0), all - before);
            char end = text.charAt(i - 1);
            if (!Character.isLetterOrDigit(end) && end != '-' && longer <= 1.06f * word) {
                word = Math.min(word, longer);
                atWord = i;
            }
            if (longer < any) {
                any = longer;
                atAny = i;
            }
        }
        return atWord > 0 && word <= 1.6f * any ? atWord : atAny;
    }

    /** The end of the last whole word in the first line; 0: there is none. */
    private static int lastWord(String text, float[] widths, int width, float size) {
        int at = 0;
        for (int i = 1; i < text.length() && fits(width, widths, 0, i) >= size; i++) {
            if (text.charAt(i - 1) == ' ') at = i;
        }
        return at;
    }

    /** Writes it with the largest letters up to that size with which it is no higher than that. 0: it would take smaller ones. */
    private float asHighAs(String text, int lines, float size, float least, int width, float high) {
        while (size >= least && size > 0) {
            written(text, size, width, lines);
            if (mNameVisible <= high) return size;
            size = Math.min(size - dp(0.5f), size * high / mNameVisible);
        }
        return 0;
    }

    private void written(String text, float size, int width, int lines) {
        mName.write(text, size, width, lines);
        nameSize = size;
        mNameAbove = Math.max(0, mName.baseline() - CAPITAL * size);
        mNameVisible = mName.height() - mNameAbove;
    }

    /** @param y where the capitals of the name begin */
    private void placeName(float x, float y, float room) {
        name.set(x, y - mNameAbove, room - liveRoom(), mName.height());
        by.set(x, y + mNameVisible, room, byHeight);
        live.set(x + room - liveWidth, name.top + mName.baseline() - liveBaseline, liveWidth, liveHeight);
    }

    // ---- the time and its line

    /** @param low there is no height for numbers below the line: rather without some of them */
    private void measureLine(float room, boolean low) {
        mRest = restWidth;
        mPosition = positionWidth;
        mRecording = recordingWidth;
        mInline = true;
        mThird = false;
        float line = dp(8 + 14) + dp(low ? 48 : 96);
        if (elapsedRoom() + endRoom() + line > room) {
            if (low) mRest = 0;
            if (low && elapsedRoom() + endRoom() + line > room) mPosition = 0;
            mInline = elapsedRoom() + endRoom() + line <= room;
        }
        if (!mInline) {
            mRest = restWidth;
            mPosition = positionWidth;
            mThird = mRecording > 0 && elapsedRoom() + dp(12) + endRoom() > room;
            // very large letters in a small window: what is left of a file goes first, then "1 / 1"
            float time = mThird ? elapsedWidth : elapsedRoom();
            if (time + dp(12) + endRoom() > room) mRest = 0;
            if (time + dp(12) + endRoom() > room) mPosition = 0;
        }
        mLineHeight = mInline ? Math.max(dp(24), numberHeight) : dp(24) + numberHeight * (mThird ? 2 : 1);
    }

    /** The time and REC, and what is left of a file and "1 / 1". */
    private float elapsedRoom() {
        return Math.max(elapsedWidth, mInline ? dp(40) : 0) + (mRecording > 0 ? dp(REC) + mRecording : 0);
    }

    private float endRoom() {
        return mPosition + (mRest > 0 ? mRest + dp(12) : 0);
    }

    /**
     * @param y     the middle of it
     * @param above what is above and below it: a finger may be that far beside the line
     */
    private void placeLine(float x, float room, float y, float above, float below) {
        float right = x + room, bar = mInline ? y : y - mLineHeight / 2 + dp(12), numbers = mInline ? y - numberHeight / 2f : bar + dp(12);
        float start = mInline ? x + elapsedRoom() + dp(8) : x + dp(LINE_ENDS - 4), end = mInline ? right - endRoom() - dp(14) : right - dp(6);
        float high = limit(2 * Math.min(bar - above, below - bar), dp(24), dp(TOUCH));
        line.set(start - dp(LINE_ENDS), bar - high / 2, Math.max(0, end - start) + 2 * dp(LINE_ENDS), high);
        elapsed.set(x, numbers, elapsedWidth, numberHeight);
        float after = Math.max(elapsedWidth, mInline ? dp(40) : 0) + dp(REC);
        recording.set(mThird ? x : x + after, mThird ? numbers + numberHeight : numbers, Math.min(mRecording, room), numberHeight);
        position.set(right - mPosition, numbers, mPosition, numberHeight);
        rest.set(right - endRoom(), numbers, mRest, numberHeight);
    }

    // ---- the buttons

    private static final int[] FIRST = {PREVIOUS_STATION, RECORD, NEXT_STATION}, SECOND = {PREVIOUS, PLAY, NEXT},
            ALL = {PREVIOUS_STATION, RECORD, NEXT_STATION, PREVIOUS, PLAY, NEXT}, NO_STATIONS = {RECORD, PREVIOUS, PLAY, NEXT};

    private void placeRow(int[] row, float x, float room, float y, float circle) {
        for (int i = 0; i < row.length; i++) {
            int at = row[i];
            float middle = x + room * (2 * i + 1) / (2 * row.length), size = at == PLAY ? circle * PLAY_IS_LARGER : circle;
            float cell = Math.max(size, dp(TOUCH));
            circles[at] = Math.round(size);
            buttons[at].set(middle - Math.min(cell, room / row.length) / 2, y - cell / 2, Math.min(cell, room / row.length), cell);
        }
    }

    /**
     * The line with the time and the round buttons.
     *
     * @param top    where the room for them begins, and bottom: where it ends
     * @param above  the end of what is above the line
     * @param middle where the middle of the line, of the first and of the second row would best be, as a share of the room
     * @param circle the largest a button may be
     */
    private void placeControls(float x, float room, float top, float bottom, float above, float[] middle, float circle, boolean two) {
        float high = bottom - top, line, first, second;
        two &= stationRow;
        // six in a row may need some of the margins as well
        float wider = two || !stationRow ? 0 : limit((dp(6 * TOUCH) - room) / 2, 0, dp(MARGIN - 4));
        if (two) circle = Math.min(circle, CIRCLE_TO_ROW * (middle[2] - middle[1]) * high);
        // as large as they can be below the line
        while (circle > dp(SMALLEST) && rows(circle, two) > bottom - above - dp(6) - mLineHeight) circle -= dp(1);
        circle = Math.max(circle, dp(SMALLEST));
        float last = Math.max(circle * PLAY_IS_LARGER, dp(TOUCH)), begin = above + dp(6) + mLineHeight;
        if (two) {
            second = Math.min(top + middle[2] * high, bottom - last / 2);
            first = Math.max(Math.min(top + middle[1] * high, second - apart(circle)), begin + Math.max(dp(TOUCH), circle) / 2);
            second = Math.max(second, first + apart(circle));
            placeRow(FIRST, x, room, first, circle);
            placeRow(SECOND, x, room, second, circle);
            line = first - Math.max(dp(TOUCH), circle) / 2;
        } else {
            first = bottom - last / 2;
            if (!stationRow) first = Math.max(Math.min(first, top + middle[1] * high), begin + last / 2);
            if (stationRow && !stations) buttons[PREVIOUS_STATION].set(0, 0, 0, 0);
            if (stationRow && !stations) buttons[NEXT_STATION].set(0, 0, 0, 0);
            placeRow(!stationRow ? SECOND : stations ? ALL : NO_STATIONS, x - wider, room + 2 * wider, first, circle);
            line = first - last / 2;
        }
        line = Math.max(Math.min(top + middle[0] * high, line - dp(2) - mLineHeight / 2), above + dp(4) + mLineHeight / 2);
        // (the queue at the end of the picture comes a little below it)
        placeLine(x, room, line, form == UPRIGHT ? above + dp(OVER) : above, buttons[two ? RECORD : PLAY].top);
        oneRow = !two && stationRow;
    }

    /** From the middle of one row to that of the next. */
    private float apart(float circle) {
        return Math.max(dp(TOUCH), circle * (1 + PLAY_IS_LARGER) / 2 + dp(5));
    }

    /** The height of the round buttons. */
    private float rows(float circle, boolean two) {
        float last = Math.max(circle * PLAY_IS_LARGER, dp(TOUCH));
        return two ? last / 2 + apart(circle) + Math.max(circle, dp(TOUCH)) / 2 : last;
    }

    /** The least height of all that. */
    private float controls(boolean two) {
        return dp(6) + mLineHeight + rows(dp(SMALLEST), two && stationRow);
    }

    /**
     * Shuffle and repeat from the top of the picture, the queue at its bottom, right beside it. The signs are
     * smaller than what a finger hits, and it is the signs that stand in line with the edges.
     *
     * @param end how far down they may go where the picture is too low for the three of them
     */
    private void placeIcons(float end) {
        float top = Math.max(0, picture.top - dp(OVER)), bottom = Math.min(picture.bottom() + dp(OVER), end), x = picture.right();
        if (form == UPRIGHT && bottom - top < dp(3 * ICON - 12)) {
            placeIconsInRow(top, x); // (there is room beside such a small picture)
            return;
        }
        bottom = Math.max(bottom, Math.min(end, top + dp(3 * ICON)));
        if (form == UPRIGHT) top = Math.min(top, bottom - dp(3 * ICON)); // (a few dots higher when the line is very near)
        float high = Math.min(dp(ICON), (bottom - top) / 3);
        shuffle.set(x, top, dp(ICON), high);
        repeat.set(x, top + high, dp(ICON), high);
        queue.set(x, bottom - high, dp(ICON), high);
    }

    private void placeIconsInRow(float top, float x) {
        shuffle.set(x, top, dp(ICON), dp(ICON));
        repeat.set(x + dp(ICON), top, dp(ICON), dp(ICON));
        queue.set(x + dp(2 * ICON), top, dp(ICON), dp(ICON));
    }

    // ---- one thing below the other

    private boolean upright(boolean two) {
        float room = mWidth - dp(2 * MARGIN), nameRoom = room - liveRoom(), gap = dp(8);
        measureLine(room, false);
        two &= stationRow;
        float end = Math.min(mBottom, dp(two ? 5 : 8)), packed = controls(two) + end;
        // (the smallest buttons would be lost on a large screen, and three alone below a large picture even more)
        float fair = packed - rows(dp(SMALLEST), two)
                + rows(stationRow ? limit(0.085f * mWidth, dp(SMALLEST), dp(52)) : limit(0.1f * mWidth, dp(46), dp(64)), two);
        float usual = Math.max(fair, two ? Math.max(Math.max(dp(172), Math.min(0.34f * mWidth, dp(190))), 0.23f * mHeight)
                : stationRow ? Math.max(dp(104), 0.16f * mHeight) : Math.max(dp(132), 0.18f * mHeight));
        float widest = mWidth - dp(MARGIN + ICONS), free = mHeight - mTop - gap - byHeight, least = dp(two ? 3 * ICON - 2 * OVER : 64);
        float most = largest(limit(40 + 0.039f * (mWidth / mDp - 400), 40, 64), nameRoom, 4.2f);
        most = Math.max(Math.min(most, free - packed - dp(two ? 140 : 80)), Math.min(most, dp(24)));
        // in one line whatever it costs, in two if the picture loses no more than a tenth
        float usually = 0.9f * (stationRow ? picture(free - 1.05f * most, widest, usual, fair) : Math.min(widest, free - 1.05f * most - usual));
        float needs = usually + (usually > WIDE * widest ? usual : fair);
        // (a name that is long and letters that are set large: then a third of it)
        float third = Math.max(least, 0.67f * usually / 0.9f);
        write(most, nameRoom, free - packed - least, free - needs, free - packed - third, 0.72f, 1.2f);
        float size = picture(free - mNameVisible, widest, usual, fair);
        if (size < least) size = Math.min(least, free - mNameVisible - packed);
        if (size < least) return false;
        form = UPRIGHT;
        placeName(dp(MARGIN), mTop, room);
        float top = mTop + mNameVisible + byHeight + gap, spare = mHeight - top - size - usual;
        top += limit(0.12f * spare, 0, dp(14));
        picture.set(dp(MARGIN), top, size, size);
        float high = mHeight - picture.bottom();
        placeControls(dp(MARGIN), room, picture.bottom(), mHeight - end, picture.bottom(), two ? ROWS_BELOW : ROW_BELOW,
                two ? Math.min(0.16f * mWidth, dp(96)) : oneRowCircle(room, (stationRow ? 0.5f : 0.45f) * high, 0.17f), two);
        placeIcons(Math.min(line.top, elapsed.top));
        return true;
    }

    private static final float[] ROWS_BELOW = {0.175f, 0.493f, 0.822f}, ROW_BELOW = {0.25f, 0.7f, 0.7f};

    private static final float WIDE = 0.75f;

    /**
     * What is left of the height for the picture. It may take some of the room the buttons would like: to be
     * as wide as the window after all, or not to be much smaller than that.
     */
    private static float picture(float high, float widest, float usual, float packed) {
        float size = Math.min(widest, high - usual);
        if (size > 0.92f * widest) size = Math.max(size, Math.min(widest, high - packed));
        return Math.max(size, Math.min(WIDE * widest, high - packed));
    }

    /** @param share of the room, for three buttons; six are smaller */
    private float oneRowCircle(float room, float high, float share) {
        return limit(Math.min(stationRow ? 0.1f * room : share * room, high), dp(SMALLEST), dp(stationRow ? 56 : 96));
    }

    // ---- everything beside the picture

    private float besideRoom(boolean two) {
        if (!two && stationRow) return dp(6 * TOUCH);
        float least = limit(0.36f * mWidth, dp(3 * TOUCH), dp(250)) * letters();
        return Math.min(least, Math.max(dp(3 * TOUCH), mWidth - dp(MARGIN + ICONS + MARGIN + 100)));
    }

    private float besidePicture(boolean two) {
        return Math.min(mHeight - mTop - mBottom, mWidth - dp(MARGIN + ICONS + MARGIN) - besideRoom(two));
    }

    /** About how large a name of two words can be beside the picture. */
    private float pictureBesideName() {
        return (mWidth - dp(MARGIN + ICONS + MARGIN) - besidePicture(true) - liveRoom()) / 5.3f;
    }

    private static final float[] ROWS_BESIDE = {0.381f, 0.62f, 0.866f}, ROW_BESIDE = {0.5f, 0.8f, 0.8f};

    private boolean beside(boolean two) {
        two &= stationRow;
        float size = besidePicture(two), high = mHeight - mTop - mBottom;
        if (size < dp(72) || mHeight < dp(ICONS_LEAST)) return false;
        float x = dp(MARGIN + ICONS) + Math.round(size), room = mWidth - dp(MARGIN) - x, nameRoom = room - liveRoom();
        float most = largest(limit(40 + 0.061f * (size / mDp - 216), 40, 80), nameRoom, 3.6f);
        measureLine(room, false);
        float least = Math.min(most, mName.pixels(two ? 28 : 20));
        if (least + controls(two) > high && !mInline) measureLine(room, true);
        if (least + controls(two) > high) return false;
        // the panel ends with the picture, unless what is in it needs more
        float panel = Math.max(size, Math.min(high, least + byHeight + controls(two) + dp(8))), latest = panel - controls(two);
        float[] middle = two ? ROWS_BESIDE : ROW_BESIDE;
        int line = byHeight;
        if (least + byHeight > latest) byHeight = 0;
        float usual = middle[0] * panel - mLineHeight / 2 - dp(8);
        write(most, nameRoom, latest - byHeight, Math.min(latest, usual + 0.3f * Math.max(0, latest - usual)) - byHeight, latest - byHeight,
                two && panel > dp(260) ? 0.92f : 0.72f, 1);
        if (mNameVisible + byHeight > latest + dp(1)) {
            byHeight = line;
            return false;
        }
        form = BESIDE;
        float top = mTop + (high - panel) / 2;
        picture.set(dp(MARGIN), top, size, size);
        placeIcons(mHeight);
        placeName(x, top, room);
        float circle = two ? Math.min(0.225f * room, dp(104)) : oneRowCircle(room, 0.3f * panel, 0.225f);
        placeControls(x, room, top, top + panel, top + mNameVisible + byHeight, middle, circle, two);
        return true;
    }

    // ---- the name above, the buttons beside the picture

    private static final float[] ROWS_SQUARE = {0.33f, 0.6f, 0.865f};

    private float widestName() {
        return largest(limit(0.085f * mWidth / mDp, 40, 64), mWidth - dp(2 * MARGIN) - liveRoom(), 4.2f);
    }

    private float squareRoom() {
        float least = limit(0.33f * mWidth, dp(3 * TOUCH), dp(250)) * letters();
        return Math.min(least, Math.max(dp(3 * TOUCH), mWidth - dp(MARGIN + ICONS + MARGIN + 100)));
    }

    private float squarePicture() {
        return squarePicture(1.05f * widestName());
    }

    private float squarePicture(float name) {
        return Math.min(mHeight - mTop - name - byHeight - dp(12) - mBottom, mWidth - dp(MARGIN + ICONS + MARGIN) - squareRoom());
    }

    private boolean square() {
        float most = widestName(), all = mWidth - dp(2 * MARGIN), nameRoom = all - liveRoom();
        float size = squarePicture(1.05f * most);
        if (size < dp(72)) return false;
        measureLine(mWidth - dp(MARGIN + ICONS + MARGIN) - size, false);
        // the height of the picture, or of the buttons beside it where they need more
        float free = mHeight - mTop - byHeight - dp(12) - mBottom, needs = Math.max(0.95f * size, controls(true));
        float least = Math.min(most, mName.pixels(28));
        if (free - needs < least) return false;
        write(most, nameRoom, free - needs, free - needs, free - needs, 0.72f, 1);
        if (mNameVisible > free - needs + dp(1)) return false;
        size = Math.min(size, free - mNameVisible);
        float room = mWidth - dp(MARGIN + ICONS + MARGIN) - Math.round(size), x = dp(MARGIN + ICONS) + Math.round(size);
        measureLine(room, false);
        // (three icons one below the other need some height as well)
        float panel = Math.max(Math.max(size, controls(true) - dp(6)), dp(ICONS_LEAST - OVER) - mBottom), spare = free - mNameVisible - panel;
        if (spare < 0) return false;
        form = SQUARE;
        placeName(dp(MARGIN), mTop + spare / 4, all);
        float top = mTop + spare / 2 + mNameVisible + byHeight + dp(12);
        picture.set(dp(MARGIN), top, size, size);
        placeIcons(mHeight);
        // (on the small screen of a phone with a keyboard the buttons are a little larger for the room they have)
        float circle = Math.max(Math.min(0.225f * room, dp(104)), Math.min(0.26f * room, dp(46)));
        placeControls(x, room, top, top + panel, top - dp(6), ROWS_SQUARE, circle, true);
        return true;
    }

    // ---- next to nothing

    private void noPicture() {
        form = NO_PICTURE;
        float x = dp(MARGIN), all = mWidth - dp(2 * MARGIN), icons = dp(3 * ICON - 8), room = all - icons, nameRoom = room - liveRoom() - dp(4);
        boolean two = stationRow && mWidth < dp(6 * 46 + 16);
        byHeight = 0;
        measureLine(all, false);
        if (dp(ICON) + controls(two) > mHeight) measureLine(all, true);
        float most = largest(28, Math.max(nameRoom, dp(48)), 3.6f);
        write(most, Math.max(nameRoom, dp(48)), dp(ICON), dp(ICON), dp(ICON), 0.72f, 1);
        picture.set(x, 0, 0, 0);
        float row = Math.max(dp(ICON), mNameVisible), top = Math.max(0, Math.min(mTop, (mHeight - row - controls(two)) / 3));
        placeName(x, top + (row - mNameVisible) / 2, room - dp(4));
        placeIconsInRow(top + (row - dp(ICON)) / 2, x + all - icons);
        placeControls(x, all, top + row, Math.max(mHeight - dp(3), top + row + controls(two)), top + row,
                two ? ROWS_BELOW : ROW_BELOW, two ? Math.min(0.16f * mWidth, dp(64)) : oneRowCircle(mWidth - x, dp(56), 0.17f), two);
    }
}
