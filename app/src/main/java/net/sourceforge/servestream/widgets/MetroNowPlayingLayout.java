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

package net.sourceforge.servestream.widgets;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.utils.MetroNowPlayingPlan;
import net.sourceforge.servestream.utils.MetroNowPlayingPlan.Box;

import java.util.Arrays;

/**
 * The "now playing" page of Metro, and its player below the title. Puts their parts where
 * {@link MetroNowPlayingPlan} says, in every window and in both colours; what they say and do is the business
 * of MetroNowPlayingFragment and of MediaPlayerActivity.
 */
public final class MetroNowPlayingLayout extends ViewGroup {
    /** How much of a round button its sign takes. */
    private static final float[] SIGNS = {0.42f, 0.54f, 0.42f, 0.52f, 0.6f, 0.52f};

    private static final int[] BUTTONS = {R.id.prev_station_button, R.id.record_button, R.id.next_station_button,
            R.id.metro_np_prev, R.id.metro_np_play, R.id.metro_np_next};

    /** The same in the player, which has the names of the other looks for its parts. */
    private static final int[] IN_PLAYER = {R.id.prev_station_button, R.id.record_button, R.id.next_station_button,
            R.id.previous_button, R.id.play_pause_button, R.id.next_button};

    /** The letters of the name are measured at this size. */
    private static final float MEASURED = 200;

    private final MetroNowPlayingPlan mPlan;
    private final ImageButton[] mButtons = new ImageButton[BUTTONS.length];
    private final int[] mOutlines = new int[BUTTONS.length]; // how far inside of the button its outline is, and a bit for "it has one"
    private String mSaid = ""; // the name of the station
    private TextView mName;
    private TextView mBy;
    private TextView mLive;
    private TextView mElapsed;
    private TextView mRecording;
    private TextView mRest;
    private TextView mPosition;
    private View mPicture; // in the player one can swipe from one to the next
    private View mShuffle;
    private View mRepeat;
    private View mQueue;
    private View mLine;
    private boolean mNoPicture; // the sign of a radio stands for it
    private Object[] mAsked;    // what the places of the last time were worked out from

    public MetroNowPlayingLayout(Context context, AttributeSet attributes) {
        super(context, attributes);
        mPlan = new MetroNowPlayingPlan(getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        mName = part(R.id.metro_np_title, R.id.trackname);
        mBy = part(R.id.metro_np_by, R.id.artist_and_album);
        mLive = findViewById(R.id.metro_np_live);
        mElapsed = part(R.id.metro_np_elapsed, R.id.position_text);
        mRecording = findViewById(R.id.record_label);
        mRest = part(R.id.metro_np_remaining, R.id.duration_text);
        mPosition = part(R.id.metro_np_queue_pos, R.id.track_number_text);
        mPicture = part(R.id.metro_np_art, R.id.pager);
        mShuffle = part(R.id.metro_np_shuffle, R.id.shuffle_button);
        mRepeat = part(R.id.metro_np_repeat, R.id.repeat_button);
        mQueue = part(R.id.metro_np_queue, R.id.metro_queue_button);
        mLine = part(R.id.metro_np_seek, R.id.seek_bar);
        for (int i = 0; i < BUTTONS.length; i++) {
            mButtons[i] = part(BUTTONS[i], IN_PLAYER[i]);
        }
        // letters may begin between two dots of the screen: then a name is as wide as its letters are high, in every size
        mName.setPaintFlags(mName.getPaintFlags() | Paint.SUBPIXEL_TEXT_FLAG);
    }

    private <T extends View> T part(int onPage, int inPlayer) {
        T part = findViewById(onPage);
        if (part == null) part = findViewById(inPlayer);
        return part;
    }

    /** The name of the station, or what else plays. How large it is and where its lines end is up to the page. */
    public void setName(String name) {
        if (name.equals(mSaid)) return;
        mSaid = name;
        mName.setTypeface(Typeface.create(hasLightLetters(name) ? "sans-serif-light" : "sans-serif", Typeface.NORMAL));
        mName.setText(name);
        requestLayout();
    }

    /**
     * The large letters of Metro are light ones. Many phones have none for Korean, Japanese and others, and
     * in such a name the light Latin letters would stand next to bold ones.
     */
    private static boolean hasLightLetters(String name) {
        for (int i = 0; i < name.length(); i += Character.charCount(name.codePointAt(i))) {
            int letter = name.codePointAt(i);
            if (letter > 0x2FF && Character.isLetter(letter)) {
                String one = new String(Character.toChars(letter));
                return !drawn(one, "sans-serif-light").sameAs(drawn(one, "sans-serif"));
            }
        }
        return true;
    }

    private static Bitmap drawn(String letter, String font) {
        Bitmap b = Bitmap.createBitmap(36, 44, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Typeface.create(font, Typeface.NORMAL));
        p.setTextSize(30);
        new Canvas(b).drawText(letter, 2, 32, p);
        return b;
    }

    /** The picture of the station, whole; null: the sign of a radio instead. (The pages of the player have their own.) */
    public void setPicture(Bitmap picture) {
        mNoPicture = picture == null;
        ImageView place = (ImageView) mPicture;
        if (picture != null) {
            place.clearColorFilter();
            place.setImageBitmap(picture);
        } else {
            place.setColorFilter(mElapsed.getCurrentTextColor());
            place.setImageResource(R.drawable.ic_m3_radio);
        }
        requestLayout();
    }

    /** How the parts stand now, for the tests. */
    public MetroNowPlayingPlan getPlan() {
        return mPlan;
    }

    // ---- sizes

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), height = MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(width, height);
        arrange(width, height);
        set(mName, mPlan.name);
        set(mBy, mPlan.by);
        set(mLive, mPlan.live);
        set(mElapsed, mPlan.elapsed);
        set(mRecording, mPlan.recording);
        set(mRest, mPlan.rest);
        set(mPosition, mPlan.position);
        set(mLine, mPlan.line);
        set(mShuffle, mPlan.shuffle);
        set(mRepeat, mPlan.repeat);
        set(mQueue, mPlan.queue);
        int around = mNoPicture ? mPlan.picture.width / 4 : 0;
        if (mPicture.getPaddingLeft() != around) {
            mPicture.setPadding(around, around, around, around);
        }
        set(mPicture, mPlan.picture);
        for (int i = 0; i < mButtons.length; i++) {
            if (mButtons[i].getVisibility() != GONE) {
                outline(i);
                set(mButtons[i], mPlan.buttons[i]);
            }
        }
    }

    private static void set(View part, Box box) {
        if (part.getVisibility() != GONE) {
            part.measure(MeasureSpec.makeMeasureSpec(box.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(box.height, MeasureSpec.EXACTLY));
        }
    }

    /** The round outline, in the middle of what a finger hits, and the sign in it. */
    private void outline(int i) {
        Box box = mPlan.buttons[i];
        int circle = mPlan.circles[i], across = Math.max(0, (box.width - circle) / 2), down = Math.max(0, (box.height - circle) / 2);
        int is = 1 << 30 | across << 15 | down;
        ImageButton button = mButtons[i];
        if (mOutlines[i] != is) {
            mOutlines[i] = is;
            button.setBackground(new InsetDrawable(ContextCompat.getDrawable(getContext(), R.drawable.metro_circle_outline), across, down, across, down));
        }
        int sign = Math.round(circle * SIGNS[i]);
        across = (box.width - sign) / 2;
        down = (box.height - sign) / 2;
        if (button.getPaddingLeft() != across || button.getPaddingTop() != down) {
            button.setPadding(across, down, across, down);
        }
    }

    private void arrange(int width, int height) {
        mPlan.liveWidth = ask(mLive);
        mPlan.liveHeight = mLive.getMeasuredHeight();
        mPlan.liveBaseline = mLive.getBaseline();
        mPlan.byHeight = ask(mBy) > 0 ? mBy.getMeasuredHeight() : 0;
        mPlan.elapsedWidth = digits(mElapsed);
        mPlan.recordingWidth = digits(mRecording);
        mPlan.restWidth = digits(mRest);
        mPlan.positionWidth = digits(mPosition);
        ask(mElapsed);
        mPlan.numberHeight = mElapsed.getMeasuredHeight();
        mPlan.stationRow = false;
        for (int i = MetroNowPlayingPlan.PREVIOUS_STATION; i <= MetroNowPlayingPlan.NEXT_STATION; i++) {
            mPlan.stationRow |= mButtons[i].getVisibility() != GONE;
        }
        // (none of them is there until the player has said what there is for them to do)
        mPlan.stations = mButtons[MetroNowPlayingPlan.PREVIOUS_STATION].getVisibility() == VISIBLE
                || mButtons[MetroNowPlayingPlan.RECORD].getVisibility() != VISIBLE;
        float window = window();
        // (the clock counts, and every second the page is asked for its size again)
        Object[] asked = {width, height, window, mSaid, mPlan.liveWidth, mPlan.byHeight, mPlan.elapsedWidth, mPlan.recordingWidth,
                mPlan.restWidth, mPlan.positionWidth, mPlan.numberHeight, mPlan.stationRow, mPlan.stations};
        if (!Arrays.equals(asked, mAsked)) {
            mPlan.arrange(width, height, window, mWriter);
            mAsked = asked;
        }
    }

    /** @return the width it needs; 0 when it is not there or says nothing */
    private static int ask(TextView text) {
        if (text.getVisibility() == GONE) return 0;
        int any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        text.measure(any, any);
        return text.length() == 0 ? 0 : text.getMeasuredWidth();
    }

    /** The same for a number that counts: as if all its digits were of the widest, so that nothing moves while it counts. */
    private static int digits(TextView number) {
        if (number.getVisibility() == GONE || number.length() == 0) return 0;
        float widest = 0;
        for (char digit = '0'; digit <= '9'; digit++) {
            widest = Math.max(widest, number.getPaint().measureText(String.valueOf(digit)));
        }
        StringBuilder others = new StringBuilder();
        int digits = 0;
        for (int i = 0; i < number.length(); i++) {
            char c = number.getText().charAt(i);
            if (Character.isDigit(c)) digits++; else others.append(c);
        }
        return (int) Math.ceil(digits * widest + number.getPaint().measureText(others.toString())) + 1;
    }

    /** Width / height of the whole window, with the bars of the system. */
    private float window() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowManager windows = (WindowManager) getContext().getSystemService(Context.WINDOW_SERVICE);
            Rect bounds = windows.getCurrentWindowMetrics().getBounds();
            if (!bounds.isEmpty()) return (float) bounds.width() / bounds.height();
        }
        Configuration is = getResources().getConfiguration();
        return is.screenWidthDp / (is.screenHeightDp + 48f); // (they are not in there before Android 15)
    }

    private final MetroNowPlayingPlan.Name mWriter = new MetroNowPlayingPlan.Name() {
        @Override
        public float pixels(float sp) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, getResources().getDisplayMetrics());
        }

        @Override
        public String text() {
            return mSaid;
        }

        @Override
        public float[] widths() {
            // (with the letters as large as they happened to be, the same name came out a little larger or smaller)
            Paint large = new Paint(mName.getPaint());
            large.setTextSize(MEASURED);
            float[] widths = new float[mSaid.length()];
            large.getTextWidths(mSaid, widths);
            for (int i = 0; i < widths.length; i++) widths[i] /= MEASURED;
            return widths;
        }

        @Override
        public void write(String text, float size, int room, int lines) {
            if (!text.contentEquals(mName.getText())) mName.setText(text);
            mName.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
            if (mName.getMaxLines() != lines) mName.setMaxLines(lines);
            mName.measure(MeasureSpec.makeMeasureSpec(Math.max(0, room), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        }

        @Override
        public int height() {
            return mName.getMeasuredHeight();
        }

        @Override
        public int baseline() {
            return mName.getBaseline();
        }
    };

    // ---- places

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        place(mName, mPlan.name);
        place(mBy, mPlan.by);
        place(mLive, mPlan.live);
        place(mElapsed, mPlan.elapsed);
        place(mRecording, mPlan.recording);
        place(mRest, mPlan.rest);
        place(mPosition, mPlan.position);
        place(mLine, mPlan.line);
        place(mPicture, mPlan.picture);
        place(mShuffle, mPlan.shuffle);
        place(mRepeat, mPlan.repeat);
        place(mQueue, mPlan.queue);
        for (int i = 0; i < mButtons.length; i++) {
            place(mButtons[i], mPlan.buttons[i]);
        }
    }

    private void place(View part, Box box) {
        if (part.getVisibility() == GONE) return;
        int left = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? getWidth() - box.right() : box.left;
        part.layout(left, box.top, left + box.width, box.top + box.height);
    }

    @Override
    public boolean shouldDelayChildPressedState() {
        return false; // nothing scrolls here
    }
}
