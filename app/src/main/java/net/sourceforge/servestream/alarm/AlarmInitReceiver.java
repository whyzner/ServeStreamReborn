package net.sourceforge.servestream.alarm;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Sets the next alarm again when Android forgot it or it moved: AlarmManager
 * drops every alarm on reboot (overnight updates, Samsung "auto restart"), and
 * a repeating alarm's time depends on the time zone and the clock.
 * Only schedules, never starts playback (Android 15 forbids starting a media
 * foreground service from BOOT_COMPLETED).
 */
public class AlarmInitReceiver extends BroadcastReceiver {

    private static final String TAG = AlarmInitReceiver.class.getName();

    @Override
    public void onReceive(Context context, Intent intent) {
        Log.v(TAG, "Rescheduling alarms after " + (intent != null ? intent.getAction() : null));
        try {
            Alarms.disableExpiredAlarms(context);
            Alarms.setNextAlert(context);
        } catch (RuntimeException e) {
            // a broken alarm row must not crash the app at every boot
            Log.e(TAG, "Could not reschedule alarms", e);
        }
    }
}
