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

package net.sourceforge.servestream.recorder;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.preference.PreferenceManager;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import net.sourceforge.servestream.R;

/**
 * Some phones stop an app that makes no sound while the screen is off, in the middle of a
 * recording (see Pulse), unless the user lets it run in the background.
 *
 * Android has a question of its own for that, one tap on "Allow", and keeps a list of the apps it
 * was answered for. vivo and iQOO stop these apps all the same (X300 Ultra, Android 17: 5 h 54 min
 * missing in one night). They go by the choice made in their own battery settings, and with that
 * the same phone never stopped the app for more than a few seconds. That choice also puts the app
 * on Android's list, so the list tells whether it has been made, as long as Android's question is
 * not asked there.
 *
 * The user is asked with the first recording on the phones known to do this, or when he switches
 * the time shift on (a broadcast that is paused makes no sound either), and on any other phone
 * only after a recording really has a gap for this reason.
 */
public final class BackgroundPermission {
    private static final String TAG = "BackgroundPermission";
    /** 2.18.1 to 2.18.4 asked Android's question on every phone. */
    private static final String KEY_ANDROID_ASKED = "recording_background_asked";
    private static final String KEY_ANDROID_ASKED_GAP = "recording_background_asked_gap";
    /** The way to the settings of the phone has been shown. */
    private static final String KEY_SHOWN = "recording_background_settings";
    /** A recording has a gap, and nobody has been told how to prevent the next one. */
    private static final String KEY_GAP = "recording_background_gap";

    /** Set by the tests: be a phone that stops apps. */
    public static volatile boolean sStrictPhoneForTest;

    /** The settings are open, and the list will tell what came of it. */
    private static boolean sInSettings;
    /** It was asked for the time shift, not for a recording. */
    private static boolean sForShift;

    private BackgroundPermission() {
    }

    /** True when the app is on Android's list, or when this Android has no such list. */
    public static boolean allowed(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        try {
            return power == null || power.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (RuntimeException e) {
            return true; // cannot be asked, so do not bother anybody
        }
    }

    /** vivo and iQOO: 30 seconds without sound, and the app stands still. */
    private static boolean strictPhone() {
        return sStrictPhoneForTest || strict(Build.MANUFACTURER) || strict(Build.BRAND);
    }

    static boolean strict(String maker) {
        return "vivo".equalsIgnoreCase(maker) || "iqoo".equalsIgnoreCase(maker);
    }

    private static SharedPreferences preferences(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context);
    }

    /** With every recording that starts. @return the window shown, or null */
    public static AlertDialog askWithRecording(Activity activity) {
        if (!preferences(activity).getBoolean(KEY_GAP, false) && !strictAndNotAsked(activity)) {
            return null;
        }
        return ask(activity, false, activity.getString(R.string.recording_keep_why));
    }

    private static boolean strictAndNotAsked(Activity activity) {
        SharedPreferences preferences = preferences(activity);
        if (!strictPhone() || preferences.getBoolean(KEY_SHOWN, false)) {
            return false;
        }
        boolean byAndroid = preferences.getBoolean(KEY_ANDROID_ASKED, false)
                || preferences.getBoolean(KEY_ANDROID_ASKED_GAP, false);
        return !allowed(activity) || byAndroid; // else: chosen in the settings of the phone already
    }

    /**
     * When the time shift is switched on: a broadcast that is paused makes no sound, and these phones
     * would stop the app. @return the window shown, or null
     */
    public static AlertDialog askWithTimeShift(Activity activity) {
        return strictAndNotAsked(activity) ? ask(activity, true, activity.getString(R.string.shift_keep_why)) : null;
    }

    /** A recording has a gap. Should the player not be there to say so, the next recording does. */
    public static void noteGap(Context context) {
        preferences(context).edit().putBoolean(KEY_GAP, true).apply();
    }

    /** After a recording with a gap. @param lost what is missing, @return the window shown, or null */
    public static AlertDialog askAfterGap(Activity activity, String lost) {
        return lost == null ? null : ask(activity, false, lost);
    }

    private static AlertDialog ask(final Activity activity, final boolean forShift, String why) {
        if (activity.isFinishing()) {
            return null;
        }
        // Android's question is enough, unless the phone is known not to care, or has just shown it
        final boolean bySettings = strictPhone() || allowed(activity);
        int how = strictPhone() ? (forShift ? R.string.shift_keep_how_vivo : R.string.recording_keep_how_vivo)
                : bySettings ? R.string.recording_keep_how_settings : R.string.recording_keep_how;
        try {
            AlertDialog window = net.sourceforge.servestream.utils.Eink.frame(new MaterialAlertDialogBuilder(activity))
                    .setTitle(forShift ? R.string.shift_keep_title : R.string.recording_keep_title)
                    .setMessage(why + "\n\n" + activity.getString(how))
                    .setPositiveButton(R.string.recording_keep_continue, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            sForShift = forShift;
                            request(activity, bySettings);
                        }
                    })
                    .setNegativeButton(R.string.recording_keep_later, null)
                    .create();
            window.setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface dialog) {
                    // answered (a turned screen closes the window too: then it is asked again)
                    if (!activity.isChangingConfigurations()) {
                        SharedPreferences.Editor answer = preferences(activity).edit().remove(KEY_GAP);
                        if (bySettings) {
                            answer.putBoolean(KEY_SHOWN, true);
                        }
                        answer.apply();
                    }
                }
            });
            window.show();
            return window;
        } catch (RuntimeException e) {
            Log.w(TAG, "could not ask", e);
            return null;
        }
    }

    /** Android's own question, or the page of the app in the settings, with "Battery" on it. */
    @SuppressLint({"BatteryLife", "InlinedApi"})
    private static void request(Activity activity, boolean bySettings) {
        Uri app = Uri.parse("package:" + activity.getPackageName());
        if (!bySettings && open(activity, new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app))) {
            return;
        }
        boolean before = allowed(activity); // on the list already: it will not tell anything
        if (open(activity, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))) {
            sInSettings = !before;
        }
    }

    private static boolean open(Activity activity, Intent screen) {
        try {
            activity.startActivity(screen);
            return true;
        } catch (RuntimeException e) { // no such screen, or not for us
            Log.w(TAG, "cannot open " + screen.getAction(), e);
            return false;
        }
    }

    /**
     * The player, or the app's own settings, are on the screen again: says whether the recording
     * goes on now, or a paused broadcast is received.
     *
     * @return the text shown, or 0 when the settings have not been open
     */
    public static int backFromSettings(Context context) {
        if (!sInSettings) {
            return 0;
        }
        sInSettings = false;
        boolean allowed = allowed(context);
        if (!allowed) {
            preferences(context).edit().remove(KEY_SHOWN).apply(); // the next recording asks again
        }
        int text = sForShift ? (allowed ? R.string.shift_keep_done : R.string.shift_keep_not_done)
                : allowed ? R.string.recording_keep_done : R.string.recording_keep_not_done;
        Toast.makeText(context, text, Toast.LENGTH_LONG).show();
        return text;
    }
}
