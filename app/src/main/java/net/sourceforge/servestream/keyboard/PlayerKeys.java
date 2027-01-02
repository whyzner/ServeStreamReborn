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
import android.content.Intent;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.activity.NowPlayingActivity;
import net.sourceforge.servestream.service.IMediaPlaybackService;
import net.sourceforge.servestream.utils.Eink;

/**
 * Does what the keys ask for where something plays: in the player, and on "now playing" of Metro. Where there is
 * a button for it, that button is pressed, so that a key does nothing that a finger could not do.
 */
public final class PlayerKeys extends Keys {
    private static final String TAG = "PlayerKeys";

    /** How far J and L go, in milliseconds. */
    private static final long STEP = 10000;
    /** What is less behind than that is live (ShiftBar). */
    private static final long LIVE_WITHIN = 3000;

    /** The screen these keys are for. */
    public interface Screen {
        IMediaPlaybackService service();

        void showSleepTimer();

        /** Something else is to be seen now than a moment ago. */
        void changed();
    }

    private final Activity mActivity;
    private final Screen mScreen;
    private long mStepTo;
    private long mStepped = -STEP;

    public PlayerKeys(Activity activity, Screen screen) {
        mActivity = activity;
        mScreen = screen;
    }

    @Override
    protected boolean onDown(KeyEvent event) {
        View focus = mActivity.getCurrentFocus();
        if (focus != null && focus.onCheckIsTextEditor()) {
            return false;
        }
        int key = event.getKeyCode(), letter = event.getUnicodeChar();
        int what = Shortcuts.inPlayer(key, letter, isHeld(event));
        if (what == Shortcuts.NOTHING && isEnter(key) && KeyboardFocus.isAtRest(mActivity)) {
            what = Shortcuts.PLAY_OR_PAUSE; // (it is no other button's)
        }
        if (what == Shortcuts.NOTHING) {
            return false;
        }
        boolean again = what == Shortcuts.BACK || what == Shortcuts.ON;
        if (event.getRepeatCount() == 0 || again && event.getRepeatCount() % 5 == 0) {
            act(what, Shortcuts.number(key, letter));
        }
        return true;
    }

    private void act(int what, int number) {
        IMediaPlaybackService s = mScreen.service();
        try {
            switch (what) {
                case Shortcuts.HELP:
                    KeyboardHelp.show(mActivity);
                    return;
                case Shortcuts.QUEUE:
                    mActivity.startActivity(new Intent(mActivity, NowPlayingActivity.class));
                    return;
                case Shortcuts.SLEEP_TIMER:
                    mScreen.showSleepTimer();
                    return;
                case Shortcuts.PLAY_OR_PAUSE:
                    if (!press(R.id.play_pause_button, R.id.metro_np_play) && s != null) {
                        if (s.isPlaying()) s.pause(); else s.play();
                    }
                    break;
                case Shortcuts.RECORD:
                    press(R.id.record_button);
                    break;
                case Shortcuts.NEXT:
                    // (a station alone in the queue would only be opened again)
                    if (!press(R.id.next_station_button) && hasOthers(s)) press(R.id.next_button, R.id.metro_np_next);
                    break;
                case Shortcuts.PREVIOUS:
                    if (!press(R.id.prev_station_button) && (hasOthers(s) || s != null && s.duration() > 0)) {
                        press(R.id.previous_button, R.id.metro_np_prev);
                    }
                    break;
                case Shortcuts.SHUFFLE:
                    press(R.id.shuffle_button, R.id.metro_np_shuffle);
                    break;
                case Shortcuts.REPEAT:
                    press(R.id.repeat_button, R.id.metro_np_repeat);
                    break;
                case Shortcuts.LIVE:
                    if (s != null && s.canShift()) s.shiftTo(0);
                    break;
                case Shortcuts.BACK:
                    step(s, -STEP);
                    break;
                case Shortcuts.ON:
                    step(s, STEP);
                    break;
                case Shortcuts.STATION:
                    if (s != null) s.playStation(number);
                    break;
                default:
                    return;
            }
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "a key did nothing", e);
        }
        mScreen.changed();
    }

    private static boolean hasOthers(IMediaPlaybackService s) throws RemoteException {
        long[] queue = s == null ? null : s.getQueue();
        return queue != null && queue.length > 1;
    }

    private void step(IMediaPlaybackService s, long by) throws RemoteException {
        if (s == null) {
            return;
        }
        long length = s.duration(), now = SystemClock.elapsedRealtime();
        boolean again = now - mStepped < 1500; // (the player may still be on its way to where the last one sent it)
        if (length > 0) {
            mStepTo = Math.max(0, Math.min(length - 1000, (again ? mStepTo : s.position()) + by));
            s.seek(mStepTo);
        } else if (s.canShift()) {
            mStepTo = Math.max(0, Math.min(s.shiftLimit(), (again ? mStepTo : s.shiftBehind()) - by));
            s.shiftTo(mStepTo < LIVE_WITHIN ? 0 : mStepTo);
        } else {
            return;
        }
        mStepped = now;
    }

    /** Presses the first of these buttons that is there. */
    private boolean press(int... buttons) {
        for (int id : buttons) {
            final View button = KeyboardFocus.shown(mActivity.getWindow().getDecorView(), id);
            if (button != null && button.isEnabled()) {
                if (!Eink.isOn()) {
                    // the eye sees which one it was
                    button.setPressed(true);
                    button.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            button.setPressed(false);
                        }
                    }, 150);
                }
                button.performClick();
                return true;
            }
        }
        return false;
    }
}
