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

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import net.sourceforge.servestream.R;

/**
 * Some phones stop an app that makes no sound while the screen is off, in the middle of a
 * recording (see Pulse). They leave an app alone that the user lets run in the background, and
 * Android has a question of its own for that: one tap on "Allow".
 *
 * It is asked with the first recording on the phones known to do this, and on any other phone
 * only after a recording really has a gap for this reason.
 */
public final class BackgroundPermission {
    private static final String TAG = "BackgroundPermission";
    private static final String KEY_ASKED_FIRST = "recording_background_asked";
    private static final String KEY_ASKED_GAP = "recording_background_asked_gap";

    /** Set by the tests: be a phone that stops apps. */
    public static volatile boolean sStrictPhoneForTest;

    private BackgroundPermission() {
    }

    /** True when the user lets the app run in the background, or when this Android has no such list. */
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

    /** vivo and iQOO, seen on an X300 Ultra: 30 seconds without sound, and the app stands still. */
    private static boolean strictPhone() {
        return sStrictPhoneForTest || strict(Build.MANUFACTURER) || strict(Build.BRAND);
    }

    static boolean strict(String maker) {
        return "vivo".equalsIgnoreCase(maker) || "iqoo".equalsIgnoreCase(maker);
    }

    /** With the first recording. @return the window shown, or null */
    public static AlertDialog askWithFirstRecording(Activity activity) {
        if (!strictPhone() || allowed(activity) || asked(activity, KEY_ASKED_FIRST)) {
            return null;
        }
        return ask(activity, activity.getString(R.string.recording_keep_why), KEY_ASKED_FIRST);
    }

    /** After a recording with a gap. @param lost what is missing, @return the window shown, or null */
    public static AlertDialog askAfterGap(Activity activity, String lost) {
        if (lost == null || allowed(activity) || asked(activity, KEY_ASKED_GAP)) {
            return null;
        }
        return ask(activity, lost, KEY_ASKED_GAP);
    }

    private static boolean asked(Context context, String key) {
        return PreferenceManager.getDefaultSharedPreferences(context).getBoolean(key, false);
    }

    private static AlertDialog ask(final Activity activity, String why, final String key) {
        if (activity.isFinishing()) {
            return null;
        }
        final SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(activity);
        try {
            AlertDialog window = new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.recording_keep_title)
                    .setMessage(why + "\n\n" + activity.getString(R.string.recording_keep_how))
                    .setPositiveButton(R.string.recording_keep_continue, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            request(activity);
                        }
                    })
                    .setNegativeButton(R.string.recording_keep_later, null)
                    .create();
            window.setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface dialog) {
                    // answered (a turned screen closes the window too: then it is asked again)
                    if (!activity.isChangingConfigurations()) {
                        preferences.edit().putBoolean(key, true).apply();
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

    /** Android's own question; where a phone has none, the page of the app in the settings. */
    @SuppressLint({"BatteryLife", "InlinedApi"})
    private static void request(Activity activity) {
        Uri app = Uri.parse("package:" + activity.getPackageName());
        Intent[] ways = {
                new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app),
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)};
        for (Intent way : ways) {
            try {
                activity.startActivity(way);
                return;
            } catch (RuntimeException e) { // no such screen, or not for us
                Log.w(TAG, "cannot open " + way.getAction(), e);
            }
        }
    }
}
