package net.sourceforge.servestream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.Instrumentation;
import android.app.PendingIntent;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.activity.AboutActivity;
import net.sourceforge.servestream.activity.MainActivity;
import net.sourceforge.servestream.activity.SettingsActivity;
import net.sourceforge.servestream.alarm.Alarm;
import net.sourceforge.servestream.alarm.AlarmInitReceiver;
import net.sourceforge.servestream.alarm.AlarmKlaxon;
import net.sourceforge.servestream.alarm.AlarmReceiver;
import net.sourceforge.servestream.alarm.Alarms;
import net.sourceforge.servestream.fragment.SettingsFragment;
import net.sourceforge.servestream.media.FFmpegMediaPlayer;
import net.sourceforge.servestream.receiver.ConnectivityReceiver;
import net.sourceforge.servestream.transport.LegacyTrust;
import net.sourceforge.servestream.utils.Compat;
import net.sourceforge.servestream.utils.SafeIntents;
import net.sourceforge.servestream.utils.TextDecoder;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLException;

import wseemann.media.FFmpegMediaMetadataRetriever;

/**
 * Things that differ between makers, device kinds and Android versions: alarms
 * after a restart or a "force stop", apps that are missing (equalizer, file
 * picker, WebView, browser, Wi-Fi), tags in old code pages, unusual sample
 * rates and Let's Encrypt servers on old Android.
 */
@RunWith(AndroidJUnit4.class)
public class DevicesTest {
    private static final String TAG = "DevicesTest";
    private final Instrumentation inst = InstrumentationRegistry.getInstrumentation();
    private final Context ctx = inst.getTargetContext();

    private String shell(String cmd) throws IOException {
        ParcelFileDescriptor pfd = inst.getUiAutomation().executeShellCommand(cmd);
        FileInputStream in = new FileInputStream(pfd.getFileDescriptor());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[4096];
        int n;
        while ((n = in.read(b)) > 0) {
            out.write(b, 0, n);
        }
        in.close();
        pfd.close();
        return out.toString("UTF-8");
    }

    private Activity open(Class<?> activity) {
        return inst.startActivitySync(new Intent(ctx, activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void close(final Activity a) {
        if (a != null) {
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    a.finish();
                }
            });
        }
        inst.waitForIdleSync();
    }

    // ------------------------------------------------------------ alarms

    private long nextAlarm(AlarmManager am) {
        AlarmManager.AlarmClockInfo info = am.getNextAlarmClock();
        return info == null ? -1 : info.getTriggerTime();
    }

    private long waitForAlarm(AlarmManager am, long expected) {
        long end = SystemClock.elapsedRealtime() + 10000;
        long next = nextAlarm(am);
        while (next != expected && SystemClock.elapsedRealtime() < end) {
            SystemClock.sleep(200);
            next = nextAlarm(am);
        }
        return next;
    }

    /** What a restart or a "force stop" leaves: Android no longer has the app's alarm. */
    private void cancelScheduledAlarm(AlarmManager am) {
        PendingIntent pi = Compat.broadcast(ctx, 0,
                new Intent(Alarms.ALARM_ALERT_ACTION).setClass(ctx, AlarmReceiver.class),
                PendingIntent.FLAG_NO_CREATE);
        assertNotNull("no scheduled alarm to remove", pi);
        am.cancel(pi);
        pi.cancel();
    }

    /**
     * Alarms come back after a restart, a time or time zone change, an update,
     * and after a "force stop" (makers' memory cleaners) once the app is opened.
     */
    @Test
    public void alarmsComeBackAfterRestartAndForceStop() throws Exception {
        PackageManager pm = ctx.getPackageManager();
        assertEquals(PackageManager.PERMISSION_GRANTED,
                pm.checkPermission(android.Manifest.permission.RECEIVE_BOOT_COMPLETED, ctx.getPackageName()));
        for (String action : new String[] {Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED}) {
            boolean found = false;
            for (ResolveInfo ri : pm.queryBroadcastReceivers(new Intent(action).setPackage(ctx.getPackageName()), 0)) {
                found |= AlarmInitReceiver.class.getName().equals(ri.activityInfo.name);
            }
            assertTrue("nothing receives " + action, found);
        }

        if (Build.VERSION.SDK_INT >= 31) {
            // exact alarms show in Android's "next alarm", which this test reads
            shell("appops set " + ctx.getPackageName() + " SCHEDULE_EXACT_ALARM allow");
            SystemClock.sleep(500);
        }
        assumeTrue("exact alarms not allowed on this emulator", Alarms.canScheduleExact(ctx));
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        assumeTrue("another app has an alarm set", nextAlarm(am) == -1);

        Alarm alarm = new Alarm();
        alarm.enabled = true;
        Calendar c = Calendar.getInstance();
        c.add(Calendar.HOUR_OF_DAY, 3);
        alarm.hour = c.get(Calendar.HOUR_OF_DAY);
        alarm.minutes = c.get(Calendar.MINUTE);
        for (int day = 0; day < 7; day++) {
            alarm.daysOfWeek.set(day, true);
        }
        alarm.label = "DevicesTest";
        long when = Alarms.addAlarm(ctx, alarm);
        try {
            assertEquals("alarm not scheduled", when, waitForAlarm(am, when));

            // restart / time change / update: Android has no alarms of the app any more
            cancelScheduledAlarm(am);
            assertEquals(-1, nextAlarm(am));
            new AlarmInitReceiver().onReceive(ctx, new Intent(Intent.ACTION_BOOT_COMPLETED));
            assertEquals("not back after a restart", when, waitForAlarm(am, when));
            cancelScheduledAlarm(am);
            new AlarmInitReceiver().onReceive(ctx, new Intent(Intent.ACTION_TIMEZONE_CHANGED));
            assertEquals("not back after a time zone change", when, waitForAlarm(am, when));

            // force stop: nothing is told; opening the app puts it back
            cancelScheduledAlarm(am);
            assertEquals(-1, nextAlarm(am));
            Field restored = Alarms.class.getDeclaredField("sRestored");
            restored.setAccessible(true);
            ((AtomicBoolean) restored.get(null)).set(false);
            Activity main = open(MainActivity.class);
            try {
                assertEquals("not back when the app was opened", when, waitForAlarm(am, when));
            } finally {
                close(main);
            }
        } finally {
            Alarms.deleteAlarm(ctx, alarm.id);
        }
        assertEquals("test alarm left behind", -1, waitForAlarm(am, -1));
    }

    /**
     * An alarm whose station was deleted (or is not in a restored backup) rings
     * with the alarm sound; the app used to crash at the moment it should ring.
     */
    @Test
    public void alarmWhoseStationIsGoneStillRings() throws Exception {
        Alarm alarm = new Alarm();
        alarm.id = 987654;
        alarm.enabled = true;
        alarm.alert = 987654321; // no such station
        alarm.vibrate = false;
        alarm.label = "DevicesTest";
        Intent klaxon = new Intent(Alarms.ALARM_ALERT_ACTION).setClass(ctx, AlarmKlaxon.class)
                .putExtra(Alarms.ALARM_INTENT_EXTRA, alarm);
        androidx.core.content.ContextCompat.startForegroundService(ctx, klaxon);
        try {
            AudioManager audio = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            boolean ringing = false;
            long end = SystemClock.elapsedRealtime() + 15000;
            while (!ringing && SystemClock.elapsedRealtime() < end) {
                SystemClock.sleep(500);
                if (Build.VERSION.SDK_INT >= 26) {
                    for (AudioPlaybackConfiguration c : audio.getActivePlaybackConfigurations()) {
                        ringing |= c.getAudioAttributes().getUsage() == AudioAttributes.USAGE_ALARM;
                    }
                }
            }
            // older Android cannot list players: still here (no crash) is the check
            if (Build.VERSION.SDK_INT >= 26) {
                assertTrue("no alarm sound", ringing);
            }
        } finally {
            ctx.stopService(new Intent(ctx, AlarmKlaxon.class));
            SystemClock.sleep(1000);
        }
    }

    // ------------------------------------------------------------ missing apps

    /** Android 11+ hides other apps unless the app says what it looks for: the equalizer menu needs it. */
    @Test
    public void equalizerAppIsFound() throws Exception {
        String packages = shell("pm list packages");
        assumeTrue("no equalizer app (MusicFX) on this system image",
                packages.contains("package:com.android.musicfx"));
        Intent eq = new Intent("android.media.action.DISPLAY_AUDIO_EFFECT_CONTROL_PANEL");
        assertNotNull("equalizer app not visible to the app", eq.resolveActivity(ctx.getPackageManager()));
    }

    /** File picker, share sheet or settings screen missing (TV boxes, Android Go, containers): a message, no crash. */
    @Test
    public void missingPickerOrShareAppDoesNotCrash() throws Throwable {
        final Activity a = open(SettingsActivity.class);
        try {
            final Throwable[] failure = {null};
            final boolean[] started = {true};
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    try {
                        Fragment f = ((FragmentActivity) a).getSupportFragmentManager()
                                .findFragmentById(android.R.id.content);
                        assertTrue(f instanceof SettingsFragment);
                        Method picker = SettingsFragment.class.getDeclaredMethod("startPicker",
                                Intent.class, int.class, Intent.class);
                        picker.setAccessible(true);
                        // backup (no fallback) and restore (fallback missing too)
                        picker.invoke(f, new Intent("net.sourceforge.servestream.test.NO_PICKER"), 0x5b01, null);
                        picker.invoke(f, new Intent("net.sourceforge.servestream.test.NO_PICKER"), 0x5b02,
                                new Intent("net.sourceforge.servestream.test.NO_PICKER_EITHER"));
                        started[0] = SafeIntents.start(a, new Intent("net.sourceforge.servestream.test.NO_SHARE"));
                    } catch (Throwable t) {
                        failure[0] = t;
                    }
                }
            });
            if (failure[0] != null) {
                throw failure[0];
            }
            assertFalse(started[0]);
            assertFalse("the screen closed", a.isFinishing());
        } finally {
            close(a);
        }
    }

    /** No WebView (none installed, turned off, being updated): the About page shows as text. */
    @Test
    public void aboutPageWithoutWebView() throws Exception {
        assumeTrue("Android 8+ names the WebView package", Build.VERSION.SDK_INT >= 26);
        PackageInfo webview = WebView.getCurrentWebViewPackage();
        assumeTrue("no WebView package", webview != null);
        String pkg = webview.packageName;
        String out = shell("pm disable-user --user 0 " + pkg);
        Log.i(TAG, "disable " + pkg + ": " + out.trim());
        try {
            // wait until Android has no WebView any more; nothing here loads WebView
            // into this process (Android stops processes using a WebView that goes away)
            PackageInfo now = WebView.getCurrentWebViewPackage();
            long end = SystemClock.elapsedRealtime() + 20000;
            while (now != null && pkg.equals(now.packageName) && SystemClock.elapsedRealtime() < end) {
                SystemClock.sleep(500);
                now = WebView.getCurrentWebViewPackage();
            }
            Log.i(TAG, "WebView package now: " + (now == null ? "none" : now.packageName));
            assumeTrue("WebView could not be turned off here", now == null || !pkg.equals(now.packageName));
            assumeTrue("another WebView took over: " + (now == null ? "" : now.packageName), now == null);

            final Activity a = open(AboutActivity.class);
            try {
                final String[] text = {null};
                inst.runOnMainSync(new Runnable() {
                    public void run() {
                        text[0] = textIn(a.findViewById(android.R.id.content));
                    }
                });
                assertFalse("the About screen closed", a.isFinishing());
                assertNotNull("no text on the About screen", text[0]);
                assertTrue(text[0], text[0].contains("ServeStream"));
                assertTrue(text[0], text[0].contains(BuildConfig.VERSION_NAME));
                assertFalse("page styles shown as text", text[0].contains("font-family"));
            } finally {
                close(a);
            }
        } finally {
            shell("pm enable --user 0 " + pkg);
            SystemClock.sleep(2000);
        }
    }

    private static String textIn(View v) {
        if (v instanceof TextView && ((TextView) v).getText().length() > 0) {
            return ((TextView) v).getText().toString();
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                String t = textIn(g.getChildAt(i));
                if (t != null) {
                    return t;
                }
            }
        }
        return null;
    }

    /** Devices without Wi-Fi (TV boxes on Ethernet, cars, app containers) have no WifiManager. */
    @Test
    public void playerStartsOnDevicesWithoutWifi() {
        final Context noWifiApp = new ContextWrapper(ctx.getApplicationContext()) {
            @Override
            public Object getSystemService(String name) {
                return Context.WIFI_SERVICE.equals(name) ? null : super.getSystemService(name);
            }
        };
        Context noWifi = new ContextWrapper(ctx) {
            @Override
            public Context getApplicationContext() {
                return noWifiApp;
            }

            @Override
            public Object getSystemService(String name) {
                return Context.WIFI_SERVICE.equals(name) ? null : super.getSystemService(name);
            }
        };
        ConnectivityReceiver receiver = new ConnectivityReceiver(noWifi, true);
        receiver.setInUse(true);
        assertFalse(receiver.holdsWifiLock());
        receiver.setWantWifiLock(false);
        receiver.setWantWifiLock(true);
        receiver.setInUse(false);
        receiver.cleanup();
    }

    // ------------------------------------------------------------ text in old code pages

    /** The code pages the decoder relies on exist in this Android's own charset list. */
    @Test
    public void oldCodePagesOnThisAndroid() throws Exception {
        assertEquals("가요 톱10", TextDecoder.decode("가요 톱10".getBytes("EUC-KR"), Locale.KOREA));
        assertEquals("東京の天気", TextDecoder.decode("東京の天気".getBytes("Shift_JIS"), Locale.JAPAN));
        assertEquals("你好世界", TextDecoder.decode("你好世界".getBytes("GBK"), Locale.SIMPLIFIED_CHINESE));
        assertEquals("你好世界", TextDecoder.decode("你好世界".getBytes("Big5"), Locale.TRADITIONAL_CHINESE));
        assertEquals("Привет, мир", TextDecoder.decode("Привет, мир".getBytes("windows-1251"), new Locale("ru")));
        assertEquals("Café “live”", TextDecoder.decode("Café “live”".getBytes("windows-1252"), Locale.US));
        assertEquals("🎵 Live", TextDecoder.decode("🎵 Live".getBytes(StandardCharsets.UTF_8), Locale.US));
        String cp949 = null;
        for (String name : new String[] {"x-windows-949", "windows-949", "MS949"}) {
            if (Charset.isSupported(name)) {
                cp949 = name;
                break;
            }
        }
        Log.i(TAG, "CP949 on this Android: " + cp949);
        if (cp949 != null) {
            assertEquals("똠방각하", TextDecoder.decode("똠방각하".getBytes(cp949), Locale.KOREA));
        }
    }

    private static byte[] le32(int v) {
        return new byte[] {(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)};
    }

    private static byte[] le16(int v) {
        return new byte[] {(byte) v, (byte) (v >> 8)};
    }

    /** A WAV file of a quiet 440 Hz tone, with LIST/INFO tags (id, raw bytes) before the samples. */
    private File wav(String name, int rate, int channels, double seconds, Object... tags) throws IOException {
        int frames = (int) Math.round(rate * seconds);
        int dataBytes = frames * channels * 2;
        ByteArrayOutputStream info = new ByteArrayOutputStream();
        for (int i = 0; i + 1 < tags.length; i += 2) {
            byte[] value = (byte[]) tags[i + 1];
            int size = value.length + 1;
            info.write(((String) tags[i]).getBytes(StandardCharsets.US_ASCII));
            info.write(le32(size));
            info.write(value);
            info.write(0);
            if ((size & 1) != 0) {
                info.write(0);
            }
        }
        int listBytes = info.size() > 0 ? 4 + info.size() : 0;
        int riffSize = 4 + 8 + 16 + (listBytes > 0 ? 8 + listBytes : 0) + 8 + dataBytes;
        File f = new File(ctx.getCacheDir(), name);
        OutputStream out = new BufferedOutputStream(new FileOutputStream(f), 1 << 16);
        try {
            out.write("RIFF".getBytes(StandardCharsets.US_ASCII));
            out.write(le32(riffSize));
            out.write("WAVE".getBytes(StandardCharsets.US_ASCII));
            out.write("fmt ".getBytes(StandardCharsets.US_ASCII));
            out.write(le32(16));
            out.write(le16(1));
            out.write(le16(channels));
            out.write(le32(rate));
            out.write(le32(rate * channels * 2));
            out.write(le16(channels * 2));
            out.write(le16(16));
            if (listBytes > 0) {
                out.write("LIST".getBytes(StandardCharsets.US_ASCII));
                out.write(le32(listBytes));
                out.write("INFO".getBytes(StandardCharsets.US_ASCII));
                info.writeTo(out);
            }
            out.write("data".getBytes(StandardCharsets.US_ASCII));
            out.write(le32(dataBytes));
            byte[] frame = new byte[channels * 2];
            for (int n = 0; n < frames; n++) {
                short s = (short) (1500 * Math.sin(2 * Math.PI * 440.0 * n / rate));
                for (int ch = 0; ch < channels; ch++) {
                    frame[2 * ch] = (byte) s;
                    frame[2 * ch + 1] = (byte) (s >> 8);
                }
                out.write(frame);
            }
        } finally {
            out.close();
        }
        return f;
    }

    /**
     * Tags in an old code page (here Korean EUC-KR) and with emoji: read
     * correctly by the tag reader and the player, and no abort where Android
     * checks JNI strings (emulators, some devices).
     */
    @Test
    @SuppressWarnings("unchecked")
    public void tagsInOldCodePagesAndEmojiAreRead() throws Exception {
        File f = wav("tags.wav", 44100, 2, 1.0,
                "INAM", "가요 톱10".getBytes("EUC-KR"),
                "IART", "🎵 라디오".getBytes(StandardCharsets.UTF_8));
        Locale before = Locale.getDefault();
        Locale.setDefault(Locale.KOREA);
        try {
            FFmpegMediaMetadataRetriever r = new FFmpegMediaMetadataRetriever();
            try {
                r.setDataSource(f.getAbsolutePath());
                assertEquals("가요 톱10", r.extractMetadata(FFmpegMediaMetadataRetriever.METADATA_KEY_TITLE));
                assertEquals("🎵 라디오", r.extractMetadata(FFmpegMediaMetadataRetriever.METADATA_KEY_ARTIST));
            } finally {
                r.release();
            }

            FFmpegMediaPlayer p = new FFmpegMediaPlayer();
            try {
                p.setDataSource(f.getAbsolutePath());
                p.prepare();
                Method m = FFmpegMediaPlayer.class.getDeclaredMethod("native_getMetadata");
                m.setAccessible(true);
                Map<String, String> tags = (Map<String, String>) m.invoke(p);
                assertNotNull(tags);
                assertEquals("가요 톱10", tags.get("title"));
                assertEquals("🎵 라디오", tags.get("artist"));
            } finally {
                p.release();
            }
        } finally {
            Locale.setDefault(before);
            f.delete();
        }
    }

    // ------------------------------------------------------------ sample rates

    /**
     * Rates Android's audio track refuses (above 48 kHz on some devices and
     * Android 5, anything above 192 kHz or below 4 kHz everywhere) play at the
     * right speed instead of failing or playing too fast or slow; the common
     * 44.1 and 48 kHz too.
     * The files are opened by path (FFmpeg's seekable file access): a file
     * descriptor is read as a pipe, which has no duration to compare with.
     */
    @Test
    public void unusualSampleRatesPlayAtTheRightSpeed() throws Exception {
        Method byPath = FFmpegMediaPlayer.class.getDeclaredMethod("_setDataSource",
                String.class, String[].class, String[].class);
        byPath.setAccessible(true);
        StringBuilder report = new StringBuilder();
        boolean ok = true;
        for (int rate : new int[] {384000, 96000, 48000, 44100, 22050, 3000}) {
            File f = wav("rate" + rate + ".wav", rate, 2, 3.0);
            final CountDownLatch done = new CountDownLatch(1);
            final AtomicInteger error = new AtomicInteger();
            FFmpegMediaPlayer p = new FFmpegMediaPlayer();
            try {
                p.setOnCompletionListener(mp -> done.countDown());
                p.setOnErrorListener((mp, what, extra) -> {
                    error.set(what == 0 ? -1 : what);
                    done.countDown();
                    return true;
                });
                byPath.invoke(p, f.getAbsolutePath(), null, null);
                p.prepare();
                int duration = p.getDuration();
                long start = SystemClock.elapsedRealtime();
                p.start();
                boolean finished = done.await(40, TimeUnit.SECONDS);
                long took = SystemClock.elapsedRealtime() - start;
                boolean good = finished && error.get() == 0
                        && Math.abs(duration - 3000) <= 150
                        && took >= 1500 && took <= 6500;
                ok &= good;
                String line = rate + " Hz: duration " + duration + " ms, played in " + took + " ms"
                        + (finished ? "" : " (did not finish)") + (error.get() != 0 ? " (error " + error.get() + ")" : "")
                        + (good ? "" : "  <-- wrong");
                Log.i(TAG, line);
                report.append(line).append("; ");
            } finally {
                p.release();
                f.delete();
            }
        }
        assertTrue(report.toString(), ok);
    }

    /**
     * Stopping, switching or closing a station while the player is still
     * decoding: the player used to free what its audio thread was still using
     * and the app aborted ("JNI ERROR (app bug)", seen on Android 5.1).
     */
    @Test
    public void releaseWhilePlayingDoesNotCrash() throws Exception {
        Method byPath = FFmpegMediaPlayer.class.getDeclaredMethod("_setDataSource",
                String.class, String[].class, String[].class);
        byPath.setAccessible(true);
        File f = wav("long.wav", 48000, 2, 8.0);
        try {
            for (int i = 0; i < 12; i++) {
                FFmpegMediaPlayer p = new FFmpegMediaPlayer();
                byPath.invoke(p, f.getAbsolutePath(), null, null);
                p.prepare();
                p.start();
                SystemClock.sleep(40L * i);
                if (i % 3 == 1) {
                    p.pause();
                } else if (i % 3 == 2) {
                    p.reset();
                }
                p.release();
            }
        } finally {
            f.delete();
        }
    }

    // ------------------------------------------------------------ Let's Encrypt on old Android

    private int responseCode(String address) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
            LegacyTrust.apply(c);
            c.setConnectTimeout(20000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false);
            try {
                return c.getResponseCode();
            } catch (SSLException e) {
                throw e;
            } catch (IOException e) {
                last = e;
                SystemClock.sleep(2000);
            } finally {
                c.disconnect();
            }
        }
        throw last;
    }

    /**
     * https sites with Let's Encrypt certificates open on Android 5-7.0 too
     * (their roots are missing there); expired certificates are still refused.
     */
    @Test
    public void letsEncryptSitesOpen() throws Exception {
        for (String site : new String[] {"https://valid.x1.test-certs.letsencrypt.org/",
                "https://valid.x2.test-certs.letsencrypt.org/"}) {
            int code;
            try {
                code = responseCode(site);
            } catch (SSLException e) {
                throw new AssertionError(site + " refused: " + e, e);
            } catch (IOException e) {
                assumeTrue("network unavailable: " + e, false);
                return;
            }
            Log.i(TAG, site + " -> HTTP " + code);
            assertTrue(site + " -> " + code, code > 0);
        }
        // the new "Y" roots, reached through their cross-signs (information only)
        for (String site : new String[] {"https://valid.yr.test-certs.letsencrypt.org/",
                "https://valid.ye.test-certs.letsencrypt.org/"}) {
            try {
                Log.i(TAG, site + " -> HTTP " + responseCode(site));
            } catch (IOException e) {
                Log.i(TAG, site + " -> " + e);
            }
        }
        try {
            int code = responseCode("https://expired.x1.test-certs.letsencrypt.org/");
            fail("expired certificate accepted (HTTP " + code + ")");
        } catch (SSLException expected) {
            Log.i(TAG, "expired certificate refused: " + expected);
        }
    }
}
