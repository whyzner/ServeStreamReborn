package net.sourceforge.servestream;

import android.preference.PreferenceManager;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.preference.PreferenceConstants;

import org.junit.Test;
import org.junit.runner.RunWith;

/** No tests: smoke.sh switches the time shift on and off with these, to try it without a test running in the app. */
@RunWith(AndroidJUnit4.class)
public class TimeShiftSwitch {
    private static void set(boolean on) {
        PreferenceManager.getDefaultSharedPreferences(InstrumentationRegistry.getInstrumentation().getTargetContext())
                .edit().putBoolean(PreferenceConstants.TIME_SHIFT, on).commit();
    }

    @Test
    public void on() {
        set(true);
    }

    @Test
    public void off() {
        set(false);
    }
}
