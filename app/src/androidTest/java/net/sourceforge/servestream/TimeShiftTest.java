package net.sourceforge.servestream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.service.notification.StatusBarNotification;
import android.util.TypedValue;
import android.view.View;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.activity.MainActivity;
import net.sourceforge.servestream.activity.MediaPlayerActivity;
import net.sourceforge.servestream.activity.SettingsActivity;
import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.database.StreamDatabase;
import net.sourceforge.servestream.media.TimeShiftPlayer;
import net.sourceforge.servestream.preference.PreferenceConstants;
import net.sourceforge.servestream.recorder.BackgroundPermission;
import net.sourceforge.servestream.recorder.RecordingStore;
import net.sourceforge.servestream.service.IMediaPlaybackService;
import net.sourceforge.servestream.service.MediaPlaybackService;
import net.sourceforge.servestream.transport.TransportFactory;
import net.sourceforge.servestream.utils.AppearanceSettings;
import net.sourceforge.servestream.utils.MusicUtils;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Time shift: goes back in a broadcast and to live again, and goes on after a pause where it was.
 * What is heard is checked elsewhere, sample by sample (branch "windows", tests/run.py); here it
 * is the app around it: the bar, the card, the settings, the way to the other players.
 */
@RunWith(AndroidJUnit4.class)
public class TimeShiftTest {
    private static final String NAME = "타임시프트 Radio";
    private static final String[] LOOKS = {"light", "dark", "classic", "metro_dark", "metro_light", "eink", "eink_color"};

    private Context ctx;
    private Station station;
    private IMediaPlaybackService service;
    private ServiceConnection connection;

    /** /live.aac: a broadcast by the clock, no two frames of it the same. /file.mp3: a file with a length. */
    private static final class Station extends Thread {
        static final double FRAME = 1024 * 1000.0 / 22050; // milliseconds
        final ServerSocket socket;
        final java.util.List<byte[]> frames = new java.util.ArrayList<>();
        final byte[] file;
        final long start = SystemClock.elapsedRealtime() - 30000;
        final AtomicInteger listeners = new AtomicInteger();
        final AtomicInteger asked = new AtomicInteger();
        volatile boolean down; // hangs up on everybody

        Station(byte[] adts, byte[] file) throws Exception {
            this.file = file;
            for (int i = 0; i + 7 <= adts.length; ) {
                int n = (adts[i + 3] & 3) << 11 | (adts[i + 4] & 0xff) << 3 | (adts[i + 5] & 0xff) >> 5;
                if (n < 7 || i + n > adts.length) break;
                frames.add(java.util.Arrays.copyOfRange(adts, i, i + n));
                i += n;
            }
            socket = new ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"));
            setDaemon(true);
        }

        private int frameNow() {
            return (int) ((SystemClock.elapsedRealtime() - start) / FRAME);
        }

        String address(String path) {
            return "http://127.0.0.1:" + socket.getLocalPort() + path;
        }

        @Override
        public void run() {
            while (!socket.isClosed()) {
                try {
                    final Socket s = socket.accept();
                    Thread t = new Thread(new Runnable() {
                        public void run() {
                            try {
                                serve(s);
                            } catch (Exception ignored) {
                            } finally {
                                try {
                                    s.close();
                                } catch (Exception ignored) {
                                }
                            }
                        }
                    });
                    t.setDaemon(true);
                    t.start();
                } catch (Exception ignored) {
                }
            }
        }

        private void serve(Socket s) throws Exception {
            byte[] request = new byte[4096];
            int n = s.getInputStream().read(request);
            if (down || n <= 0) return;
            String text = new String(request, 0, n, "UTF-8");
            String path = text.split(" ")[1];
            asked.incrementAndGet();
            OutputStream out = s.getOutputStream();
            if (path.startsWith("/file")) {
                int from = 0;
                for (String line : text.split("\r\n")) {
                    if (line.toLowerCase(java.util.Locale.US).startsWith("range: bytes=")) {
                        from = Integer.parseInt(line.substring(13).split("-")[0].trim());
                    }
                }
                from = Math.min(from, file.length);
                out.write(((from > 0 ? "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + from + "-"
                        + (file.length - 1) + "/" + file.length + "\r\n" : "HTTP/1.1 200 OK\r\n")
                        + "Content-Type: audio/mpeg\r\nAccept-Ranges: bytes\r\nConnection: close\r\nContent-Length: "
                        + (file.length - from) + "\r\n\r\n").getBytes("UTF-8"));
                out.write(file, from, file.length - from);
                out.flush();
                return;
            }
            if (!path.startsWith("/live")) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".getBytes("UTF-8"));
                return;
            }
            out.write("HTTP/1.0 200 OK\r\nContent-Type: audio/aac\r\nicy-name: Test\r\n\r\n".getBytes("UTF-8"));
            if (text.startsWith("HEAD")) return;
            listeners.incrementAndGet();
            try {
                int next = frameNow() - 86; // four seconds at once
                while (!down) {
                    for (; next < frameNow(); next++) out.write(frames.get(next % frames.size()));
                    out.flush();
                    SystemClock.sleep(50);
                }
            } finally {
                listeners.decrementAndGet();
            }
        }
    }

    private static byte[] read(InputStream in) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bytes.write(buf, 0, n);
        in.close();
        return bytes.toByteArray();
    }

    private static byte[] asset(String name) throws Exception {
        return read(InstrumentationRegistry.getInstrumentation().getContext().getAssets().open(name));
    }

    private SharedPreferences preferences() {
        return PreferenceManager.getDefaultSharedPreferences(ctx);
    }

    @Before
    public void setUp() throws Exception {
        ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        preferences().edit().putBoolean(PreferenceConstants.TIME_SHIFT, true).commit();
        station = new Station(asset("sweep180.aac"), asset("tone10.mp3"));
        station.start();
        final CountDownLatch connected = new CountDownLatch(1);
        connection = new ServiceConnection() {
            public void onServiceConnected(ComponentName name, IBinder binder) {
                service = IMediaPlaybackService.Stub.asInterface(binder);
                connected.countDown();
            }

            public void onServiceDisconnected(ComponentName name) {
            }
        };
        assertTrue(ctx.bindService(new Intent(ctx, MediaPlaybackService.class), connection, Context.BIND_AUTO_CREATE));
        assertTrue("service did not connect", connected.await(30, TimeUnit.SECONDS));
    }

    @After
    public void tearDown() throws Exception {
        onMain(new Call() {
            public void run() throws Exception {
                service.stop();
            }
        });
        TimeShiftPlayer.sKeepForTest = 0;
        BackgroundPermission.sStrictPhoneForTest = false;
        preferences().edit().remove(PreferenceConstants.TIME_SHIFT).commit();
        SystemClock.sleep(1000);
        ctx.unbindService(connection);
        station.socket.close();
        for (RecordingStore.Recording r : RecordingStore.list(ctx)) {
            if (r.name.startsWith(NAME)) RecordingStore.delete(ctx, r);
        }
        StreamDatabase db = new StreamDatabase(ctx);
        for (UriBean u : db.getUris()) {
            if (NAME.equals(u.getNickname())) db.deleteUri(u);
        }
        db.close();
    }

    private interface Call {
        void run() throws Exception;
    }

    private static void onMain(final Call call) throws Exception {
        final Throwable[] error = new Throwable[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
            public void run() {
                try {
                    call.run();
                } catch (Throwable e) {
                    error[0] = e;
                }
            }
        });
        if (error[0] instanceof Error) throw (Error) error[0];
        if (error[0] != null) throw (Exception) error[0];
    }

    private interface Check {
        boolean ok() throws Exception;
    }

    private static void await(String what, long ms, Check check) throws Exception {
        long end = SystemClock.elapsedRealtime() + ms;
        while (SystemClock.elapsedRealtime() < end) {
            if (check.ok()) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("timed out: " + what);
    }

    /** (Before Android 7 there is no "cmd", and a command that is not there ends the test.) */
    private static String shell(String command) throws Exception {
        if (command.startsWith("cmd ") && android.os.Build.VERSION.SDK_INT < 24) return "";
        ParcelFileDescriptor pfd = InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .executeShellCommand(command);
        String said = new String(read(new FileInputStream(pfd.getFileDescriptor())), "UTF-8");
        pfd.close();
        return said;
    }

    private void shot(String name) throws Exception {
        SystemClock.sleep(1500);
        shell("screencap -p /sdcard/Download/" + name + ".png");
    }

    private Activity show(Class<?> screen) {
        return InstrumentationRegistry.getInstrumentation().startActivitySync(
                new Intent(ctx, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void theme(final String value) throws Exception {
        preferences().edit().putString(AppearanceSettings.KEY_THEME, value).commit();
        onMain(new Call() {
            public void run() {
                AppearanceSettings.applyTheme(value);
            }
        });
    }

    private void open(String address) throws Exception {
        final long[] list = MusicUtils.storeFile(ctx, address);
        assertEquals(1, list.length);
        onMain(new Call() {
            public void run() throws Exception {
                service.open(list, 0);
            }
        });
    }

    private void play(String path) throws Exception {
        String address = station.address(path);
        StreamDatabase db = new StreamDatabase(ctx);
        UriBean saved = TransportFactory.getTransport("http").createUri(Uri.parse(address));
        saved.setNickname(NAME);
        db.saveUri(saved);
        db.close();
        open(address);
        await(path + " plays", 40000, new Check() {
            public boolean ok() throws Exception {
                return service.isPlaying() && service.position() > 500;
            }
        });
    }

    private void awaitLimit(final long ms) throws Exception {
        await("the broadcast is kept", ms + 20000, new Check() {
            public boolean ok() throws Exception {
                return service.canShift() && service.shiftLimit() >= ms;
            }
        });
    }

    private void awaitBehind(String what, final long from, final long to) throws Exception {
        final long[] last = new long[1];
        try {
            await(what, 5000, new Check() {
                public boolean ok() throws Exception {
                    last[0] = service.shiftBehind();
                    return last[0] >= from && last[0] <= to;
                }
            });
        } catch (AssertionError e) {
            throw new AssertionError(what + ": " + last[0] + " ms behind instead of " + from + " to " + to
                    + ", of " + service.shiftLimit());
        }
    }

    private void press(final boolean play) throws Exception {
        onMain(new Call() {
            public void run() throws Exception {
                if (play) service.play(); else service.pause();
            }
        });
    }

    /* ---- the player ---- */

    private static int[] middle(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return new int[] {at[0] + v.getWidth() / 2, at[1] + v.getHeight() / 2};
    }

    private static int colour(Context screen, int attr) {
        TypedValue v = new TypedValue();
        assertTrue(screen.getTheme().resolveAttribute(attr, v, true));
        return v.resourceId != 0 ? androidx.core.content.ContextCompat.getColor(screen, v.resourceId) : v.data;
    }

    /** From one place of the bar to another, as a share of its length. */
    private void drag(View bar, double from, double to) throws Exception {
        int[] at = new int[2];
        bar.getLocationOnScreen(at);
        int left = at[0] + bar.getPaddingLeft();
        int length = bar.getWidth() - bar.getPaddingLeft() - bar.getPaddingRight();
        int y = at[1] + bar.getHeight() / 2;
        shell("input swipe " + (int) (left + length * from) + " " + y + " " + (int) (left + length * to) + " " + y + " 700");
    }

    /** The bar, the time and LIVE of a screen, whatever they are called there. */
    private void useBar(final String look, final Activity screen, int barId, int leftId, int rightId, String shot)
            throws Exception {
        final View bar = screen.findViewById(barId);
        final TextView left = screen.findViewById(leftId);
        final TextView right = screen.findViewById(rightId);
        final String live = screen.getString(R.string.metro_live);
        // (e-ink: white on a black badge)
        final int accent = look.startsWith("eink") ? 0xFFFFFFFF : colour(screen, androidx.appcompat.R.attr.colorPrimary);
        final int[] row = new int[1];
        await(look + ": LIVE is lit", 10000, new Check() {
            public boolean ok() {
                return bar.isShown() && bar.isEnabled() && live.contentEquals(right.getText())
                        && right.getCurrentTextColor() == accent;
            }
        });
        assertFalse(look + ": " + left.getText(), left.getText().toString().startsWith("-"));
        int[] at = new int[2];
        bar.getLocationOnScreen(at);
        row[0] = at[1];
        if (shot != null) shot(shot + "_live");

        // back, with a finger on the bar
        final long limit = service.shiftLimit();
        drag(bar, 0.97, 0.4);
        awaitBehind(look + ": dragged to 40 %", (long) (limit * 0.5), (long) (limit * 0.72));
        await(look + ": the time tells how far", 3000, new Check() {
            public boolean ok() {
                return left.getText().toString().startsWith("-0:") && right.getCurrentTextColor() != accent;
            }
        });
        assertEquals(look + ": what LIVE does", screen.getString(R.string.shift_back_to_live),
                String.valueOf(right.getContentDescription()));
        bar.getLocationOnScreen(at);
        assertEquals(look + ": the bar moved", row[0], at[1]);
        if (shot != null) shot(shot);

        // and to live again, with a finger that misses the word a little, and stays down while the bar is drawn again
        int[] word = middle(right);
        float dp = screen.getResources().getDisplayMetrics().density;
        String beside = " " + (int) (word[0] - right.getWidth() / 2 - 8 * dp) + " " + (int) (word[1] + right.getHeight() / 2 + 4 * dp);
        shell("input swipe" + beside + beside + " 350");
        awaitBehind(look + ": tapped beside LIVE", 0, 2999);
        await(look + ": LIVE is lit again", 3000, new Check() {
            public boolean ok() {
                return right.getCurrentTextColor() == accent && !left.getText().toString().startsWith("-");
            }
        });
        assertTrue(look + ": plays on", service.isPlaying());
    }

    /** Dragging the bar and tapping LIVE, in the player of every theme. */
    @Test
    public void barGoesBackAndToLive() throws Exception {
        play("/live.aac");
        assertTrue("LIVE from the beginning", service.shiftBehind() < 3000);
        awaitLimit(16000);
        try {
            for (String look : LOOKS) {
                theme(look);
                Activity player = show(MediaPlayerActivity.class);
                // (Metro has a place for LIVE alone, next to the name)
                useBar(look, player, R.id.seek_bar, R.id.position_text, look.startsWith("metro") ? R.id.metro_np_live : R.id.duration_text,
                        "shift_" + look);
                player.finish();
                SystemClock.sleep(800);
            }
        } finally {
            theme("light");
        }
    }

    /** The same on the now playing page of the Metro panorama. */
    @Test
    public void barOfTheMetroPanorama() throws Exception {
        try {
            for (final String look : new String[] {"metro_dark", "metro_light"}) {
                theme(look);
                play("/live.aac");
                final MainActivity main = (MainActivity) show(MainActivity.class);
                onMain(new Call() {
                    public void run() {
                        main.metroShow(1);
                    }
                });
                awaitLimit(16000);
                useBar(look + " panorama", main, R.id.metro_np_seek, R.id.metro_np_elapsed, R.id.metro_np_live,
                        "shift_pano_" + look);
                main.finish();
                SystemClock.sleep(800);
            }
        } finally {
            theme("light");
        }
    }

    /** The bar of a broadcast that is not kept: at its end, LIVE is lit, and a finger changes nothing. */
    private void lookAtBar(final String look, final Activity screen, int barId, int leftId, int rightId, String shot)
            throws Exception {
        final android.widget.SeekBar bar = screen.findViewById(barId);
        final TextView left = screen.findViewById(leftId);
        final TextView right = screen.findViewById(rightId);
        final String live = screen.getString(R.string.metro_live);
        final int accent = colour(screen, androidx.appcompat.R.attr.colorPrimary);
        final int grey = colour(bar.getContext(), com.google.android.material.R.attr.colorOnSurfaceVariant); // (the page has its own)
        final Check stands = new Check() {
            public boolean ok() {
                return bar.isShown() && bar.getWidth() > 0 && bar.getProgress() == bar.getMax() && right.isShown()
                        && bar.getThumbTintList() != null && bar.getThumbTintList().getDefaultColor() == grey
                        && live.contentEquals(right.getText()) && right.getCurrentTextColor() == accent
                        && !right.isClickable() && left.getText().toString().matches("\\d+:\\d\\d");
            }
        };
        await(look + ": the bar and LIVE", 10000, stands);
        float dp = screen.getResources().getDisplayMetrics().density;
        assertTrue(look + ": the bar is only " + bar.getWidth() / dp + " dp long", bar.getWidth() > 100 * dp);
        final android.graphics.Rect seen = new android.graphics.Rect();
        await(look + ": LIVE is cut off", 3000, new Check() { // (the page of the panorama may still slide in)
            public boolean ok() {
                return right.getGlobalVisibleRect(seen) && seen.width() == right.getWidth() && seen.height() == right.getHeight();
            }
        });
        if (shot != null) shot(shot);
        drag(bar, 0.97, 0.3);
        SystemClock.sleep(1000);
        assertTrue(look + ": a finger moved it", stands.ok());
        assertTrue(look + ": plays on", service.isPlaying());
        String time = left.getText().toString();
        SystemClock.sleep(2500);
        assertFalse(look + ": the time stands still at " + time, time.contentEquals(left.getText()));
        press(false);
        SystemClock.sleep(1500);
        assertTrue(look + ": gone while it is paused", stands.ok());
        press(true);
    }

    /** A file after it: the bar is that of the file again. */
    private void lookAtFile(final String look, final Activity screen, int barId, int rightId, final String text) throws Exception {
        final android.widget.SeekBar bar = screen.findViewById(barId);
        final TextView right = screen.findViewById(rightId);
        final int accent = colour(screen, androidx.appcompat.R.attr.colorPrimary);
        // (the thumb of Metro is grey for everything that plays)
        final int thumb = colour(bar.getContext(), com.google.android.material.R.attr.colorOnSurfaceVariant);
        open(station.address("/file.mp3"));
        try {
            await(look + ": the bar of a file", 15000, new Check() {
                public boolean ok() {
                    return bar.isShown() && bar.isEnabled() && bar.getProgress() < bar.getMax()
                            && bar.getThumbTintList().getDefaultColor() == thumb
                            && right.getText().toString().matches(text) && right.getCurrentTextColor() != accent
                            && (right.getTypeface() == null || !right.getTypeface().isBold());
                }
            });
        } catch (AssertionError e) {
            throw new AssertionError(e.getMessage() + ": " + bar.isEnabled() + " " + bar.getProgress() + " " + right.getText());
        }
    }

    /** Metro shows the bar of a broadcast with the time shift switched off, too (the owner's wish of 2026-12-27). */
    @Test
    public void metroShowsTheBarWithoutTimeShift() throws Exception {
        preferences().edit().putBoolean(PreferenceConstants.TIME_SHIFT, false).commit();
        // a phone upright, and lying on its side: there the row is short; and a foldable that is wide when it is closed
        String[][] screens = {null, {"1480x720", "320", "_side"}, {"1972x1248", "360", "_fold_side"}, {"1248x1972", "360", "_fold"},
                {"2448x1848", "360", "_open_side"}, {"1848x2448", "360", "_open"}};
        try {
            for (final String look : new String[] {"metro_dark", "metro_light"}) {
                for (String[] size : screens) {
                    if (size != null && look.equals("metro_light") && !size[2].equals("_side")) {
                        continue; // (the same layouts as in the dark look)
                    }
                    if (size != null) {
                        shell("wm size " + size[0]);
                        shell("wm density " + size[1]);
                        SystemClock.sleep(3000);
                    }
                    String on = look + (size == null ? "" : size[2].replace('_', ' '));
                    String shot = "live_" + look + (size == null ? "" : size[2]);
                    theme(look);
                    play("/live.aac");
                    assertFalse("is kept", service.canShift());
                    final MainActivity main = (MainActivity) show(MainActivity.class);
                    onMain(new Call() {
                        public void run() {
                            main.metroShow(1);
                        }
                    });
                    lookAtBar(on + ", now playing", main, R.id.metro_np_seek, R.id.metro_np_elapsed, R.id.metro_np_live, shot + "_pano");
                    lookAtFile(on + ", now playing", main, R.id.metro_np_seek, R.id.metro_np_remaining, "-0:0\\d|-0:10");
                    play("/live.aac");
                    Activity player = show(MediaPlayerActivity.class);
                    lookAtBar(on + ", player", player, R.id.seek_bar, R.id.position_text, R.id.metro_np_live, shot);
                    lookAtFile(on + ", player", player, R.id.seek_bar, R.id.duration_text, "-0:0\\d|-0:10");
                    player.finish();
                    main.finish();
                    SystemClock.sleep(800);
                    if (size != null) {
                        shell("wm size reset");
                        shell("wm density reset");
                        SystemClock.sleep(2000);
                    }
                }
            }
        } finally {
            shell("wm size reset");
            shell("wm density reset");
            theme("light");
        }
    }

    /* ---- the pause ---- */

    private Notification card() {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        Notification card = null;
        for (StatusBarNotification n : nm.getActiveNotifications()) {
            if (n.getId() == 4) continue; // the result of an earlier recording
            if (n.getId() == Integer.MAX_VALUE) continue; // Android's own, around all of the app (13 to 15)
            assertTrue("two cards, the other is " + n, card == null);
            card = n.getNotification();
        }
        return card;
    }

    private Notification.Action stopOn(Notification card) {
        for (Notification.Action action : card.actions) {
            if (ctx.getString(R.string.stop).contentEquals(action.title)) return action;
        }
        return null;
    }

    private String foreground() throws Exception {
        for (String line : shell("dumpsys activity services " + ctx.getPackageName()
                + "/.service.MediaPlaybackService").split("\n")) {
            if (line.contains("isForeground=")) return line.trim();
        }
        return "no foreground line";
    }

    /** After a pause it goes on where it was. Meanwhile it is received, the card tells so and can end it. */
    @Test
    public void pauseGoesOnWhereItWas() throws Exception {
        Assume.assumeTrue("cannot read the cards", android.os.Build.VERSION.SDK_INT >= 23);
        play("/live.aac");
        awaitLimit(5000);
        assertTrue("a stop button while it plays", stopOn(card()) == null);
        int asked = station.asked.get();

        press(false);
        SystemClock.sleep(3000);
        assertFalse(service.isPlaying());
        Notification card = card();
        assertNotNull("no card while it is received", card);
        assertTrue(String.valueOf(card.extras.getCharSequence(Notification.EXTRA_TEXT)),
                String.valueOf(card.extras.getCharSequence(Notification.EXTRA_TEXT)).contains(ctx.getString(R.string.shift_receiving)));
        assertNotNull("no stop button on the card", stopOn(card));
        String line = foreground();
        assertTrue(line, line.contains("isForeground=true"));
        if (android.os.Build.VERSION.SDK_INT >= 34) assertTrue(line, line.matches(".*types=(0x)?40000002\\b.*"));
        long heard = service.position();
        shell("cmd statusbar expand-notifications");
        shot("shift_card");
        shell("cmd statusbar collapse");
        SystemClock.sleep(4000);
        assertEquals("heard something while paused", heard, service.position());
        assertEquals("listeners at the station", 1, station.listeners.get());

        long behind = service.shiftBehind();
        press(true);
        await("goes on", 3000, new Check() {
            public boolean ok() throws Exception {
                return service.isPlaying() && service.position() > 500;
            }
        });
        SystemClock.sleep(1000);
        long now = service.shiftBehind();
        assertTrue("paused for " + behind + " ms, but " + now + " behind", behind > 7000 && Math.abs(now - behind) < 1500);
        long from = SystemClock.elapsedRealtime();
        heard = service.position();
        SystemClock.sleep(8000);
        long took = SystemClock.elapsedRealtime() - from;
        assertEquals("the pace of the sound", took, service.position() - heard, 700);
        assertEquals("the way to the broadcast", now, service.shiftBehind(), 700);
        assertEquals("the station was asked again", asked, station.asked.get());
        assertTrue("a stop button while it plays", stopOn(card()) == null);
        line = foreground();
        if (android.os.Build.VERSION.SDK_INT >= 34) assertTrue(line, line.matches(".*types=(0x)?0*2\\b.*"));

        // the stop button of the card: nothing more is received, and the card goes
        press(false);
        SystemClock.sleep(1500);
        stopOn(card()).actionIntent.send();
        await("the card goes", 5000, new Check() {
            public boolean ok() {
                return card() == null;
            }
        });
        await("nobody listens", 5000, new Check() {
            public boolean ok() {
                return station.listeners.get() == 0;
            }
        });
        assertFalse("still kept", service.canShift());
        // play opens the station again, live
        press(true);
        await("plays again", 20000, new Check() {
            public boolean ok() throws Exception {
                return service.isPlaying() && service.canShift() && service.position() > 500;
            }
        });
        assertTrue("live again", service.shiftBehind() < 3000);
    }

    /** When the card of the player was put up at last; 0: it is not there. */
    private long cardSince() {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        for (StatusBarNotification n : nm.getActiveNotifications()) {
            if (n.getId() == MediaPlaybackService.PLAYBACKSERVICE_STATUS) return n.getPostTime();
        }
        return 0;
    }

    /**
     * The card is swiped away, which Android 13 and later allow with everything that runs (a vivo phone, 2027-01-02):
     * while it plays it comes back. A broadcast that is paused and still received is let go.
     */
    @Test
    public void cardThatIsSwipedAway() throws Exception {
        Assume.assumeTrue("cannot read the cards", android.os.Build.VERSION.SDK_INT >= 23);
        play("/live.aac");
        awaitLimit(3000);
        final long since = cardSince();
        assertTrue("no card", since > 0);
        card().deleteIntent.send(); // what Android does then
        await("the card comes back", 5000, new Check() {
            public boolean ok() {
                return cardSince() > since;
            }
        });
        assertTrue("does not play on", service.isPlaying());
        String line = foreground();
        assertTrue(line, line.contains("isForeground=true"));

        press(false);
        SystemClock.sleep(2500);
        assertNotNull("no card while it is received", card());
        card().deleteIntent.send();
        await("the card goes", 5000, new Check() {
            public boolean ok() {
                return card() == null;
            }
        });
        await("nobody listens", 5000, new Check() {
            public boolean ok() {
                return station.listeners.get() == 0;
            }
        });
        SystemClock.sleep(1500);
        assertTrue("the card of what is paused came back", card() == null);
        press(true);
        await("plays again", 20000, new Check() {
            public boolean ok() throws Exception {
                return service.isPlaying() && service.position() > 500 && card() != null;
            }
        });
    }

    /** All that may be kept is there: the station is let go, and it goes on where it was all the same. */
    @Test
    public void longPauseLetsTheStationGo() throws Exception {
        TimeShiftPlayer.sKeepForTest = 12000;
        play("/live.aac");
        awaitLimit(3000);
        press(false);
        await("the station is let go", 110000, new Check() {
            public boolean ok() {
                return station.listeners.get() == 0;
            }
        });
        SystemClock.sleep(1500);
        assertTrue("nothing is kept any more", service.canShift());
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            assertNotNull("the card went", card());
            assertNotNull("no stop button", stopOn(card()));
            assertFalse("receives", String.valueOf(card().extras.getCharSequence(Notification.EXTRA_TEXT))
                    .contains(ctx.getString(R.string.shift_receiving)));
        }
        final long behind = service.shiftBehind();
        assertTrue(behind + " ms behind", behind > 60000);
        press(true);
        await("the station is asked again", 10000, new Check() {
            public boolean ok() {
                return station.listeners.get() == 1;
            }
        });
        SystemClock.sleep(1000);
        // not live: first comes what was kept, about twelve seconds of it
        assertTrue("does not go on where it was: " + service.shiftBehind(), service.shiftBehind() > 9000);
        long from = SystemClock.elapsedRealtime();
        long heard = service.position();
        SystemClock.sleep(18000);
        assertEquals("the pace of the sound, past the end of what was kept",
                SystemClock.elapsedRealtime() - from, service.position() - heard, 900);
        assertTrue("does not play on", service.isPlaying() && service.canShift());
    }

    /** The connection breaks off while he is behind: nobody hears it. */
    @Test
    public void breakWhileBehindIsNotHeard() throws Exception {
        play("/live.aac");
        awaitLimit(16000);
        onMain(new Call() {
            public void run() throws Exception {
                service.shiftTo(12000);
            }
        });
        awaitBehind("12 s behind", 11000, 13000);
        long from = SystemClock.elapsedRealtime();
        long heard = service.position();
        station.down = true;
        SystemClock.sleep(4000);
        station.down = false;
        SystemClock.sleep(5000);
        assertEquals("the pace of the sound", SystemClock.elapsedRealtime() - from, service.position() - heard, 900);
        assertTrue("is still kept", service.canShift() && service.isPlaying());
        assertEquals("listeners at the station", 1, station.listeners.get());
    }

    /** Whether the service holds its Wi-Fi lock. (dumpsys wifi lists the locks in another way with every Android.) */
    private boolean wifiLock() throws Exception {
        java.lang.reflect.Field field = service.getClass().getDeclaredField("mService");
        field.setAccessible(true);
        Object player = ((java.lang.ref.WeakReference<?>) field.get(service)).get();
        field = MediaPlaybackService.class.getDeclaredField("mConnectivityManager");
        field.setAccessible(true);
        return ((net.sourceforge.servestream.receiver.ConnectivityReceiver) field.get(player)).holdsWifiLock();
    }

    /** The setting "Keep Wi-Fi active": while something is received, also when it is paused, and only then. */
    @Test
    public void wifiStaysOnWhileItIsReceived() throws Exception {
        assertFalse("before", wifiLock());
        play("/live.aac");
        assertTrue("while it plays", wifiLock());
        press(false);
        SystemClock.sleep(1000);
        assertTrue("paused, and still received", wifiLock());
        onMain(new Call() {
            public void run() throws Exception {
                service.letGo();
            }
        });
        SystemClock.sleep(1000);
        assertFalse("let go", wifiLock());
        preferences().edit().putBoolean(PreferenceConstants.WIFI_LOCK, false).commit();
        try {
            press(true);
            await("plays again", 20000, new Check() {
                public boolean ok() throws Exception {
                    return service.isPlaying() && service.position() > 500;
                }
            });
            assertFalse("with the setting off", wifiLock());
            preferences().edit().putBoolean(PreferenceConstants.WIFI_LOCK, true).commit();
            SystemClock.sleep(1000);
            assertTrue("switched on while it plays", wifiLock());
        } finally {
            preferences().edit().remove(PreferenceConstants.WIFI_LOCK).commit();
        }
    }

    /* ---- what is no broadcast, and what does not work ---- */

    @Test
    public void filesAndTroubleGoToTheOtherPlayers() throws Exception {
        play("/file.mp3");
        assertTrue("a file has a length: " + service.duration(), service.duration() > 8000);
        assertFalse("a file is not kept", service.canShift());
        onMain(new Call() {
            public void run() throws Exception {
                service.seek(6000);
            }
        });
        await("goes to 6 s", 5000, new Check() {
            public boolean ok() throws Exception {
                return service.position() >= 5500;
            }
        });
        // a station that is not there: every player is asked, and nothing hangs
        open(station.address("/nothing.mp3"));
        SystemClock.sleep(15000);
        assertFalse(service.canShift());
        // and the next one plays as if nothing had been
        play("/live.aac");
        await("is kept", 5000, new Check() {
            public boolean ok() throws Exception {
                return service.canShift();
            }
        });
    }

    /** Recording is apart from what is heard: it goes on by the clock while he is behind, or paused. */
    @Test
    public void recordsWhileBehind() throws Exception {
        play("/live.aac");
        awaitLimit(12000);
        onMain(new Call() {
            public void run() throws Exception {
                service.shiftTo(9000);
                service.startRecording();
            }
        });
        await("the file starts to fill", 20000, new Check() {
            public boolean ok() throws Exception {
                return service.getRecordingStart() > 0;
            }
        });
        SystemClock.sleep(3000);
        press(false);
        SystemClock.sleep(3000);
        assertTrue("the recording ended with the pause", service.isRecording());
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            assertTrue("two stop buttons", stopOn(card()) == null);
        }
        press(true);
        SystemClock.sleep(2000);
        press(false);
        onMain(new Call() {
            public void run() throws Exception {
                service.stopRecording();
            }
        });
        await("the recording ends", 10000, new Check() {
            public boolean ok() throws Exception {
                return !service.isRecording();
            }
        });
        SystemClock.sleep(1000);
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            assertNotNull("the broadcast is still kept, and has no card", card());
            assertNotNull("no stop button after the recording", stopOn(card()));
        }
        boolean saved = false;
        for (RecordingStore.Recording r : RecordingStore.list(ctx)) {
            if (r.name.startsWith(NAME)) {
                saved = true;
                assertTrue("size " + r.size, r.size > 8000);
            }
        }
        assertTrue("not saved", saved);
        press(true);
        await("goes on", 3000, new Check() {
            public boolean ok() throws Exception {
                return service.isPlaying() && service.shiftBehind() > 9000;
            }
        });
    }

    /** Listens for so long. How much of the time nothing was heard, in ms. */
    private long silence(long ms) throws Exception {
        long from = SystemClock.elapsedRealtime();
        long heard = service.position();
        SystemClock.sleep(ms);
        return SystemClock.elapsedRealtime() - from - (service.position() - heard);
    }

    private void shift(final long ms) throws Exception {
        onMain(new Call() {
            public void run() throws Exception {
                service.shiftTo(ms);
            }
        });
        SystemClock.sleep(1000);
    }

    /** A real station, that smoke.sh names when it is asked to: live, back, a pause, and without a network for a while. */
    @Test
    public void realStation() throws Exception {
        android.os.Bundle arguments = InstrumentationRegistry.getArguments();
        String address = arguments.getString("station");
        Assume.assumeTrue(address != null);
        long began = SystemClock.elapsedRealtime();
        open(address);
        await("plays", 40000, new Check() {
            public boolean ok() throws Exception {
                return service.isPlaying() && service.position() > 0;
            }
        });
        StringBuilder said = new StringBuilder("first sound after " + (SystemClock.elapsedRealtime() - began) / 100 / 10.0 + " s");
        assertTrue("is not kept", service.canShift());
        SystemClock.sleep(1000);
        long[] quiet = new long[6];
        quiet[0] = silence(35000);
        long live = service.shiftBehind();
        shift(15000);
        long back = service.shiftBehind();
        quiet[1] = silence(8000);
        press(false);
        SystemClock.sleep(8000);
        press(true);
        SystemClock.sleep(1000);
        long paused = service.shiftBehind();
        quiet[2] = silence(6000);
        boolean cut = "1".equals(arguments.getString("cut"));
        if (cut) {
            shift(45000);
            long from = SystemClock.elapsedRealtime();
            long heard = service.position();
            try {
                shell("cmd connectivity airplane-mode enable");
                SystemClock.sleep(15000);
            } finally {
                shell("cmd connectivity airplane-mode disable");
            }
            SystemClock.sleep(24000);
            quiet[3] = SystemClock.elapsedRealtime() - from - (service.position() - heard);
        }
        shift(0);
        long again = service.shiftBehind();
        quiet[4] = silence(10000);
        said.append(", live ").append(live).append(", back ").append(back).append(", after 8 s of pause ").append(paused)
                .append(", live again ").append(again).append(" ms behind, kept ").append(service.shiftLimit() / 1000)
                .append(" s, silent for ").append(java.util.Arrays.toString(quiet)).append(" ms");
        android.os.Bundle told = new android.os.Bundle();
        told.putString("heard", said.toString());
        InstrumentationRegistry.getInstrumentation().sendStatus(0, told);
        for (long q : quiet) assertTrue(said.toString(), q < 1000);
        // (behind by a segment or two more than the pause: another server of the station answered, which is further on)
        assertTrue(said.toString(), live < 3000 && back > 13500 && back < 16500 && paused > back + 7000 && paused < back + 30000
                && again < 3000);
    }

    /* ---- the settings ---- */

    @Test
    public void settingCountsAtOnce() throws Exception {
        preferences().edit().putBoolean(PreferenceConstants.TIME_SHIFT, false).commit();
        play("/live.aac");
        assertFalse("is kept without the setting", service.canShift());
        for (final boolean on : new boolean[] {true, false}) {
            onMain(new Call() {
                public void run() {
                    preferences().edit().putBoolean(PreferenceConstants.TIME_SHIFT, on).commit();
                }
            });
            await("the setting counts: " + on, 30000, new Check() {
                public boolean ok() throws Exception {
                    return service.isPlaying() && service.canShift() == on && service.position() > 500;
                }
            });
            SystemClock.sleep(1500);
            assertEquals(on, service.canShift());
            assertEquals("listeners at the station", 1, station.listeners.get());
        }
        // switched off while a broadcast is paused: nothing more is received
        onMain(new Call() {
            public void run() {
                preferences().edit().putBoolean(PreferenceConstants.TIME_SHIFT, true).commit();
            }
        });
        await("kept again", 30000, new Check() {
            public boolean ok() throws Exception {
                return service.isPlaying() && service.canShift() && service.position() > 500;
            }
        });
        press(false);
        SystemClock.sleep(1000);
        onMain(new Call() {
            public void run() {
                preferences().edit().putBoolean(PreferenceConstants.TIME_SHIFT, false).commit();
            }
        });
        await("nobody listens", 5000, new Check() {
            public boolean ok() {
                return station.listeners.get() == 0;
            }
        });
    }

    private static android.preference.Preference preference(Activity settings, String key) {
        android.widget.ListView list = settings.findViewById(android.R.id.list);
        for (int i = 0; i < list.getAdapter().getCount(); i++) {
            Object item = list.getAdapter().getItem(i);
            if (item instanceof android.preference.Preference
                    && key.equals(((android.preference.Preference) item).getKey())) {
                list.setSelection(Math.max(0, i - 2));
                return (android.preference.Preference) item;
            }
        }
        return null;
    }

    /** The switch, in every theme; and on a phone that stops silent apps the question that goes with it. */
    @Test
    public void switchInTheSettings() throws Exception {
        final SharedPreferences.Editor clean = preferences().edit();
        for (String key : preferences().getAll().keySet()) {
            if (key.startsWith("recording_background")) clean.remove(key);
        }
        clean.putBoolean(PreferenceConstants.TIME_SHIFT, false).commit();
        shell("cmd deviceidle whitelist -" + ctx.getPackageName());
        try {
            for (final String look : LOOKS) {
                theme(look);
                final Activity settings = show(SettingsActivity.class);
                SystemClock.sleep(1500);
                onMain(new Call() {
                    public void run() {
                        assertNotNull(look + ": no switch", preference(settings, PreferenceConstants.TIME_SHIFT));
                    }
                });
                shot("shift_settings_" + look);
                settings.finish();
                SystemClock.sleep(600);
            }
            theme("metro_dark");
            // (Android 5 stops no app for its battery: nothing to ask)
            boolean[] phones = android.os.Build.VERSION.SDK_INT < 23 ? new boolean[] {false} : new boolean[] {false, true};
            for (final boolean strict : phones) {
                BackgroundPermission.sStrictPhoneForTest = strict;
                final Activity settings = show(SettingsActivity.class);
                SystemClock.sleep(1500);
                final View[] row = new View[1];
                onMain(new Call() {
                    public void run() {
                        preference(settings, PreferenceConstants.TIME_SHIFT);
                    }
                });
                SystemClock.sleep(800);
                onMain(new Call() {
                    public void run() {
                        android.widget.ListView list = settings.findViewById(android.R.id.list);
                        for (int i = 0; i < list.getChildCount(); i++) {
                            TextView title = list.getChildAt(i).findViewById(android.R.id.title);
                            if (title != null && settings.getString(R.string.pref_timeshift_title).contentEquals(title.getText())) {
                                row[0] = list.getChildAt(i);
                            }
                        }
                    }
                });
                assertNotNull("the row is not on the screen", row[0]);
                int[] at = middle(row[0]);
                shell("input tap " + at[0] + " " + at[1]);
                await("switched on", 5000, new Check() {
                    public boolean ok() {
                        return preferences().getBoolean(PreferenceConstants.TIME_SHIFT, false);
                    }
                });
                SystemClock.sleep(1000);
                assertEquals("asks on this phone: " + strict, strict, !settings.hasWindowFocus());
                if (strict) shot("shift_question");
                settings.finish();
                preferences().edit().putBoolean(PreferenceConstants.TIME_SHIFT, false).commit();
                SystemClock.sleep(600);
            }
        } finally {
            theme("light");
        }
    }
}
