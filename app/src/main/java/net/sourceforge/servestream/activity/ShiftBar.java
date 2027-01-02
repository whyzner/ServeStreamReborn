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

package net.sourceforge.servestream.activity;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.os.RemoteException;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.TouchDelegate;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.SeekBar;
import android.widget.TextView;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.service.IMediaPlaybackService;
import net.sourceforge.servestream.utils.AppearanceSettings;
import net.sourceforge.servestream.utils.MusicUtils;

/**
 * The seek bar of a player while it plays a broadcast that is kept (time shift). The right end is
 * what is on the air now, the left end the oldest that is still there. The text at the left says
 * how far behind the listener is. LIVE at the right is lit while he hears the broadcast as it
 * comes, and brings him back to it when it is not.
 *
 * The player and the now playing page of Metro share it. For everything else that plays they draw
 * the bar as they always did. Only Metro shows a broadcast like this even when it is not kept, with
 * a bar that cannot be moved: see showLive().
 *
 * In the player LIVE takes the place of the length of a file, at the end of the bar. The page has a place
 * for LIVE alone, next to the name of the station: there it is gone while a file plays.
 */
public final class ShiftBar implements View.OnClickListener, View.OnLayoutChangeListener, View.OnTouchListener {
    /** The phone and the network make up for that much, which nobody hears. */
    static final long LIVE_WITHIN = 3000;

    /** The bar can be used when there is that much to go back to. */
    private static final long WORTH_IT = 5000;

    private final SeekBar mBar;
    private final TextView mLeft;
    private final TextView mRight;
    private final int mAccent;
    private final int mGrey;
    private final boolean mMetro = AppearanceSettings.isMetro();
    private final boolean mOwnPlace; // the text at the right is there for LIVE and nothing else
    private boolean mFixed; // Metro: the bar stays where it is

    private IMediaPlaybackService mService;
    private boolean mActive;
    private boolean mDressed; // LIVE stands where the length or the rest of a file would be
    private boolean mTouching;
    private boolean mLit;
    private long mLimit;
    private long mTarget = -1; // where a finger or a button that is held has gone, in ms behind; -1: nowhere
    private long mScanFrom;

    // how LIVE looked when it was the length or the rest of a file
    private ColorStateList mColour;
    private Typeface mFace;

    private Rect mRoom;             // around LIVE, where a finger counts as well
    private TouchDelegate mAround;

    public ShiftBar(SeekBar bar, TextView left, TextView right) {
        this(bar, left, right, false);
    }

    /** @param ownPlace the third text is LIVE, wherever it stands, and says nothing else */
    public ShiftBar(SeekBar bar, TextView left, TextView right, boolean ownPlace) {
        mOwnPlace = ownPlace;
        mBar = bar;
        mLeft = left;
        mRight = right;
        TypedValue v = new TypedValue();
        Context context = bar.getContext();
        context.getTheme().resolveAttribute(androidx.appcompat.R.attr.colorPrimary, v, true);
        mAccent = v.resourceId != 0 ? androidx.core.content.ContextCompat.getColor(context, v.resourceId) : v.data;
        mRight.addOnLayoutChangeListener(this);
        if (mBar.getParent() instanceof View) {
            ((View) mBar.getParent()).addOnLayoutChangeListener(this);
        }
        context.getTheme().resolveAttribute(com.google.android.material.R.attr.colorOnSurfaceVariant, v, true);
        mGrey = v.resourceId != 0 ? androidx.core.content.ContextCompat.getColor(context, v.resourceId) : v.data;
    }

    /**
     * Whether there is somewhere to go. In the other looks a bar that cannot be moved is switched off,
     * and Android draws an empty line then. In Metro the line stays full up to LIVE; only its thumb is
     * grey (on the page it always is), and it does not follow a finger, a key or a screen reader.
     */
    private void setMovable(boolean movable) {
        if (!mMetro) {
            mBar.setEnabled(movable);
            return;
        }
        if (mFixed == movable) {
            mFixed = !movable;
            if (!mOwnPlace) mBar.setThumbTintList(ColorStateList.valueOf(mFixed ? mGrey : mAccent));
            mBar.setOnTouchListener(mFixed ? this : null);
            mBar.setFocusable(movable);
            mBar.setAccessibilityDelegate(mFixed ? FIXED : null);
        }
        mBar.setEnabled(true);
    }

    @Override
    public boolean onTouch(View v, MotionEvent event) {
        return true;
    }

    private static final View.AccessibilityDelegate FIXED = new View.AccessibilityDelegate() {
        @Override
        public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setEnabled(false);
            info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            if (Build.VERSION.SDK_INT >= 24) {
                info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
            }
        }
    };

    /** Whether what plays comes from the network and has no length. */
    public static boolean isBroadcast(IMediaPlaybackService service) {
        try {
            String uri = service == null ? null : service.getMediaUri();
            return uri != null && uri.contains("://") && !uri.startsWith("file:") && !uri.startsWith("content:")
                    && service.duration() <= 0;
        } catch (RemoteException e) {
            return false;
        }
    }

    /** Whether the bar shows a broadcast that is kept. */
    public boolean isActive() {
        return mActive;
    }

    /** Draws the bar. False when what plays is not kept: then it is the screen's own to draw. */
    public boolean refresh(IMediaPlaybackService service) {
        mService = service;
        boolean active = false;
        long behind = 0;
        long position = 0;
        try {
            if (service != null && service.canShift()) {
                active = true;
                behind = service.shiftBehind();
                mLimit = service.shiftLimit();
                position = service.position();
            }
        } catch (RemoteException e) {
            active = false;
        }
        if (active != mActive) {
            mActive = active;
            dress(active);
        }
        if (!active) {
            mTarget = -1;
            mTouching = false;
            return false;
        }
        if (mTarget >= 0) {
            behind = mTarget;
        }
        say(behind, position);
        setMovable(mLimit >= WORTH_IT);
        if (!mTouching) {
            int most = mBar.getMax();
            mBar.setProgress(behind < LIVE_WITHIN || mLimit <= 0 ? most
                    : (int) Math.max(0, most * (mLimit - behind) / mLimit));
        }
        return true;
    }

    /** A broadcast that is not kept: it looks the same, but there is nowhere to go. */
    public void showLive(long position) {
        if (mActive) {
            return;
        }
        dress(true);
        say(0, position);
        setMovable(false);
        mBar.setProgress(mBar.getMax());
    }

    /** No broadcast: the bar and the text at the right are the screen's own again. */
    public void showFile() {
        if (!mActive) {
            dress(false);
            if (mFixed) {
                setMovable(true);
            }
        }
    }

    private void say(long behind, long position) {
        boolean live = behind < LIVE_WITHIN;
        Context context = mBar.getContext();
        String time = live ? MusicUtils.makeTimeString(context, Math.max(0, position) / 1000)
                : "-" + MusicUtils.makeTimeString(context, behind / 1000);
        if (!time.contentEquals(mLeft.getText())) { // (every text is measured and laid out again)
            mLeft.setText(time);
        }
        if (live != mLit) {
            mLit = live;
            light();
        }
    }

    private void light() {
        boolean badge = mLit && net.sourceforge.servestream.utils.Eink.isOn();
        if (badge) {
            // black on white it would look the same as a LIVE that is off
            int dp = Math.round(mRight.getResources().getDisplayMetrics().density);
            mRight.setBackgroundResource(R.drawable.eink_badge);
            mRight.setPadding(6 * dp, 0, 6 * dp, 0);
        } else if (net.sourceforge.servestream.utils.Eink.isOn()) {
            mRight.setBackground(null);
        }
        if (mLit) {
            mRight.setTextColor(badge ? 0xFFFFFFFF : mAccent);
            mRight.setContentDescription(null);
        } else {
            mRight.setTextColor(mColour);
            mRight.setContentDescription(mRight.getContext().getString(R.string.shift_back_to_live));
        }
    }

    /** LIVE takes the place of the text at the right, or gives it back. One can tap it while there is a way back to it. */
    private void dress(boolean live) {
        if (live != mDressed) {
            mDressed = live;
            if (live) {
                mColour = mRight.getTextColors();
                mFace = mRight.getTypeface();
                mRight.setText(R.string.metro_live);
                if (mOwnPlace) {
                    mRight.setVisibility(View.VISIBLE);
                } else {
                    mRight.setTypeface(mFace, Typeface.BOLD);
                }
                mLit = true;
                light();
            } else if (mOwnPlace) {
                mRight.setVisibility(View.GONE);
                mRight.setContentDescription(null);
                mRight.setTextColor(mColour);
            } else {
                if (net.sourceforge.servestream.utils.Eink.isOn()) {
                    mRight.setBackground(null);
                    mRight.setPadding(0, 0, 0, 0);
                }
                mRight.setContentDescription(null);
                mRight.setTextColor(mColour);
                mRight.setTypeface(mFace);
                mRight.setText("");
            }
        }
        if (mActive != mRight.isClickable()) {
            mRight.setOnClickListener(mActive ? this : null);
            mRight.setClickable(mActive);
            widen();
        }
    }

    /** LIVE is a small word for a finger: what is around it counts as well. */
    private void widen() {
        // the texts are in line with the bar, or in a row of their own below it
        View both = mBar.getParent() instanceof View ? (View) mBar.getParent() : null;
        if (both == null || !(both.getParent() instanceof ViewGroup)) {
            return;
        }
        ViewGroup host = (ViewGroup) both.getParent();
        if (!mActive) {
            host.setTouchDelegate(null);
            mAround = null;
            return;
        }
        Rect room = new Rect(0, 0, mRight.getWidth(), mRight.getHeight());
        host.offsetDescendantRectToMyCoords(mRight, room);
        float dp = mRight.getResources().getDisplayMetrics().density;
        room.inset((int) (-24 * dp), (int) (-16 * dp));
        if (mAround != null && mAround == host.getTouchDelegate() && room.equals(mRoom)) {
            return; // a new one would not know of the finger that is down now, and that tap would be lost
        }
        mRoom = new Rect(room);
        mAround = new TouchDelegate(room, mRight);
        host.setTouchDelegate(mAround);
    }

    @Override
    public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
        if (mActive && mRight.getWidth() > 0) {
            widen();
        }
    }

    /** LIVE: back to it. */
    @Override
    public void onClick(View v) {
        if (mActive && !mLit) {
            mTarget = 0;
            go();
        }
    }

    private void go() {
        long to = mTarget;
        mTarget = -1;
        if (to < 0 || mService == null) {
            return;
        }
        try {
            mService.shiftTo(to < LIVE_WITHIN ? 0 : to);
        } catch (RemoteException ignored) {
        }
        refresh(mService);
    }

    /* ---- the bar is dragged: it goes there when the finger is lifted ---- */

    public void onStart() {
        mTouching = true;
    }

    public void onProgress(int progress) {
        int most = mBar.getMax();
        // the last bit of the way is live: nobody hits the very end
        mTarget = progress >= most * 98 / 100 ? 0 : mLimit * (most - progress) / most;
        if (mTouching) {
            long position = 0;
            try {
                position = mService == null ? 0 : mService.position();
            } catch (RemoteException ignored) {
            }
            say(mTarget, position);
        } else {
            go(); // a key, not a finger
        }
    }

    public void onStop() {
        mTouching = false;
        go();
    }

    /* ---- a skip button is held: goes back or on, faster after five seconds ---- */

    /**
     * @param step  0 when it begins, -1 when the button is let go
     * @param delta how long it has been held, in ms
     */
    public void scan(int step, long delta, boolean back) {
        if (!mActive || mService == null) {
            return;
        }
        if (step == 0) {
            try {
                mScanFrom = mService.shiftBehind();
            } catch (RemoteException e) {
                mScanFrom = 0;
            }
            return;
        }
        long way = delta < 5000 ? delta * 10 : 50000 + (delta - 5000) * 40;
        mTarget = Math.max(0, Math.min(mLimit, back ? mScanFrom + way : mScanFrom - way));
        if (step < 0) {
            go();
        } else {
            refresh(mService);
        }
    }
}
