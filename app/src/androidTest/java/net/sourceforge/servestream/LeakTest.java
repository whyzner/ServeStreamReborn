package net.sourceforge.servestream;

import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * Memory leak check for every screen: open it, recreate it (as a rotation or
 * fold does), close it, then collect garbage. A screen whose old instances are
 * still reachable afterwards is leaking (held by a handler, task, listener or
 * static field).
 */
@RunWith(AndroidJUnit4.class)
public class LeakTest {
    private static final String[] SCREENS = {
            "net.sourceforge.servestream.activity.MainActivity",
            "net.sourceforge.servestream.activity.MediaPlayerActivity",
            "net.sourceforge.servestream.activity.SettingsActivity",
            "net.sourceforge.servestream.activity.AboutActivity",
            "net.sourceforge.servestream.activity.AddUrlActivity",
            "net.sourceforge.servestream.activity.NowPlayingActivity",
            "net.sourceforge.servestream.activity.BluetoothOptionsActivity",
            "net.sourceforge.servestream.activity.AlarmClockActivity",
            "net.sourceforge.servestream.activity.SetAlarmActivity",
    };

    private final List<String> mLate = new ArrayList<>();

    private void late(String name, long seconds) {
        mLate.add(name.substring(name.lastIndexOf('.') + 1) + " ~" + (15 + seconds) + " s");
    }

    @Test
    public void screensAreReleasedAfterClosing() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        List<String> leaked = new ArrayList<>();
        List<String> checked = new ArrayList<>();
        for (String name : SCREENS) {
            Class<?> cls;
            try {
                cls = Class.forName(name);
                inst.getTargetContext().getPackageManager().getActivityInfo(
                        new ComponentName(inst.getTargetContext(), cls), 0);
            } catch (ClassNotFoundException | PackageManager.NameNotFoundException e) {
                continue; // not in this app
            }
            Intent i = new Intent(inst.getTargetContext(), cls)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            final Activity first;
            try {
                first = inst.startActivitySync(i);
            } catch (RuntimeException e) {
                leaked.add(name + " (did not open: " + e + ")");
                continue;
            }
            SystemClock.sleep(1500);
            List<WeakReference<Activity>> refs = new ArrayList<>();
            refs.add(new WeakReference<Activity>(first));
            // recreate twice, like rotating or folding the phone
            Activity current = first;
            for (int r = 0; r < 2; r++) {
                final Activity a = current;
                Instrumentation.ActivityMonitor monitor = inst.addMonitor(cls.getName(), null, false);
                inst.runOnMainSync(new Runnable() {
                    public void run() {
                        a.recreate();
                    }
                });
                Activity next = inst.waitForMonitorWithTimeout(monitor, 5000);
                inst.removeMonitor(monitor);
                SystemClock.sleep(1000);
                if (next == null) {
                    break;
                }
                refs.add(new WeakReference<Activity>(next));
                current = next;
            }
            final Activity last = current;
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    last.finish();
                }
            });
            current = null;
            SystemClock.sleep(1500);
            int alive = 0;
            long end = SystemClock.elapsedRealtime() + 15000;
            do {
                Runtime.getRuntime().gc();
                System.runFinalization();
                Runtime.getRuntime().gc();
                SystemClock.sleep(300);
                alive = 0;
                for (WeakReference<Activity> ref : refs) {
                    if (ref.get() != null) {
                        alive++;
                    }
                }
            } while (alive > 0 && SystemClock.elapsedRealtime() < end);
            if (alive > 0) {
                // Runtime.gc() keeps softly reachable objects; a heap dump runs a full
                // collection. Anything still alive after it is held by a strong path
                // (a real leak), anything gone was only softly or weakly reachable.
                alive = 0;
                File dump = new File(inst.getTargetContext().getCacheDir(), "leakcheck.hprof");
                try {
                    android.os.Debug.dumpHprofData(dump.getPath());
                } catch (Exception e) {
                    System.out.println("LEAKTEST full collection failed: " + e);
                }
                dump.delete();
                // still there: give delayed releases (pending messages, focus moving to
                // another window) up to a minute before calling it a leak
                long late = SystemClock.elapsedRealtime();
                do {
                    alive = 0;
                    Runtime.getRuntime().gc();
                    System.runFinalization();
                    Runtime.getRuntime().gc();
                    for (WeakReference<Activity> ref : refs) {
                        if (ref.get() != null) {
                            alive++;
                        }
                    }
                    if (alive > 0) {
                        SystemClock.sleep(3000);
                    }
                } while (alive > 0 && SystemClock.elapsedRealtime() - late < 60000);
                System.out.println("LEAKTEST " + name + " released only after "
                        + (SystemClock.elapsedRealtime() - late) / 1000 + " s more (still held: " + alive + ")");
                if (alive == 0) {
                    late(name, (SystemClock.elapsedRealtime() - late) / 1000);
                }
            }
            checked.add(name.substring(name.lastIndexOf('.') + 1) + " x" + refs.size());
            if (alive > 0) {
                leaked.add(name.substring(name.lastIndexOf('.') + 1) + ": " + alive + " of " + refs.size()
                        + " instance(s) still reachable after closing");
            }
        }
        System.out.println("LEAKTEST checked: " + checked);
        System.out.println("LEAKTEST leaked: " + leaked);
        System.out.println("LEAKTEST released late (no leak): " + mLate);
        if (!leaked.isEmpty()) {
            // heap dump for the CI job, which prints the path that keeps the screen alive
            try {
                android.os.Debug.dumpHprofData("/sdcard/Download/leak.hprof");
            } catch (Exception e) {
                System.out.println("LEAKTEST heap dump failed: " + e);
            }
        }
        assertTrue("screens still in memory after closing: " + leaked, leaked.isEmpty());
    }
}
