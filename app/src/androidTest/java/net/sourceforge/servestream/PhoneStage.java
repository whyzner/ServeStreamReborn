package net.sourceforge.servestream;

import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.database.StreamDatabase;
import net.sourceforge.servestream.recorder.RecordingStore;
import net.sourceforge.servestream.service.IMediaPlaybackService;
import net.sourceforge.servestream.service.MediaPlaybackService;
import net.sourceforge.servestream.transport.TransportFactory;
import net.sourceforge.servestream.utils.AppearanceSettings;
import net.sourceforge.servestream.utils.MusicUtils;
import net.sourceforge.servestream.utils.StationImages;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What the tests that look at whole screens have in common: a radio station on the phone itself, five stations
 * with pictures in the list, screens of any size, and pictures of what is on them.
 */
abstract class PhoneStage {
    static final String KOREA = "Radio Korea", SEOUL = "Radio Seoul AM 1650", LONG_KOREAN = "TBN 한국교통방송 경인 표준FM 100.5",
            LONG_ENGLISH = "The Best Of Classical Music And Jazz Around The Clock From Vienna", PLAIN = "극동방송 서울";

    static final int[] CORNERS = {0xFFD0208F, 0xFFE8B000, 0xFF20A040, 0xFF7030C0};

    Context ctx;
    Station station;
    IMediaPlaybackService service;
    ServiceConnection connection;
    UiAutomation ui;

    /** /live...: ten seconds for ever, a little ahead of real time. /file.mp3: the same as a file with a length. */
    static final class Station extends Thread {
        final ServerSocket socket;
        final byte[] sound;
        final AtomicInteger asked = new AtomicInteger();
        final AtomicInteger listeners = new AtomicInteger();

        Station(byte[] sound) throws Exception {
            this.sound = sound;
            socket = new ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"));
            setDaemon(true);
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
            if (n <= 0) return;
            String text = new String(request, 0, n, "UTF-8"), path = text.split(" ")[1];
            OutputStream out = s.getOutputStream();
            if (path.startsWith("/file")) {
                int from = 0;
                for (String line : text.split("\r\n")) {
                    if (line.toLowerCase(Locale.US).startsWith("range: bytes=")) from = Integer.parseInt(line.substring(13).split("-")[0].trim());
                }
                from = Math.min(from, sound.length);
                out.write(((from > 0 ? "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + from + "-" + (sound.length - 1) + "/" + sound.length + "\r\n"
                        : "HTTP/1.1 200 OK\r\n") + "Content-Type: audio/mpeg\r\nAccept-Ranges: bytes\r\nConnection: close\r\nContent-Length: "
                        + (sound.length - from) + "\r\n\r\n").getBytes("UTF-8"));
                out.write(sound, from, sound.length - from);
                out.flush();
                return;
            }
            out.write("HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\nicy-name: Test\r\n\r\n".getBytes("UTF-8"));
            if (text.startsWith("HEAD")) return;
            asked.incrementAndGet();
            listeners.incrementAndGet();
            try {
                long start = SystemClock.elapsedRealtime(), sent = 0;
                int at = 0;
                while (true) {
                    int part = Math.min(4096, sound.length - at);
                    out.write(sound, at, part);
                    at = (at + part) % sound.length;
                    sent += part;
                    long ahead = sent / 16 - 5000 - (SystemClock.elapsedRealtime() - start); // 128 kbit/s
                    if (ahead > 0) SystemClock.sleep(ahead);
                }
            } finally {
                listeners.decrementAndGet();
            }
        }
    }

    static byte[] read(InputStream in) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bytes.write(buf, 0, n);
        in.close();
        return bytes.toByteArray();
    }

    @Before
    public void setUp() throws Exception {
        ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        station = new Station(read(InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("tone10.mp3")));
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
        save(KOREA, "/live1.mp3", logo("RADIO\nKOREA", 600, 600, 0xFF55B4E6));
        save(SEOUL, "/live2.mp3", logo("RADIO SEOUL", 1000, 500, 0xFFF2F2F2)); // twice as wide as high
        save(LONG_KOREAN, "/live3.mp3", logo("TBN", 500, 800, 0xFF103070)); // higher than wide
        save(LONG_ENGLISH, "/live4.mp3", null);
        save(PLAIN, "/live5.mp3", null);
    }

    @After
    public void tearDown() throws Exception {
        onMain(new Call() {
            public void run() throws Exception {
                service.stop();
                service.setShuffleMode(MediaPlaybackService.SHUFFLE_NONE);
                service.setRepeatMode(MediaPlaybackService.REPEAT_NONE);
            }
        });
        normal();
        theme("light");
        SystemClock.sleep(500);
        ctx.unbindService(connection);
        station.socket.close();
        new File(ctx.getFilesDir(), "page_test.mp3").delete();
        for (RecordingStore.Recording r : RecordingStore.list(ctx)) {
            if (r.name.startsWith(KOREA)) RecordingStore.delete(ctx, r);
        }
        StreamDatabase db = new StreamDatabase(ctx);
        for (UriBean u : db.getUris()) {
            if (String.valueOf(u.getUri()).contains("127.0.0.1")) {
                StationImages.delete(ctx, u.getId());
                db.deleteUri(u);
            }
        }
        db.close();
    }

    void normal() throws Exception {
        ui.setRotation(UiAutomation.ROTATION_FREEZE_0);
        resized = false;
        shell("wm size reset");
        shell("wm density reset");
        shell("settings put system font_scale 1.0");
    }

    interface Call {
        void run() throws Exception;
    }

    static void onMain(final Call call) throws Exception {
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

    interface Check {
        boolean ok() throws Exception;
    }

    static void await(String what, long ms, Check check) throws Exception {
        long end = SystemClock.elapsedRealtime() + ms;
        while (SystemClock.elapsedRealtime() < end) {
            if (check.ok()) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("timed out: " + what);
    }

    String shell(String command) throws Exception {
        ParcelFileDescriptor pfd = ui.executeShellCommand(command);
        String said = new String(read(new FileInputStream(pfd.getFileDescriptor())), "UTF-8");
        pfd.close();
        return said;
    }

    void theme(final String value) throws Exception {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit().putString(AppearanceSettings.KEY_THEME, value).commit();
        onMain(new Call() {
            public void run() {
                AppearanceSettings.applyTheme(value);
            }
        });
    }

    /** A picture with a square of a colour of its own in each corner, which tells whether all of it is there. */
    static byte[] logo(String text, int width, int height, int ground) {
        Bitmap b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(ground);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int edge = Math.min(width, height) / 8;
        for (int i = 0; i < 4; i++) {
            p.setColor(CORNERS[i]);
            int x = i % 2 == 0 ? 0 : width - edge, y = i < 2 ? 0 : height - edge;
            c.drawRect(x, y, x + edge, y + edge, p);
        }
        p.setColor(ground == 0xFFF2F2F2 ? 0xFFC02020 : 0xFFFFFFFF);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(width / 6f);
        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) c.drawText(lines[i], width / 2f, height / 2f + (i - lines.length / 2f + 0.8f) * p.getTextSize(), p);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, out);
        return out.toByteArray();
    }

    void save(String name, String path, byte[] picture) throws Exception {
        StreamDatabase db = new StreamDatabase(ctx);
        UriBean u = TransportFactory.getTransport("http").createUri(Uri.parse(station.address(path)));
        u.setNickname(name);
        db.saveUri(u);
        for (UriBean saved : db.getUris()) {
            if (name.equals(saved.getNickname()) && picture != null) assertTrue(StationImages.saveBytes(ctx, saved.getId(), picture));
        }
        db.close();
    }

    void play(final String... paths) throws Exception {
        final long[] list = new long[paths.length];
        for (int i = 0; i < paths.length; i++) {
            long[] stored = MusicUtils.storeFile(ctx, station.address(paths[i]));
            assertTrue("could not store " + paths[i], stored != null && stored.length == 1);
            list[i] = stored[0];
        }
        onMain(new Call() {
            public void run() throws Exception {
                service.open(list, 0);
            }
        });
        await("plays " + paths[0], 20000, new Check() {
            public boolean ok() throws Exception {
                return service.isPlaying() && service.position() > 300;
            }
        });
    }

    /** A file on the phone, as a recording is. */
    void playLocal() throws Exception {
        File file = new File(ctx.getFilesDir(), "page_test.mp3");
        FileOutputStream out = new FileOutputStream(file);
        out.write(station.sound);
        out.close();
        final long[] list = MusicUtils.storeFile(ctx, "file://" + file.getAbsolutePath());
        onMain(new Call() {
            public void run() throws Exception {
                service.open(list, 0);
            }
        });
        await("plays a file on the phone", 20000, new Check() {
            public boolean ok() throws Exception {
                return service.isPlaying() && service.position() > 300;
            }
        });
    }

    void press(final boolean play) throws Exception {
        onMain(new Call() {
            public void run() throws Exception {
                if (play) service.play(); else service.pause();
            }
        });
    }

    // ---- keys

    void send(int action, int key) throws Exception {
        long now = SystemClock.uptimeMillis();
        assertTrue("could not press a key", ui.injectInputEvent(new KeyEvent(now, now, action, key, 0,
                key == KeyEvent.KEYCODE_ALT_LEFT && action == KeyEvent.ACTION_DOWN ? KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON : 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD), true));
    }

    /** Presses a key and lets it go, the way it comes from a keyboard: Android, the keyboard of the screen and the app get it in turn. */
    void key(int key) throws Exception {
        send(KeyEvent.ACTION_DOWN, key);
        send(KeyEvent.ACTION_UP, key);
        SystemClock.sleep(150);
    }

    void type(String letters) throws Exception {
        for (char c : letters.toCharArray()) key(KeyEvent.KEYCODE_A + c - 'a');
    }

    /** The screen of the app that is in front. */
    static Activity front() {
        final Activity[] now = new Activity[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
            public void run() {
                for (Activity a : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)) now[0] = a;
            }
        });
        return now[0];
    }

    /** The screen has been given another size. Before Android 9 a picture of it is another size again, with black edges. */
    boolean resized;

    void screen(String size, int density, float letters) throws Exception {
        resized = true;
        String[] dots = size.split("x");
        if (dots[0].equals(dots[1]) && android.os.Build.VERSION.SDK_INT < 35) {
            // (an Android with a camera in its screen fails at one that is exactly square)
            size = dots[0] + "x" + (Integer.parseInt(dots[1]) + 1);
        }
        shell("wm size " + size);
        shell("wm density " + density);
        shell("settings put system font_scale " + letters);
        SystemClock.sleep(2500);
    }

    /**
     * What is on the screen, for the eye: one and a half dots for a dp, as a picture of a phone is looked at.
     *
     * @return the picture for the checks, or null where its dots are not those of the page
     */
    Bitmap shot(String name, float density) throws Exception {
        boolean old = android.os.Build.VERSION.SDK_INT < 28;
        if (old) shell("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS"); // ("Pixel Launcher has stopped")
        SystemClock.sleep(600);
        Bitmap seen = ui.takeScreenshot();
        if (seen == null && old) return null;
        Bitmap screen = seen.copy(Bitmap.Config.ARGB_8888, false);
        float scale = Math.min(1, 1.5f / density);
        Bitmap small = Bitmap.createScaledBitmap(screen, Math.round(screen.getWidth() * scale), Math.round(screen.getHeight() * scale), true);
        File file = new File(ctx.getExternalFilesDir(null), name + ".png");
        FileOutputStream out = new FileOutputStream(file);
        small.compress(Bitmap.CompressFormat.PNG, 100, out);
        out.close();
        shell("cp " + file.getAbsolutePath() + " /sdcard/Download/" + name + ".png");
        return old && resized ? null : screen;
    }
}
