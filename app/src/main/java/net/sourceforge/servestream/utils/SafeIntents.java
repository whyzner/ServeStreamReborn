package net.sourceforge.servestream.utils;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import net.sourceforge.servestream.R;

/**
 * Starting another app's screen (file picker, share sheet) crashed the app on
 * devices that ship without it: TV boxes, Android Go and white-label tablets,
 * work profiles that block it, and some compatibility layers. These helpers
 * say so instead.
 */
public final class SafeIntents {

    private SafeIntents() {
    }

    /** startActivity that shows a short message instead of crashing. */
    public static boolean start(Context context, Intent intent) {
        try {
            context.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            noApp(context);
            return false;
        }
    }

    /** No app on the device can do it. */
    public static void noApp(Context context) {
        if (context != null) {
            Toast.makeText(context, R.string.no_app_for_action, Toast.LENGTH_LONG).show();
        }
    }
}
