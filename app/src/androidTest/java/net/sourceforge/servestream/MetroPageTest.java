package net.sourceforge.servestream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.activity.MainActivity;
import net.sourceforge.servestream.activity.MediaPlayerActivity;
import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.database.StreamDatabase;
import net.sourceforge.servestream.recorder.RecordingStore;
import net.sourceforge.servestream.service.IMediaPlaybackService;
import net.sourceforge.servestream.service.MediaPlaybackService;
import net.sourceforge.servestream.transport.TransportFactory;
import net.sourceforge.servestream.utils.AppearanceSettings;
import net.sourceforge.servestream.utils.MetroNowPlayingPlan;
import net.sourceforge.servestream.utils.MusicUtils;
import net.sourceforge.servestream.utils.StationImages;
import net.sourceforge.servestream.widgets.MetroNowPlayingLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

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
 * The "now playing" page of Metro as it is drawn, and its player, which stands in the same way: in the ten
 * windows of the design, each way and in both colours, with everything that can play. Where its parts go is worked out in MetroNowPlayingPlan, which has a
 * test of its own for thousands of windows; here it is what the phone makes of it: letters, colours, outlines,
 * and that turning the phone does not touch what plays or is recorded.
 */
@RunWith(AndroidJUnit4.class)
public class MetroPageTest {
    private static final String KOREA = "Radio Korea", SEOUL = "Radio Seoul AM 1650", LONG_KOREAN = "TBN 한국교통방송 경인 표준FM 100.5",
            LONG_ENGLISH = "The Best Of Classical Music And Jazz Around The Clock From Vienna", PLAIN = "극동방송 서울";

    private static final int[] ROUND = {R.id.prev_station_button, R.id.record_button, R.id.next_station_button,
            R.id.metro_np_prev, R.id.metro_np_play, R.id.metro_np_next};
    private static final int[] SIGNS = {R.id.metro_np_shuffle, R.id.metro_np_repeat, R.id.metro_np_queue};
    private static final int[] CORNERS = {0xFFD0208F, 0xFFE8B000, 0xFF20A040, 0xFF7030C0};

    /** The parts of the page, and what they are called in the player. */
    private static final int[][] IN_PLAYER = {{R.id.metro_np_title, R.id.trackname}, {R.id.metro_np_by, R.id.artist_and_album},
            {R.id.metro_np_art, R.id.pager}, {R.id.metro_np_shuffle, R.id.shuffle_button}, {R.id.metro_np_repeat, R.id.repeat_button},
            {R.id.metro_np_queue, R.id.metro_queue_button}, {R.id.metro_np_seek, R.id.seek_bar}, {R.id.metro_np_elapsed, R.id.position_text},
            {R.id.metro_np_remaining, R.id.duration_text}, {R.id.metro_np_queue_pos, R.id.track_number_text},
            {R.id.metro_np_prev, R.id.previous_button}, {R.id.metro_np_play, R.id.play_pause_button}, {R.id.metro_np_next, R.id.next_button}};

    private Context ctx;
    private Station station;
    private IMediaPlaybackService service;
    private ServiceConnection connection;
    private UiAutomation ui;

    /** /live...: ten seconds for ever, a little ahead of real time. /file.mp3: the same as a file with a length. */
    private static final class Station extends Thread {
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

    private static byte[] read(InputStream in) throws Exception {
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

    private void normal() throws Exception {
        ui.setRotation(UiAutomation.ROTATION_FREEZE_0);
        resized = false;
        shell("wm size reset");
        shell("wm density reset");
        shell("settings put system font_scale 1.0");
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

    private String shell(String command) throws Exception {
        ParcelFileDescriptor pfd = ui.executeShellCommand(command);
        String said = new String(read(new FileInputStream(pfd.getFileDescriptor())), "UTF-8");
        pfd.close();
        return said;
    }

    private void theme(final String value) throws Exception {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit().putString(AppearanceSettings.KEY_THEME, value).commit();
        onMain(new Call() {
            public void run() {
                AppearanceSettings.applyTheme(value);
            }
        });
    }

    /** A picture with a square of a colour of its own in each corner, which tells whether all of it is there. */
    private static byte[] logo(String text, int width, int height, int ground) {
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

    private void save(String name, String path, byte[] picture) throws Exception {
        StreamDatabase db = new StreamDatabase(ctx);
        UriBean u = TransportFactory.getTransport("http").createUri(Uri.parse(station.address(path)));
        u.setNickname(name);
        db.saveUri(u);
        for (UriBean saved : db.getUris()) {
            if (name.equals(saved.getNickname()) && picture != null) assertTrue(StationImages.saveBytes(ctx, saved.getId(), picture));
        }
        db.close();
    }

    private void play(final String... paths) throws Exception {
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
    private void playLocal() throws Exception {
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

    private void press(final boolean play) throws Exception {
        onMain(new Call() {
            public void run() throws Exception {
                if (play) service.play(); else service.pause();
            }
        });
    }

    /** The main screen with the page, opened anew. */
    private MainActivity open() throws Exception {
        final MainActivity main = (MainActivity) InstrumentationRegistry.getInstrumentation().startActivitySync(
                new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        onMain(new Call() {
            public void run() {
                main.metroShow(1);
            }
        });
        return main;
    }

    /** What is turned: the page, or the player. */
    private Class<? extends Activity> turned = MainActivity.class;

    /** The one that stands there now: a turn of the phone builds it anew. */
    private Activity now() {
        final Activity[] now = new Activity[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
            public void run() {
                for (Activity a : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)) {
                    if (a.getClass() == turned) now[0] = a;
                }
            }
        });
        return now[0];
    }

    /** The player, opened anew. */
    private MediaPlayerActivity openPlayer() {
        return (MediaPlayerActivity) InstrumentationRegistry.getInstrumentation().startActivitySync(
                new Intent(ctx, MediaPlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private static int is(Activity in, int part) {
        for (int i = 0; in instanceof MediaPlayerActivity && i < IN_PLAYER.length; i++) {
            if (IN_PLAYER[i][0] == part) return IN_PLAYER[i][1];
        }
        return part;
    }

    private static <T extends View> T part(Activity in, int part) {
        return in.findViewById(is(in, part));
    }

    private static MetroNowPlayingLayout page(Activity main) {
        return (MetroNowPlayingLayout) part(main, R.id.metro_np_title).getParent();
    }

    /** (A name in two lines has a break between two of its words.) */
    private static String text(Activity main, int id) {
        return ((TextView) part(main, id)).getText().toString().replace('\n', ' ');
    }

    /** The screen has been given another size. Before Android 9 a picture of it is another size again, with black edges. */
    private boolean resized;

    private void screen(String size, int density, float letters) throws Exception {
        resized = true;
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
    private Bitmap shot(String name, float density) throws Exception {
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

    // ---- what has to be right on every page

    private static boolean blue(int c) {
        int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
        return b - r > 30 && b - g > 12; // (the dark page is #0D1117 itself)
    }

    private static boolean red(int c) {
        int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
        return r - g > 60 && r - b > 50;
    }

    private static Rect place(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + v.getWidth(), at[1] + v.getHeight());
    }

    private static String id(View v) {
        return v.getResources().getResourceEntryName(v.getId());
    }

    /** All of it is there. Above the letters of the name its font has room that may lie outside of the page. */
    private static void whole(String on, View v, int above) {
        Rect seen = new Rect();
        boolean there = v.isShown() && v.getWidth() > 0 && v.getGlobalVisibleRect(seen);
        assertTrue(on + ": " + id(v) + " is not there", there);
        assertTrue(on + ": of " + id(v) + " (" + v.getWidth() + "x" + v.getHeight() + ") one sees " + seen.toShortString(),
                seen.width() == v.getWidth() && seen.height() >= v.getHeight() - above);
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            assertTrue(on + ": a line of " + id(v) + " is cut off", t.getLayout().getHeight() <= v.getHeight() + 2);
            if (v.getId() != R.id.metro_np_title && v.getId() != R.id.trackname) assertEquals(on + ": " + id(v) + " ends with dots", 0, t.getLayout().getEllipsisCount(0));
        }
    }

    /** Nothing of it has just been written anew and still waits for its place. */
    private static boolean settled(View v) {
        if (v.getVisibility() != View.VISIBLE) return true;
        if (v.isLayoutRequested() || v instanceof TextView && ((TextView) v).getLayout() == null) return false;
        for (int i = 0; v instanceof android.view.ViewGroup && i < ((android.view.ViewGroup) v).getChildCount(); i++) {
            if (!settled(((android.view.ViewGroup) v).getChildAt(i))) return false;
        }
        return true;
    }

    /** Looks at the page while it stands still. */
    private void look(String on, final Activity main, final Call call) throws Exception {
        final boolean[] done = new boolean[1];
        await(on + ": the page stands still", 5000, new Check() {
            public boolean ok() throws Exception {
                onMain(new Call() {
                    public void run() throws Exception {
                        if (!settled(page(main))) return;
                        call.run();
                        done[0] = true;
                    }
                });
                return done[0];
            }
        });
    }

    /**
     * @param also what else has to be there
     * @return what the page looks like, for the log
     */
    private String check(final String on, final Activity main, final boolean live, final boolean stations, final boolean low, final int... also)
            throws Exception {
        final String[] is = new String[1];
        look(on, main, new Call() {
            public void run() {
                is[0] = checkNow(on, main, live, stations, low);
                for (int part : also) whole(is[0], part(main, part), 0);
            }
        });
        return is[0];
    }

    private String checkNow(String on, Activity main, boolean live, boolean stations, boolean low) {
        MetroNowPlayingLayout page = page(main);
        MetroNowPlayingPlan plan = page.getPlan();
        float dp = page.getResources().getDisplayMetrics().density;
        String is = on + " (" + Math.round(page.getWidth() / dp) + "x" + Math.round(page.getHeight() / dp) + " dp, form " + plan.form
                + (plan.oneRow ? ", one row" : "") + ", picture " + Math.round(plan.picture.width / dp) + ", name " + Math.round(plan.nameSize / dp)
                + ", circles " + Math.round(plan.circles[3] / dp) + ")";
        TextView name = part(main, R.id.metro_np_title), sign = part(main, R.id.metro_np_live);
        View picture = part(main, R.id.metro_np_art), line = part(main, R.id.metro_np_seek);
        whole(is, name, Math.max(0, Math.round(name.getBaseline() - 0.8f * name.getTextSize())));
        assertTrue(is + ": the name has " + name.getLineCount() + " lines", name.getLineCount() <= 2);
        for (int part : new int[] {R.id.metro_np_art, R.id.metro_np_seek, R.id.metro_np_elapsed, R.id.metro_np_queue_pos}) whole(is, part(main, part), 0);
        assertEquals(is + ": LIVE", live, sign.isShown());
        if (live) {
            whole(is, sign, 0);
            assertEquals(is + ": LIVE is not at the end of the row", page.getWidth() - 16 * dp, sign.getRight(), 2);
            assertEquals(is + ": LIVE and the name do not stand on the same line", name.getTop() + name.getBaseline(), sign.getTop() + sign.getBaseline(), 1);
            assertTrue(is + ": the name reaches into LIVE", name.getRight() <= sign.getLeft());
        } else {
            assertEquals(is + ": the name does not use the room of LIVE", page.getWidth() - 16 * dp, name.getRight(), 2);
        }
        // the picture is a square, and the three signs stand right beside it
        assertEquals(is, picture.getWidth(), picture.getHeight());
        View shuffle = part(main, SIGNS[0]), repeat = part(main, SIGNS[1]), queue = part(main, SIGNS[2]);
        assertEquals(is + ": a gap beside the picture", picture.getRight(), shuffle.getLeft());
        assertTrue(is + ": shuffle, repeat, queue", shuffle.getBottom() <= repeat.getTop() && repeat.getBottom() <= queue.getTop() && repeat.getLeft() == shuffle.getLeft());
        for (int button : SIGNS) {
            View v = part(main, button);
            whole(is, v, 0);
            assertTrue(is + ": " + id(v) + " of " + v.getWidth() / dp + "x" + v.getHeight() / dp, v.getWidth() >= 48 * dp - 1 && v.getHeight() >= (low ? 40 : 48) * dp - 1);
        }
        for (int i = stations ? 0 : 3; i < ROUND.length; i++) {
            View v = part(main, ROUND[i]);
            whole(is, v, 0);
            assertTrue(is + ": " + id(v) + " of " + v.getWidth() / dp + "x" + v.getHeight() / dp, v.getWidth() >= 48 * dp - 1 && v.getHeight() >= 48 * dp - 1);
        }
        for (int i = 0; i < 3 && stations && !plan.oneRow; i++) {
            View above = part(main, ROUND[i]), below = part(main, ROUND[i + 3]);
            assertEquals(is + ": column " + i, above.getLeft() + above.getWidth() / 2f, below.getLeft() + below.getWidth() / 2f, 1.5);
            assertTrue(is + ": row 1 is not above row 2", above.getBottom() <= below.getTop() + 1);
        }
        assertTrue(is + ": the line is only " + line.getWidth() / dp + " dp", line.getWidth() - 24 * dp >= 46 * dp);
        Log.i("MetroPageTest", is);
        return is;
    }

    /** The colours on the screen: no blue on a button, red only where it records, whole outlines, nothing in them. */
    private void colours(String is, Activity main, Bitmap screen, boolean live, boolean stations, boolean dark) {
        if (screen == null) return;
        MetroNowPlayingPlan plan = page(main).getPlan();
        float dp = main.getResources().getDisplayMetrics().density;
        int ink = dark ? 0xFFFFFFFF : 0xFF121212, grey = dark ? 0xFFBBBBBB : 0xFF616161, ground = dark ? 0xFF0D1117 : 0xFFFAFAFA;
        for (int button : SIGNS) plain(is, part(main, button), screen, false);
        for (int i = stations ? 0 : 3; i < ROUND.length; i++) {
            View v = part(main, ROUND[i]);
            plain(is, v, screen, ROUND[i] == R.id.record_button);
            Rect at = place(v);
            float x = at.exactCenterX(), y = at.exactCenterY(), radius = plan.circles[i] / 2f;
            for (int angle = 0; angle < 360; angle += 30) {
                double turn = Math.toRadians(angle);
                boolean found = false;
                for (float r = radius - 3 * dp; r <= radius + 1; r += 0.5f) found |= near(screen, x + r * Math.cos(turn), y + r * Math.sin(turn), ink, 90);
                assertTrue(is + ": the outline of " + id(v) + " has a hole at " + angle + " degrees", found);
            }
            assertTrue(is + ": " + id(v) + " is filled", near(screen, x + radius * 0.54, y + radius * 0.54, ground, 8));
        }
        // the line is blue up to its thumb, and that is grey
        View bar = part(main, R.id.metro_np_seek);
        Rect at = place(bar);
        boolean thumb = false, drawn = false;
        for (int x = at.left; x < at.right; x++) {
            thumb |= near(screen, x, at.exactCenterY(), grey, 10);
            drawn |= blue(screen.getPixel(x, at.centerY()));
        }
        assertTrue(is + ": no grey thumb", thumb);
        assertTrue(is + ": no blue line", drawn);
        if (!live) return;
        at = place(part(main, R.id.metro_np_live));
        drawn = false;
        for (int x = at.left; x < at.right; x++) for (int y = at.top; y < at.bottom; y++) drawn |= blue(screen.getPixel(x, y));
        assertTrue(is + ": LIVE is not blue", drawn);
    }

    private static boolean near(Bitmap screen, double x, double y, int colour, int by) {
        int c = screen.getPixel((int) Math.round(Math.min(screen.getWidth() - 1, Math.max(0, x))), (int) Math.round(Math.min(screen.getHeight() - 1, Math.max(0, y))));
        return Math.abs(Color.red(c) - Color.red(colour)) <= by && Math.abs(Color.green(c) - Color.green(colour)) <= by
                && Math.abs(Color.blue(c) - Color.blue(colour)) <= by;
    }

    private static void plain(String is, View v, Bitmap screen, boolean record) {
        Rect at = place(v);
        int blue = 0, red = 0;
        for (int y = at.top; y < Math.min(at.bottom, screen.getHeight()); y++) {
            for (int x = at.left; x < Math.min(at.right, screen.getWidth()); x++) {
                int c = screen.getPixel(x, y);
                if (blue(c)) blue++;
                if (red(c)) red++;
            }
        }
        assertEquals(is + ": blue dots on " + id(v), 0, blue);
        assertTrue(is + ": " + red + " red dots on " + id(v), record == red > 20);
    }

    /** The four corners of the picture are there, where they belong when it is fitted into the square. */
    private void corners(String is, Activity main, Bitmap screen, int width, int height) {
        if (screen == null) return;
        Rect at = place(part(main, R.id.metro_np_art));
        float scale = (float) at.width() / Math.max(width, height), w = width * scale, h = height * scale, edge = Math.min(w, h) / 16;
        for (int i = 0; i < 4; i++) {
            float x = at.exactCenterX() + (i % 2 == 0 ? -w / 2 + edge : w / 2 - edge), y = at.exactCenterY() + (i < 2 ? -h / 2 + edge : h / 2 - edge);
            assertTrue(is + ": corner " + i + " of the picture is " + Integer.toHexString(screen.getPixel((int) x, (int) y)), near(screen, x, y, CORNERS[i], 24));
        }
    }

    private void await(final String on, final Activity main, final String name) throws Exception {
        await(on + ": the page with " + name, 10000, new Check() {
            public boolean ok() {
                return name.equals(text(main, R.id.metro_np_title)) && part(main, R.id.metro_np_seek).isShown()
                        && page(main).getPlan().picture.width > 0 && !page(main).isLayoutRequested()
                        && (main instanceof MainActivity || picture(main) != null || NO_PICTURE.contains(name));
            }
        });
    }

    private static final java.util.List<String> NO_PICTURE = java.util.Arrays.asList(LONG_ENGLISH, PLAIN);

    /** What the page of the player that is on the screen shows; null: there is no picture, or not yet. */
    private static Bitmap picture(Activity player) {
        android.view.ViewGroup pager = player.findViewById(R.id.pager);
        Rect seen = new Rect();
        for (int i = 0; i < pager.getChildCount(); i++) {
            View page = pager.getChildAt(i);
            if (!page.getGlobalVisibleRect(seen) || seen.width() <= pager.getWidth() / 2) continue;
            android.graphics.drawable.Drawable d = ((android.widget.ImageView) page.findViewById(R.id.album_art)).getDrawable();
            return d instanceof android.graphics.drawable.BitmapDrawable ? ((android.graphics.drawable.BitmapDrawable) d).getBitmap() : null;
        }
        return null;
    }

    // ---- the twenty windows of the design

    /** Dots, density, and what has this window. */
    private static final String[][] DESIGN = {{"1440x3168", "560", "01"}, {"1440x3120", "560", "02"}, {"1080x2340", "450", "03"}, {"720x1480", "320", "04"},
            {"1440x2304", "320", "05"}, {"1848x2960", "320", "06"}, {"1248x1972", "360", "07"}, {"1080x2520", "420", "08"}, {"1848x2448", "360", "09"},
            {"2256x2504", "420", "10"}};

    private void design(boolean turned, boolean player) throws Exception {
        StringBuilder wrong = new StringBuilder();
        play("/live1.mp3");
        for (String[] size : DESIGN) {
            String[] wh = size[0].split("x");
            int density = Integer.parseInt(size[1]), width = Integer.parseInt(wh[turned ? 1 : 0]), height = Integer.parseInt(wh[turned ? 0 : 1]);
            screen(width + "x" + height, density, 1);
            for (String look : new String[] {"metro_dark", "metro_light"}) {
                boolean dark = look.equals("metro_dark");
                String on = (player ? "player_" : "design_") + size[2] + (turned ? "_side" : "") + (dark ? "_dark" : "_light");
                theme(look);
                // as on the pictures of the design: dark plays, light waits
                play(dark ? "/live2.mp3" : "/live1.mp3");
                if (!dark) press(false);
                Activity main = player ? openPlayer() : open();
                try {
                    await(on, main, dark ? SEOUL : KOREA);
                    Bitmap screen = shot(on, density / 160f);
                    String is = check(on, main, true, true, height * 160 / density < 480);
                    float ratio = (float) width / height;
                    assertEquals(is + ": form", ratio <= 0.8f, page(main).getPlan().form == MetroNowPlayingPlan.UPRIGHT);
                    // (with the three buttons of the system below it, a phone of 360 dp on its side has less than 165 dp left)
                    if (player) {
                        // a window that is high has the big title, any other one a title in the bar
                        View title = main.findViewById(R.id.metro_header);
                        assertEquals(is + ": the title", !turned && height * 160 / density >= 660, title.isShown());
                    }
                    if (page(main).getHeight() >= 165 * density / 160) assertFalse(is + ": six in a row", page(main).getPlan().oneRow);
                    assertEquals(is, main.getString(dark ? R.string.pause : R.string.play), String.valueOf(part(main, R.id.metro_np_play).getContentDescription()));
                    colours(is, main, screen, true, true, dark);
                    corners(is, main, screen, dark ? 1000 : 600, dark ? 500 : 600);
                } catch (AssertionError e) {
                    wrong.append("\n").append(e.getMessage());
                }
                main.finish();
                SystemClock.sleep(400);
            }
        }
        assertEquals("", wrong.toString());
    }

    @Test
    public void designUpright() throws Exception {
        design(false, false);
    }

    @Test
    public void designOnItsSide() throws Exception {
        design(true, false);
    }

    @Test
    public void playerUpright() throws Exception {
        design(false, true);
    }

    @Test
    public void playerOnItsSide() throws Exception {
        design(true, true);
    }

    // ---- what can play, and large letters

    /** The owner's devices: vivo X300 Ultra, Galaxy Z Fold8 folded and open, Galaxy Tab S10 FE, Galaxy XCover 5. */
    private static final Object[][] OWNERS = {{"1440x3168", 560, 1f, "vivo"}, {"3168x1440", 560, 1f, "vivo_side"}, {"1248x1972", 360, 1f, "folded"},
            {"1972x1248", 360, 1f, "folded_side"}, {"1848x2448", 360, 1f, "open"}, {"2448x1848", 360, 1f, "open_side"}, {"1440x2304", 240, 1f, "tablet"},
            {"2304x1440", 240, 1f, "tablet_side"}, {"720x1480", 300, 1f, "xcover"}, {"1480x720", 300, 1f, "xcover_side"}};
    private static final Object[][] LETTERS = {{"1440x3168", 560, 1.3f, "vivo_13"}, {"1440x3168", 560, 2f, "vivo_20"}, {"2448x1848", 360, 2f, "open_side_20"}};

    @Test
    public void everythingThatPlays() throws Exception {
        everythingThatPlays(OWNERS, false);
    }

    @Test
    public void everythingThatPlaysInThePlayer() throws Exception {
        everythingThatPlays(OWNERS, true);
    }

    @Test
    public void largeLetters() throws Exception {
        everythingThatPlays(LETTERS, false);
        everythingThatPlays(LETTERS, true);
    }

    private void everythingThatPlays(Object[][] screens, boolean player) throws Exception {
        StringBuilder wrong = new StringBuilder();
        for (int i = 0; i < screens.length; i++) {
            final int density = (Integer) screens[i][1];
            screen((String) screens[i][0], density, (Float) screens[i][2]);
            boolean dark = (i % 2 == 0) != player, low = Integer.parseInt(((String) screens[i][0]).split("x")[1]) * 160 / density < 480;
            theme(dark ? "metro_dark" : "metro_light");
            Activity main = null;
            for (String what : new String[] {"korean", "english", "file", "queue", "local"}) {
                String on = (player ? "in_player_" : "plays_") + screens[i][3] + "_" + what;
                try {
                    final boolean local = what.equals("local"), file = what.equals("file") || local, queue = what.equals("queue");
                    if (local) playLocal(); else if (queue) play("/live3.mp3", "/live1.mp3", "/live2.mp3");
                    else play(what.equals("korean") ? "/live3.mp3" : file ? "/file.mp3" : "/live4.mp3");
                    if (file) press(false);
                    onMain(new Call() {
                        public void run() throws Exception {
                            if (file) service.seek(5000); // (of ten seconds)
                            service.setShuffleMode(queue || file ? MediaPlaybackService.SHUFFLE_ON : MediaPlaybackService.SHUFFLE_NONE);
                            service.setRepeatMode(queue ? MediaPlaybackService.REPEAT_CURRENT : file ? MediaPlaybackService.REPEAT_ALL : MediaPlaybackService.REPEAT_NONE);
                        }
                    });
                    if (main == null) main = player ? openPlayer() : open();
                    final Activity shown = main;
                    await(on + ": the position", 10000, new Check() {
                        public boolean ok() {
                            return text(shown, R.id.metro_np_queue_pos).equals(queue ? "1 / 3" : "1 / 1") && shown.findViewById(R.id.metro_np_live).isShown() != file
                                    && (!file || text(shown, R.id.metro_np_remaining).startsWith("-0:"));
                        }
                    });
                    if (!file) await(on, main, what.equals("english") ? LONG_ENGLISH : LONG_KOREAN);
                    SystemClock.sleep(600);
                    Bitmap screen = shot(on, density / 160f);
                    boolean stations = main.findViewById(R.id.record_button).getVisibility() != View.GONE;
                    // (a file on the network can be recorded; with one on the phone there is nothing to do)
                    assertEquals(on + ": the row with the stations", !local, stations);
                    // (a playlist is no single station: there is nothing to switch to)
                    assertEquals(on + ": station buttons", !file && !queue, main.findViewById(R.id.prev_station_button).isShown());
                    String is = !file ? check(on, main, true, !queue, low, R.id.record_button) : local ? check(on, main, false, false, low, R.id.metro_np_remaining)
                            : check(on, main, false, false, low, R.id.metro_np_remaining, R.id.record_button);
                    colours(is, main, screen, !file, !file && !queue, dark);
                    if (what.equals("korean")) corners(is, main, screen, 500, 800);
                    assertEquals(is, main.getString(queue || file ? R.string.shuffle_on_notif : R.string.shuffle_off_notif),
                            String.valueOf(part(main, R.id.metro_np_shuffle).getContentDescription()));
                    assertEquals(is, main.getString(queue ? R.string.repeat_current_notif : file ? R.string.repeat_all_notif : R.string.repeat_off_notif),
                            String.valueOf(part(main, R.id.metro_np_repeat).getContentDescription()));
                    // where a file plays there are three buttons and a lot of room: none of them is small
                    if (local && page(main).getPlan().form == MetroNowPlayingPlan.UPRIGHT && (Float) screens[i][2] == 1) {
                        assertTrue(is + ": small buttons", page(main).getPlan().circles[MetroNowPlayingPlan.NEXT] >= 50 * density / 160);
                    }
                } catch (AssertionError e) {
                    wrong.append("\n").append(e.getMessage());
                }
            }
            if (main != null) main.finish();
            SystemClock.sleep(400);
        }
        assertEquals("", wrong.toString());
    }

    // ---- pressed

    private void touch(int action, float x, float y, long down) {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        ui.injectInputEvent(e, true);
        e.recycle();
    }

    /** A button that is held down is darker or lighter, not blue; and the buttons do what they say. */
    @Test
    public void buttonsHaveNoBlueAndWork() throws Exception {
        buttons(false);
    }

    @Test
    public void buttonsOfThePlayer() throws Exception {
        buttons(true);
    }

    private void buttons(boolean player) throws Exception {
        for (String look : new String[] {"metro_dark", "metro_light"}) {
            theme(look);
            play("/live1.mp3");
            final Activity main = player ? openPlayer() : open();
            await(look, main, KOREA);
            SystemClock.sleep(800);
            for (int[] buttons : new int[][] {SIGNS, ROUND}) {
                for (int button : buttons) {
                    View v = part(main, button);
                    Rect at = place(v);
                    Bitmap before = ui.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false);
                    long down = SystemClock.uptimeMillis();
                    touch(MotionEvent.ACTION_DOWN, at.exactCenterX() + at.width() / 4f, at.exactCenterY(), down);
                    SystemClock.sleep(400);
                    Bitmap held = ui.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false);
                    touch(MotionEvent.ACTION_CANCEL, at.exactCenterX(), at.exactCenterY(), down);
                    plain(look + ", held", v, held, button == R.id.record_button);
                    int x = Math.round(at.exactCenterX() + at.width() * 0.27f), y = Math.round(at.exactCenterY() + at.height() * 0.2f);
                    assertFalse(look + ": " + id(v) + " does not show that it is held: " + Integer.toHexString(held.getPixel(x, y)),
                            before.getPixel(x, y) == held.getPixel(x, y));
                    SystemClock.sleep(300);
                }
            }
            assertEquals("a finger that was taken back did something", KOREA, text(main, R.id.metro_np_title));
            click(main, R.id.metro_np_shuffle);
            assertEquals(MediaPlaybackService.SHUFFLE_ON, service.getShuffleMode());
            click(main, R.id.metro_np_repeat);
            assertEquals(MediaPlaybackService.REPEAT_ALL, service.getRepeatMode());
            SystemClock.sleep(300);
            Bitmap on = shot((player ? "on_player_" : "on_") + look, main.getResources().getDisplayMetrics().density);
            colours(check(look + ", switched on", main, true, true, false), main, on, true, true, look.equals("metro_dark"));
            click(main, R.id.metro_np_repeat);
            assertEquals(MediaPlaybackService.REPEAT_CURRENT, service.getRepeatMode());
            click(main, R.id.metro_np_repeat);
            click(main, R.id.metro_np_shuffle);
            assertEquals(MediaPlaybackService.REPEAT_NONE, service.getRepeatMode());
            assertEquals(MediaPlaybackService.SHUFFLE_NONE, service.getShuffleMode());
            click(main, R.id.metro_np_play);
            await(look + ": pause", 3000, new Check() {
                public boolean ok() throws Exception {
                    return !service.isPlaying() && main.getString(R.string.play).contentEquals(part(main, R.id.metro_np_play).getContentDescription());
                }
            });
            click(main, R.id.next_station_button);
            await(look + ": the next station", 15000, new Check() {
                public boolean ok() throws Exception {
                    return service.isPlaying() && !KOREA.equals(text(main, R.id.metro_np_title)) && text(main, R.id.metro_np_title).length() > 0;
                }
            });
            click(main, R.id.prev_station_button);
            await(look, main, KOREA);
            main.finish();
            SystemClock.sleep(500);
        }
    }

    private static void click(final Activity main, final int button) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
            public void run() {
                part(main, button).performClick();
            }
        });
    }

    // ---- turning, folding and another theme while it records

    @Test
    public void turningTouchesNothing() throws Exception {
        turning();
    }

    @Test
    public void turningThePlayerTouchesNothing() throws Exception {
        turned = MediaPlayerActivity.class;
        turning();
    }

    private void turning() throws Exception {
        theme("metro_dark");
        play("/live1.mp3");
        onMain(new Call() {
            public void run() throws Exception {
                service.setShuffleMode(MediaPlaybackService.SHUFFLE_ON);
                service.setRepeatMode(MediaPlaybackService.REPEAT_ALL);
            }
        });
        if (turned == MainActivity.class) open(); else openPlayer();
        await("turning", now(), KOREA);
        click(now(), R.id.record_button);
        await("it records", 15000, new Check() {
            public boolean ok() throws Exception {
                return service.isRecording() && service.getRecordingStart() > 0;
            }
        });
        SystemClock.sleep(1000);
        final long start = service.getRecordingStart();
        int asked = station.asked.get();
        assertEquals("the player and the recording", 2, station.listeners.get());
        try {
            turn("on its side", start, asked);
            turn("upright", start, asked);
            turn("unfolded", start, asked);
            turn("unfolded, on its side", start, asked);
            turn("folded", start, asked);
            turn("light", start, asked);
            click(now(), R.id.record_button);
            await("the recording ends", 15000, new Check() {
                public boolean ok() throws Exception {
                    Activity main = now();
                    return !service.isRecording() && main != null && !main.findViewById(R.id.record_label).isShown();
                }
            });
            assertTrue("it plays on", service.isPlaying());
        } finally {
            Activity main = now();
            if (main != null) main.finish();
        }
    }

    /** (A method of its own: with a loop in the test itself Android 6 loses the list of the steps.) */
    private void turn(final String step, long start, int asked) throws Exception {
        long heard = service.position();
        long since = SystemClock.elapsedRealtime();
        if (step.equals("on its side") || step.equals("unfolded, on its side")) ui.setRotation(UiAutomation.ROTATION_FREEZE_90);
        if (step.equals("upright") || step.equals("folded")) ui.setRotation(UiAutomation.ROTATION_FREEZE_0);
        if (step.equals("unfolded")) {
            resized = true;
            shell("wm size 1848x2448");
            shell("wm density 360");
        }
        if (step.equals("folded")) shell("wm size 1248x1972");
        if (step.equals("light")) {
            theme("metro_light");
            final Activity before = now();
            onMain(new Call() {
                public void run() {
                    before.recreate();
                }
            });
        }
        SystemClock.sleep(2500);
        await(step + ": the page", 10000, new Check() {
            public boolean ok() {
                Activity main = now();
                return main != null && KOREA.equals(text(main, R.id.metro_np_title)) && main.findViewById(R.id.record_label).isShown()
                        && text(main, R.id.record_label).matches("REC +\\d+:\\d\\d");
            }
        });
        Activity main = now();
        await(step, main, KOREA);
        float density = main.getResources().getDisplayMetrics().density;
        String on = (turned == MainActivity.class ? "turned_" : "turned_player_") + step.replaceAll("[, ]+", "_");
        Bitmap screen = shot(on, density);
        assertTrue(step + ": the recording ended", service.isRecording());
        assertEquals(step + ": another recording", start, service.getRecordingStart());
        assertEquals(step + ": asked the station again", asked, station.asked.get());
        assertEquals(step + ": listeners", 2, station.listeners.get());
        long played = service.position() - heard, passed = SystemClock.elapsedRealtime() - since;
        assertTrue(step + ": played " + played + " ms in " + passed, service.isPlaying() && Math.abs(played - passed) < 1500);
        assertEquals(MediaPlaybackService.SHUFFLE_ON, service.getShuffleMode());
        assertEquals(MediaPlaybackService.REPEAT_ALL, service.getRepeatMode());
        assertEquals(1, service.getQueue().length);
        String is = check(on, main, true, true, step.equals("on its side"), R.id.record_label);
        colours(is, main, screen, true, true, !step.equals("light"));
        assertEquals(is, main.getString(R.string.shuffle_on_notif), String.valueOf(part(main, R.id.metro_np_shuffle).getContentDescription()));
        assertEquals(is, main.getString(R.string.repeat_all_notif), String.valueOf(part(main, R.id.metro_np_repeat).getContentDescription()));
        assertEquals(is, main.getString(R.string.recording_stop), String.valueOf(main.findViewById(R.id.record_button).getContentDescription()));
        assertEquals(is, main.getString(R.string.pause), String.valueOf(part(main, R.id.metro_np_play).getContentDescription()));
    }

    /** What a screen reader finds: every button once, with what it does and whether it is on. */
    @Test
    public void screenReader() throws Exception {
        screenReader(false);
    }

    @Test
    public void screenReaderInThePlayer() throws Exception {
        screenReader(true);
    }

    private void screenReader(boolean player) throws Exception {
        theme("metro_dark");
        play("/live1.mp3");
        Activity main = player ? openPlayer() : open();
        await("screen reader", main, KOREA);
        SystemClock.sleep(1000);
        if (android.os.Build.VERSION.SDK_INT < 28) shell("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS");
        final android.view.accessibility.AccessibilityNodeInfo[] root = new android.view.accessibility.AccessibilityNodeInfo[1];
        await("the window of the app", 10000, new Check() {
            public boolean ok() {
                root[0] = ui.getRootInActiveWindow();
                return root[0] != null && ctx.getPackageName().equals(String.valueOf(root[0].getPackageName()));
            }
        });
        android.view.accessibility.AccessibilityNodeInfo window = root[0];
        int[][] expected = {{R.id.metro_np_shuffle, R.string.shuffle_off_notif}, {R.id.metro_np_repeat, R.string.repeat_off_notif},
                {R.id.metro_np_queue, R.string.now_playing_label}, {R.id.prev_station_button, R.string.station_previous}, {R.id.record_button, R.string.record_start},
                {R.id.next_station_button, R.string.station_next}, {R.id.metro_np_prev, R.string.previous_action_title}, {R.id.metro_np_play, R.string.pause},
                {R.id.metro_np_next, R.string.next_action_title}};
        for (int[] button : expected) {
            String name = ctx.getResources().getResourceName(is(main, button[0]));
            java.util.List<android.view.accessibility.AccessibilityNodeInfo> found = window.findAccessibilityNodeInfosByViewId(name);
            assertEquals(name, 1, found.size());
            assertEquals(name, main.getString(button[1]), String.valueOf(found.get(0).getContentDescription()));
            assertTrue(name + " cannot be pressed", found.get(0).isClickable() && found.get(0).isEnabled());
            assertEquals(name + " has parts of its own", 0, found.get(0).getChildCount());
        }
        // (the picture says nothing, LIVE and the name say themselves)
        for (android.view.accessibility.AccessibilityNodeInfo picture : window.findAccessibilityNodeInfosByViewId(ctx.getResources().getResourceName(player ? R.id.album_art : R.id.metro_np_art))) {
            assertFalse("the picture is read out", android.os.Build.VERSION.SDK_INT >= 24 && picture.isImportantForAccessibility());
        }
        assertEquals(main.getString(R.string.metro_live), String.valueOf(
                window.findAccessibilityNodeInfosByViewId(ctx.getResources().getResourceName(R.id.metro_np_live)).get(0).getText()));
        main.finish();
    }

    /** In the player one can swipe the picture to what comes next in the queue; the name and the number follow. */
    @Test
    public void swipingThePicture() throws Exception {
        theme("metro_light");
        play("/live1.mp3", "/live2.mp3", "/live5.mp3");
        final Activity player = openPlayer();
        await("swiping", player, KOREA);
        assertEquals("1 / 3", text(player, R.id.metro_np_queue_pos));
        SystemClock.sleep(1000);
        swipe(player, true);
        await("the next one", player, SEOUL);
        assertEquals("2 / 3", text(player, R.id.metro_np_queue_pos));
        assertEquals(1, service.getQueuePosition());
        SystemClock.sleep(1000);
        Bitmap screen = shot("swiped", player.getResources().getDisplayMetrics().density);
        String is = check("swiped", player, true, false, false, R.id.record_button);
        corners(is, player, screen, 1000, 500);
        swipe(player, true);
        await("the last one, without a picture", player, PLAIN);
        SystemClock.sleep(1000);
        shot("swiped_no_picture", player.getResources().getDisplayMetrics().density);
        check("swiped to the last one", player, true, false, false, R.id.record_button);
        swipe(player, false);
        await("back", player, SEOUL);
        // beside the picture a swipe to the right leads back to the list
        Rect at = place(part(player, R.id.metro_np_title));
        shell("input swipe " + (at.left + at.width() / 4) + " " + at.centerY() + " " + (at.left + at.width() * 9 / 10) + " " + at.centerY() + " 150");
        await("closed", 5000, new Check() {
            public boolean ok() {
                return player.isFinishing() || player.isDestroyed();
            }
        });
        assertTrue("plays on", service.isPlaying());
    }

    private void swipe(Activity player, boolean on) throws Exception {
        Rect at = place(part(player, R.id.metro_np_art));
        int far = at.width() * 2 / 5, x = at.centerX();
        shell("input swipe " + (on ? x + far : x - far) + " " + at.centerY() + " " + (on ? x - far : x + far) + " " + at.centerY() + " 200");
    }
}
