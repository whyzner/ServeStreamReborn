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

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.webkit.WebView;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;

import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.utils.AppearanceSettings;
import net.sourceforge.servestream.utils.Eink;

/**
 * Where the keyboard is, on every screen and in every look. Nothing of this is there on a phone without keys.
 *
 * One who moves with the keys (the trackpad of a Zinwa Q25 sends arrows) has to see what Enter will press:
 * there is a frame around it. Android shows little of it, before Android 8 next to nothing.
 *
 * And the first key after the screen was touched counts. While one uses a finger nothing has the keyboard, and
 * Android takes the next space bar, arrow or Enter only to find somebody for it. So while nobody else has the
 * keyboard, a view of no size does.
 */
public final class KeyboardFocus implements Application.ActivityLifecycleCallbacks {
    /** For the tests: as if there were a keyboard. */
    public static volatile boolean sForTest;

    private static final int[] FIRST = {R.id.play_pause_button, R.id.metro_np_play, android.R.id.list};

    private KeyboardFocus() {
    }

    public static void install(Application app) {
        app.registerActivityLifecycleCallbacks(new KeyboardFocus());
    }

    /** Whether the phone has keys: a keyboard of its own or a connected one, or arrows. */
    public static boolean hasKeyboard(Context context) {
        Configuration is = context.getResources().getConfiguration();
        return sForTest || is.keyboard == Configuration.KEYBOARD_QWERTY || is.keyboard == Configuration.KEYBOARD_12KEY
                || is.navigation == Configuration.NAVIGATION_DPAD || is.navigation == Configuration.NAVIGATION_TRACKBALL;
    }

    /** Nothing that could be seen has the keyboard. */
    public static boolean isAtRest(Activity activity) {
        View focus = activity.getCurrentFocus();
        return focus == null || focus.getId() == R.id.keyboard_rest;
    }

    /** Gives the keyboard to what one wants first on this screen: play in the player, else the list. */
    public static boolean begin(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        for (int id : FIRST) {
            View first = shown(decor, id);
            if (first != null && first.isEnabled() && first.requestFocus(View.FOCUS_DOWN)) return true;
        }
        return false;
    }

    /** The one with this name that is on the screen (the sections of Metro have lists of the same name). */
    public static View shown(View in, int id) {
        if (in == null || in.getVisibility() != View.VISIBLE) return null;
        if (in.getId() == id) return in;
        if (in instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) in).getChildCount(); i++) {
                View found = shown(((ViewGroup) in).getChildAt(i), id);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Override
    public void onActivityStarted(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        if (hasKeyboard(activity) && decor.getTag(R.id.keyboard_rest) == null && activity.findViewById(android.R.id.content) != null) {
            decor.setTag(R.id.keyboard_rest, new Watch(activity, decor));
        }
    }

    private static final class Watch implements ViewTreeObserver.OnPreDrawListener, ViewTreeObserver.OnGlobalFocusChangeListener,
            ViewTreeObserver.OnTouchModeChangeListener, ViewTreeObserver.OnWindowFocusChangeListener, View.OnKeyListener, Runnable {
        private final Activity mActivity;
        private final View mDecor;
        private final View mRest;
        private final GradientDrawable mFrame = new GradientDrawable();
        private final Rect mAt = new Rect();
        private final Rect mNow = new Rect();
        private final int mInside;
        private final int mOutside;
        private boolean mShown;
        private boolean mBegun;
        /** Until then the list may still come that is to have the keyboard first. */
        private long mBeginUntil;

        Watch(Activity activity, View decor) {
            mActivity = activity;
            mDecor = decor;
            float dp = decor.getResources().getDisplayMetrics().density;
            boolean metro = AppearanceSettings.isMetro(), eink = Eink.isOn();
            // (no blue around a button of Metro; on paper the frame has to be seen without a colour)
            int line = Math.round((metro ? 2 : 3) * dp);
            mFrame.setStroke(line, colour(activity, metro || eink
                    ? com.google.android.material.R.attr.colorOnSurface : androidx.appcompat.R.attr.colorPrimary));
            mFrame.setCornerRadius(metro || eink ? 0 : (AppearanceSettings.isClassic() ? 2 : 10) * dp);
            mInside = Math.round((metro ? 1 : 2) * dp);
            mOutside = line + Math.round(dp);

            mRest = new View(activity);
            mRest.setId(R.id.keyboard_rest);
            mRest.setFocusable(true);
            mRest.setFocusableInTouchMode(true);
            mRest.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            mRest.setOnKeyListener(this);
            activity.addContentView(mRest, new ViewGroup.LayoutParams(1, 1));

            ViewTreeObserver watched = decor.getViewTreeObserver();
            watched.addOnPreDrawListener(this);
            watched.addOnGlobalFocusChangeListener(this);
            watched.addOnTouchModeChangeListener(this);
            watched.addOnWindowFocusChangeListener(this);
            decor.post(this);
        }

        private static int colour(Context context, int attr) {
            TypedValue v = new TypedValue();
            context.getTheme().resolveAttribute(attr, v, true);
            return v.resourceId != 0 ? androidx.core.content.ContextCompat.getColor(context, v.resourceId) : v.data;
        }

        /** Nobody has the keyboard. */
        @Override
        public void run() {
            if (mDecor.isInTouchMode() && mDecor.hasWindowFocus() && isFree(mDecor.findFocus()) && !isDrawerOpen()) {
                mRest.requestFocus();
            }
        }

        /** (The drawer takes it for all that it covers as soon as a finger touches the screen, and the next key would be lost.) */
        private static boolean isFree(View focus) {
            return focus == null || focus instanceof DrawerLayout;
        }

        private boolean isDrawerOpen() {
            View drawer = mDecor.findViewById(R.id.drawer_layout);
            return drawer instanceof DrawerLayout && ((DrawerLayout) drawer).isDrawerOpen(GravityCompat.START);
        }

        @Override
        public void onTouchModeChanged(boolean touched) {
            mDecor.invalidate();
            mDecor.post(this);
        }

        @Override
        public void onWindowFocusChanged(boolean has) {
            if (!has) return;
            // (who came here with the keys wants to go on with them, and not from the arrow at the top)
            if (!mBegun && !mDecor.isInTouchMode() && !KeyboardFocus.begin(mActivity)) {
                mBeginUntil = SystemClock.uptimeMillis() + 2000;
            }
            mBegun = true;
            mDecor.post(this);
        }

        @Override
        public void onGlobalFocusChanged(View before, View after) {
            mDecor.invalidate();
            if (after != null) mBeginUntil = 0;
            if (isFree(after)) mDecor.post(this);
        }

        /** The first arrow does not go anywhere: it shows where one is. */
        @Override
        public boolean onKey(View v, int key, KeyEvent event) {
            if (isDrawerOpen()) {
                return false; // (Android goes to what is in it)
            }
            switch (key) {
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                case KeyEvent.KEYCODE_TAB:
                    if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && !KeyboardFocus.begin(mActivity)) {
                        View next = mRest.focusSearch(View.FOCUS_DOWN);
                        if (next != null) next.requestFocus(View.FOCUS_DOWN);
                    }
                    return true;
                default:
                    return false;
            }
        }

        @Override
        public boolean onPreDraw() {
            if (mBeginUntil > 0 && (SystemClock.uptimeMillis() > mBeginUntil || mDecor.isInTouchMode() || KeyboardFocus.begin(mActivity))) {
                mBeginUntil = 0;
            }
            if (!find(mNow)) {
                if (mShown) mDecor.getOverlay().remove(mFrame);
                mShown = false;
            } else if (!mShown || !mNow.equals(mAt)) {
                mAt.set(mNow);
                mFrame.setBounds(mAt);
                if (!mShown) mDecor.getOverlay().add(mFrame);
                mShown = true;
            }
            return true;
        }

        private boolean find(Rect where) {
            View focus = mDecor.isInTouchMode() ? null : mDecor.findFocus();
            if (focus instanceof AbsListView) {
                focus = ((AbsListView) focus).getSelectedView();
            } else if (focus != null && (focus.getId() == R.id.find_text || focus.getId() == R.id.metro_search)) {
                // Enter plays the first one that was found
                View list = ((EditText) focus).length() == 0 ? null : shown(mDecor, android.R.id.list);
                focus = list instanceof AbsListView && ((AbsListView) list).getFirstVisiblePosition() == 0 ? ((AbsListView) list).getChildAt(0) : null;
            }
            if (focus == null || focus == mRest || focus instanceof EditText // (a field has its cursor)
                    || focus instanceof ScrollView || focus instanceof HorizontalScrollView || focus instanceof WebView
                    || focus instanceof androidx.core.view.ScrollingView || focus instanceof androidx.viewpager.widget.ViewPager
                    || !focus.isShown() || !focus.getGlobalVisibleRect(where)) {
                return false;
            }
            // (around a button, and not on it: some are as black as the frame)
            int in = where.width() * 2 > mDecor.getWidth() ? mInside : -mOutside;
            where.inset(in, in);
            return !where.isEmpty();
        }
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle saved) {
    }

    @Override
    public void onActivityResumed(Activity activity) {
    }

    @Override
    public void onActivityPaused(Activity activity) {
    }

    @Override
    public void onActivityStopped(Activity activity) {
    }

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle out) {
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
    }
}
