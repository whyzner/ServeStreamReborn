package net.sourceforge.servestream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.preference.PreferenceManager;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.activity.MediaPlayerActivity;
import net.sourceforge.servestream.activity.RecordingsActivity;
import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.database.StreamDatabase;
import net.sourceforge.servestream.preference.PreferenceConstants;
import net.sourceforge.servestream.recorder.BackgroundPermission;
import net.sourceforge.servestream.recorder.RecordingStore;
import net.sourceforge.servestream.recorder.RecordingStore.Recording;
import net.sourceforge.servestream.service.IMediaPlaybackService;
import net.sourceforge.servestream.service.MediaPlaybackService;
import net.sourceforge.servestream.transport.TransportFactory;
import net.sourceforge.servestream.utils.MusicUtils;
import net.sourceforge.servestream.utils.StationImages;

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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32;

/** Records an endless local MP3 broadcast and plays the recording back. */
@RunWith(AndroidJUnit4.class)
public class RecorderTest {
    private static final String NAME = "녹음 시험 Radio";

    private Context ctx;
    private Broadcast server;
    private IMediaPlaybackService service;
    private ServiceConnection connection;

    /** Sends the same ten seconds for ever, a little ahead of real time, like a radio server. */
    private static final class Broadcast extends Thread {
        final ServerSocket socket;
        final byte[] sound;

        Broadcast(byte[] sound) throws Exception {
            this.sound = sound;
            socket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
            setDaemon(true);
        }

        @Override
        public void run() {
            while (!socket.isClosed()) {
                try {
                    final Socket s = socket.accept();
                    Thread t = new Thread(new Runnable() {
                        public void run() {
                            serve(s);
                        }
                    });
                    t.setDaemon(true);
                    t.start();
                } catch (Exception ignored) {
                }
            }
        }

        private void serve(Socket s) {
            try {
                s.getInputStream().read(new byte[4096]);
                OutputStream out = s.getOutputStream();
                out.write("HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\nicy-name: Test\r\n\r\n".getBytes("UTF-8"));
                long start = SystemClock.elapsedRealtime();
                long sent = 0;
                int pos = 0;
                while (true) {
                    int n = Math.min(4096, sound.length - pos);
                    out.write(sound, pos, n);
                    pos = (pos + n) % sound.length;
                    sent += n;
                    // 128 kbit/s = 16 bytes a millisecond, five seconds ahead
                    long ahead = sent / 16 - 5000 - (SystemClock.elapsedRealtime() - start);
                    if (ahead > 0) SystemClock.sleep(ahead);
                }
            } catch (Exception ignored) {
            } finally {
                try {
                    s.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * A station like SBS: its address answers with a line of text that names the stream, with a
     * token that can run out, and the stream is an HLS playlist, live by the clock. /ice is the
     * same broadcast from a radio server. No two frames are the same, so a recording tells which
     * of them it holds.
     */
    private static final class Station extends Thread {
        static final int FRAMES = 43; // in a segment, two seconds
        static final int SEGMENTS = 12; // in the playlist
        static final double FRAME = 1024 * 1000.0 / 22050; // milliseconds
        final ServerSocket socket;
        final List<byte[]> frames;
        final Map<Long, Integer> places = new HashMap<>();
        final long start = SystemClock.elapsedRealtime() - 30000;
        final AtomicInteger asked = new AtomicInteger();
        volatile int token = 1; // the others have run out
        volatile boolean down;  // hangs up on everybody
        volatile boolean full;  // no new listeners

        Station(byte[] sound) throws Exception {
            frames = split(sound);
            for (int i = 0; i < frames.size(); i++) places.put(sum(frames.get(i)), i);
            assertEquals("frames that are the same", frames.size(), places.size());
            socket = new ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"));
            setDaemon(true);
        }

        static List<byte[]> split(byte[] adts) {
            List<byte[]> all = new ArrayList<>();
            for (int i = 0; i + 7 <= adts.length; ) {
                assertTrue("no frame at " + i, (adts[i] & 0xff) == 0xff && (adts[i + 1] & 0xf0) == 0xf0);
                int n = (adts[i + 3] & 3) << 11 | (adts[i + 4] & 0xff) << 3 | (adts[i + 5] & 0xff) >> 5;
                if (i + n > adts.length) break;
                all.add(java.util.Arrays.copyOfRange(adts, i, i + n));
                i += n;
            }
            return all;
        }

        static long sum(byte[] frame) {
            CRC32 crc = new CRC32();
            crc.update(frame, 7, frame.length - 7);
            return crc.getValue();
        }

        String address(String path) {
            return "http://127.0.0.1:" + socket.getLocalPort() + path;
        }

        private int frameNow() {
            return (int) ((SystemClock.elapsedRealtime() - start) / FRAME);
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
            String path = new String(request, 0, n, "UTF-8").split(" ")[1];
            OutputStream out = s.getOutputStream();
            if (path.startsWith("/api")) {
                asked.incrementAndGet();
                reply(out, "200 OK", "text/html;charset=UTF-8",
                        (address("/t/" + token + "/playlist.m3u8") + "\n").getBytes("UTF-8"));
            } else if (full) {
                reply(out, "404 Not Found", "text/plain", new byte[0]);
            } else if (path.startsWith("/ice")) {
                out.write("HTTP/1.0 200 OK\r\nContent-Type: audio/aac\r\nicy-name: Test\r\n\r\n".getBytes("UTF-8"));
                int next = frameNow() - 86; // four seconds at once
                while (!down) {
                    for (; next < frameNow(); next++) out.write(frames.get(next % frames.size()));
                    out.flush();
                    SystemClock.sleep(50);
                }
            } else if (!path.startsWith("/t/" + token + "/")) {
                reply(out, "403 Forbidden", "text/plain", new byte[0]);
            } else if (path.endsWith(".m3u8")) {
                int last = frameNow() / FRAMES - 1;
                StringBuilder list = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n"
                        + "#EXT-X-MEDIA-SEQUENCE:" + (last - SEGMENTS + 1) + "\n");
                for (int i = last - SEGMENTS + 1; i <= last; i++) list.append("#EXTINF:1.997,\n").append(i).append(".aac\n");
                reply(out, "200 OK", "application/vnd.apple.mpegurl", list.toString().getBytes("UTF-8"));
            } else {
                int segment = Integer.parseInt(path.substring(path.lastIndexOf('/') + 1, path.lastIndexOf('.')));
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                // where the segment is in the broadcast, as an ID3 tag (90 kHz)
                byte[] owner = "com.apple.streaming.transportStreamTimestamp\0".getBytes("UTF-8");
                body.write(new byte[] {'I', 'D', '3', 4, 0, 0, 0, 0, 0, (byte) (owner.length + 18),
                        'P', 'R', 'I', 'V', 0, 0, 0, (byte) (owner.length + 8), 0, 0});
                body.write(owner);
                body.write(java.nio.ByteBuffer.allocate(8).putLong(Math.round(segment * FRAMES * FRAME * 90)).array());
                for (int i = 0; i < FRAMES; i++) body.write(frames.get((segment * FRAMES + i) % frames.size()));
                reply(out, "200 OK", "audio/aac", body.toByteArray());
            }
        }

        private static void reply(OutputStream out, String status, String type, byte[] body) throws Exception {
            out.write(("HTTP/1.0 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
                    + "\r\n\r\n").getBytes("UTF-8"));
            out.write(body);
            out.flush();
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

    @Before
    public void setUp() throws Exception {
        ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        server = new Broadcast(asset("tone10.mp3"));
        server.start();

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
        storage(RecordingStore.INTERNAL);
        onMain(new Call() {
            public void run() throws Exception {
                service.stop();
            }
        });
        SystemClock.sleep(1000);
        ctx.unbindService(connection);
        server.socket.close();
        for (Recording r : RecordingStore.list(ctx)) {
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
        final Exception[] error = new Exception[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
            public void run() {
                try {
                    call.run();
                } catch (Exception e) {
                    error[0] = e;
                }
            }
        });
        if (error[0] != null) throw error[0];
    }

    private interface Check {
        boolean ok() throws Exception;
    }

    private static void await(String what, long ms, Check check) throws Exception {
        long end = SystemClock.elapsedRealtime() + ms;
        while (SystemClock.elapsedRealtime() < end) {
            if (check.ok()) return;
            SystemClock.sleep(200);
        }
        throw new AssertionError("timed out: " + what);
    }

    private void storage(String where) {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit()
                .putString(PreferenceConstants.RECORDING_STORAGE, where).commit();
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

    private void playBroadcast() throws Exception {
        play("http://127.0.0.1:" + server.socket.getLocalPort() + "/live.mp3");
    }

    private void play(String address) throws Exception {
        StreamDatabase db = new StreamDatabase(ctx);
        UriBean station = TransportFactory.getTransport(Uri.parse(address).getScheme()).createUri(Uri.parse(address));
        station.setNickname(NAME);
        db.saveUri(station);
        db.close();
        open(address);
        await("the broadcast plays", 40000, new Check() {
            public boolean ok() throws Exception {
                return service.isPlaying() && service.position() > 500;
            }
        });
    }

    private void startRecording() throws Exception {
        assertTrue(service.canRecord());
        onMain(new Call() {
            public void run() throws Exception {
                service.startRecording();
            }
        });
        await("the file starts to fill", 40000, new Check() {
            public boolean ok() throws Exception {
                return service.getRecordingStart() > 0;
            }
        });
    }

    private void awaitEnd() throws Exception {
        await("the recording ends", 10000, new Check() {
            public boolean ok() throws Exception {
                return !service.isRecording();
            }
        });
    }

    private Recording newest() {
        for (Recording r : RecordingStore.list(ctx)) {
            if (r.name.startsWith(NAME)) return r;
        }
        return null;
    }

    private void shot(String name) throws Exception {
        SystemClock.sleep(2000);
        shell("screencap -p /sdcard/Download/" + name + ".png");
    }

    private static String shell(String command) throws Exception {
        ParcelFileDescriptor pfd = InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .executeShellCommand(command);
        FileInputStream in = new FileInputStream(pfd.getFileDescriptor());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        pfd.close();
        return out.toString("UTF-8");
    }

    private Activity show(Class<?> screen) {
        return InstrumentationRegistry.getInstrumentation().startActivitySync(
                new Intent(ctx, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void recordAndCheck(boolean sd) throws Exception {
        playBroadcast();
        startRecording();
        Activity player = show(MediaPlayerActivity.class);
        shot(sd ? "recording_player_sd" : "recording_player");
        player.finish();
        SystemClock.sleep(3000);
        // one card for the player and the recording, with a stop button
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            int cards = 0;
            boolean stop = false;
            for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) {
                if (n.getId() == 4) continue; // the result of an earlier recording
                if (n.getId() == Integer.MAX_VALUE) continue; // Android's own, around all of the app (13 to 15)
                cards++;
                if (n.getNotification().actions == null) continue;
                for (android.app.Notification.Action action : n.getNotification().actions) {
                    stop |= ctx.getString(R.string.recording_stop).contentEquals(action.title);
                }
            }
            assertEquals("notifications while recording", 1, cards);
            assertTrue("no stop button on the card", stop);
        }
        // pausing the player does not end the recording
        onMain(new Call() {
            public void run() throws Exception {
                service.pause();
            }
        });
        SystemClock.sleep(3000);
        assertTrue("the recording ended when the player was paused", service.isRecording());
        onMain(new Call() {
            public void run() throws Exception {
                service.stopRecording();
            }
        });
        awaitEnd();

        final Recording r = newest();
        assertNotNull("the recording is not in the list", r);
        assertTrue(r.name, r.name.endsWith(".mp3"));
        assertTrue("size " + r.size, r.size > 6000 * 16);
        assertEquals("storage", sd ? RecordingStore.SD_CARD : RecordingStore.INTERNAL, r.storage);
        Activity list = show(RecordingsActivity.class);
        shot(sd ? "recordings_sd" : "recordings_list");
        list.finish();

        open(r.playUri());
        await("the recording plays", 20000, new Check() {
            public boolean ok() throws Exception {
                return service.isPlaying() && service.position() > 500 && service.duration() > 5000;
            }
        });
        assertFalse("a file must not offer recording", service.canRecord());

        assertTrue("delete", RecordingStore.delete(ctx, r));
        assertTrue("still listed after deleting", newest() == null);
    }

    /** The player with a broadcast: the counter goes on second by second, and the phone may rest in between. */
    @Test
    public void playerRestsBetweenTheSeconds() throws Exception {
        playBroadcast();
        final Activity player = show(MediaPlayerActivity.class);
        final android.widget.TextView counter = player.findViewById(R.id.position_text);
        SystemClock.sleep(2000);
        final java.util.concurrent.atomic.AtomicInteger refreshed = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.TreeSet<String> seen = new java.util.TreeSet<>();
        onMain(new Call() {
            public void run() {
                android.os.Looper.getMainLooper().setMessageLogging(new android.util.Printer() {
                    public void println(String line) {
                        if (line.startsWith(">>>>>") && line.contains("MediaPlayerActivity$")) refreshed.incrementAndGet();
                    }
                });
            }
        });
        try {
            for (int i = 0; i < 100; i++) {
                onMain(new Call() {
                    public void run() {
                        seen.add(counter.getText().toString());
                    }
                });
                SystemClock.sleep(50);
            }
        } finally {
            onMain(new Call() {
                public void run() {
                    android.os.Looper.getMainLooper().setMessageLogging(null);
                }
            });
        }
        player.finish();
        String said = seen + ", refreshed " + refreshed + " times";
        assertTrue(said, seen.size() >= 5 && seen.size() <= 9);
        assertTrue(said, refreshed.get() >= 4 && refreshed.get() <= 20);
    }

    @Test
    public void recordsPlaysAndDeletes() throws Exception {
        storage(RecordingStore.INTERNAL);
        recordAndCheck(false);
    }

    @Test
    public void recordsToTheSdCard() throws Exception {
        Assume.assumeTrue("no SD card here", RecordingStore.hasSdCard(ctx));
        storage(RecordingStore.SD_CARD);
        recordAndCheck(true);
    }

    private static boolean isBlue(int colour) {
        return android.graphics.Color.blue(colour) > 150 && android.graphics.Color.red(colour) < 70;
    }

    /** A recording shows the picture of the station it was made of, on the player in every theme and on the card. */
    @Test
    public void recordingShowsItsStation() throws Exception {
        playBroadcast();
        startRecording();
        SystemClock.sleep(6000);
        onMain(new Call() {
            public void run() throws Exception {
                service.stopRecording();
            }
        });
        awaitEnd();
        final Recording r = newest();
        assertNotNull("the recording is not in the list", r);

        UriBean station = null;
        StreamDatabase db = new StreamDatabase(ctx);
        for (UriBean u : db.getUris()) {
            if (NAME.equals(u.getNickname())) station = u;
        }
        db.close();
        assertNotNull(station);
        assertNull("a picture nobody chose", StationImages.forPlaying(ctx, r.playUri(), r.title()));
        android.graphics.Bitmap picture = android.graphics.Bitmap.createBitmap(480, 480, android.graphics.Bitmap.Config.ARGB_8888);
        picture.eraseColor(0xFF1040C0);
        android.graphics.Paint white = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        white.setColor(0xFFFFFFFF);
        white.setTextSize(300);
        white.setTextAlign(android.graphics.Paint.Align.CENTER);
        new android.graphics.Canvas(picture).drawText("R", 240, 345, white);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        picture.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, jpeg);
        assertTrue(StationImages.saveBytes(ctx, station.getId(), jpeg.toByteArray()));
        try {
            open(r.playUri());
            await("the recording plays", 20000, new Check() {
                public boolean ok() throws Exception {
                    return service.isPlaying() && service.duration() > 5000;
                }
            });
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                final android.app.NotificationManager nm = (android.app.NotificationManager)
                        ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                await("the picture on the card", 10000, new Check() {
                    public boolean ok() {
                        for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) {
                            if (n.getId() == 4) continue; // the result of the recording
                            android.graphics.drawable.Icon icon = n.getNotification().getLargeIcon();
                            android.graphics.drawable.Drawable d = icon == null ? null : icon.loadDrawable(ctx);
                            if (d instanceof android.graphics.drawable.BitmapDrawable
                                    && isBlue(((android.graphics.drawable.BitmapDrawable) d).getBitmap().getPixel(9, 9))) {
                                return true;
                            }
                        }
                        return false;
                    }
                });
            }
            for (String look : new String[] {"light", "dark", "classic", "metro_dark", "metro_light"}) {
                theme(look);
                final Activity player = show(MediaPlayerActivity.class);
                await("the picture on the player in " + look, 10000, new Check() {
                    public boolean ok() {
                        android.graphics.drawable.Drawable d =
                                ((android.widget.ImageView) player.findViewById(R.id.album_art)).getDrawable();
                        return d instanceof android.graphics.drawable.BitmapDrawable
                                && isBlue(((android.graphics.drawable.BitmapDrawable) d).getBitmap().getPixel(9, 9));
                    }
                });
                shot("recording_picture_" + look);
                player.finish();
                SystemClock.sleep(800);
            }
            // a file the media store gave a number, and an address that does not tell the name
            assertNotNull(StationImages.forPlaying(ctx, "content://media/external/audio/media/5", r.title() + " (1)"));
            // a stream with a name like that is no recording
            assertNull(StationImages.forPlaying(ctx, "http://127.0.0.1/" + Uri.encode(r.name), r.title()));
        } finally {
            theme("light");
            StationImages.delete(ctx, station.getId());
        }
        assertNull("the picture was removed", StationImages.forPlaying(ctx, r.playUri(), r.title()));
    }

    /** Every look brings its own station and record icons (light and dark, and the two Metros, share a set). */
    @Test
    public void buttonsInEveryTheme() throws Exception {
        playBroadcast();
        String[][] looks = {{"light", "material"}, {"dark", "material"}, {"classic", "classic"},
                {"metro_dark", "metro"}, {"metro_light", "metro"}, {"eink", "eink"}, {"eink_color", "eink"}};
        int[] attrs = {R.attr.ic_station_prev, R.attr.ic_station_next, R.attr.ic_record, R.attr.ic_record_stop};
        try {
            for (final String[] look : looks) {
                theme(look[0]);
                final Activity player = show(MediaPlayerActivity.class);
                for (int a : attrs) {
                    String icon = ctx.getResources().getResourceEntryName(
                            net.sourceforge.servestream.utils.Utils.getThemedIcon(player, a));
                    assertTrue(look[0] + ": " + icon, icon.endsWith("_" + look[1]));
                }
                await("record button in " + look[0], 10000, new Check() {
                    public boolean ok() {
                        return player.findViewById(R.id.record_button).isShown();
                    }
                });
                if ("metro".equals(look[1])) {
                    // Metro: each button straight above its neighbour in the row below
                    assertEquals(look[0], centre(player, R.id.previous_button), centre(player, R.id.prev_station_button), 2);
                    assertEquals(look[0], centre(player, R.id.play_pause_button), centre(player, R.id.record_button), 2);
                    assertEquals(look[0], centre(player, R.id.next_button), centre(player, R.id.next_station_button), 2);
                }
                shot("buttons_" + look[0]);
                player.finish();
                SystemClock.sleep(800);
            }
        } finally {
            theme("light");
        }
    }

    /** E-ink: the player has no colour, also while it records; a paused player does not blink. */
    @Test
    public void einkPlayer() throws Exception {
        playBroadcast();
        try {
            theme("eink");
            final Activity player = show(MediaPlayerActivity.class);
            await("record button", 10000, new Check() {
                public boolean ok() {
                    return player.findViewById(R.id.record_button).isShown();
                }
            });
            assertEquals("record_eink", ctx.getResources().getResourceEntryName(
                    net.sourceforge.servestream.utils.Utils.getThemedIcon(player, R.attr.ic_record)));
            InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
                public void run() {
                    player.findViewById(R.id.shuffle_button).performClick();
                    player.findViewById(R.id.repeat_button).performClick();
                }
            });
            SystemClock.sleep(3000); // (the message about shuffle and repeat)
            shot("eink_player");
            int colour = ClassicThemeTest.mostColour(InstrumentationRegistry.getInstrumentation(), player);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
                public void run() {
                    player.findViewById(R.id.shuffle_button).performClick();
                    player.findViewById(R.id.play_pause_button).performClick();
                }
            });
            SystemClock.sleep(1500);
            int hidden = 0;
            for (int i = 0; i < 30; i++) {
                SystemClock.sleep(100);
                if (player.findViewById(R.id.position_text).getVisibility() != android.view.View.VISIBLE) hidden++;
            }
            shot("eink_player_paused");
            player.finish();
            assertTrue("colour in the player: " + colour, colour <= 8);
            assertEquals("the time blinks", 0, hidden);
            // the list with the small player below it; a station without a picture has its black sign
            final Activity main = show(net.sourceforge.servestream.activity.MainActivity.class);
            SystemClock.sleep(3000);
            shot("eink_list");
            int listColour = ClassicThemeTest.mostColour(InstrumentationRegistry.getInstrumentation(), main);
            final int[] dark = new int[1];
            InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
                public void run() {
                    android.view.View sign = main.findViewById(R.id.station_image);
                    if (sign == null || sign.getWidth() == 0) return;
                    android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(sign.getWidth(), sign.getHeight(),
                            android.graphics.Bitmap.Config.ARGB_8888);
                    b.eraseColor(0xFFFFFFFF);
                    sign.draw(new android.graphics.Canvas(b));
                    for (int y = b.getHeight() / 4; y < b.getHeight() * 3 / 4; y++) {
                        for (int x = b.getWidth() / 4; x < b.getWidth() * 3 / 4; x++) {
                            if ((b.getPixel(x, y) & 255) < 64) dark[0]++;
                        }
                    }
                }
            });
            InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
                public void run() {
                    android.view.View menu = main.findViewById(R.id.overflow_menu_button);
                    if (menu != null) menu.performClick();
                }
            });
            shot("eink_menu");
            main.finish();
            assertTrue("colour on the list: " + listColour, listColour <= 8);
            assertTrue("no sign for a station without a picture", dark[0] > 50);
        } finally {
            theme("light");
        }
    }

    /** The same screen as it is now: after a change of the theme or the size Android may have made it anew. */
    private static Activity asItStands(final Activity screen) {
        final Activity[] now = {screen};
        InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
            public void run() {
                for (Activity a : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)) {
                    if (a.getClass() == screen.getClass()) now[0] = a;
                }
            }
        });
        return now[0];
    }

    /** The player has the same page three times, to be swiped around: this is the one that is on the screen. */
    private static android.view.View page(Activity player) {
        android.view.ViewGroup pager = player.findViewById(R.id.pager);
        android.graphics.Rect seen = new android.graphics.Rect();
        for (int i = 0; i < pager.getChildCount(); i++) {
            android.view.View page = pager.getChildAt(i);
            if (page.getGlobalVisibleRect(seen) && seen.width() > pager.getWidth() / 2) return page;
        }
        return null;
    }

    /** Where it is, and where all that is around it is: left, top, size, padding, scrolled by. */
    private static String place(android.view.View v) {
        StringBuilder s = new StringBuilder();
        for (Object at = v; at instanceof android.view.View; at = ((android.view.View) at).getParent()) {
            android.view.View a = (android.view.View) at;
            s.append(" < ").append(a.getClass().getSimpleName()).append(' ').append(a.getLeft()).append(',').append(a.getTop()).append(' ')
                    .append(a.getWidth()).append('x').append(a.getHeight()).append(" padding ").append(a.getPaddingTop()).append('/')
                    .append(a.getPaddingBottom()).append(" scroll ").append(a.getScrollX()).append(',').append(a.getScrollY());
        }
        return s.toString();
    }

    /** Nothing of it is cut off, neither by the edge of the screen nor by what is around it. */
    private static void whole(String look, android.view.View in, int... ids) {
        for (int id : ids) {
            android.view.View v = in.findViewById(id);
            android.graphics.Rect seen = new android.graphics.Rect();
            boolean there = v.isShown() && v.getWidth() > 0 && v.getGlobalVisibleRect(seen);
            // (a text for which there is no room is made lower than its line, and not cut off by anything around it)
            int line = v instanceof android.widget.TextView && ((android.widget.TextView) v).getLayout() != null
                    ? ((android.widget.TextView) v).getLayout().getHeight() + v.getPaddingTop() + v.getPaddingBottom() : 0;
            // (a pixel or two is nothing one could see)
            if (!there || seen.width() != v.getWidth() || seen.height() != v.getHeight() || line > v.getHeight() + 2) {
                throw new AssertionError(look + ": of " + in.getResources().getResourceEntryName(id) + " (" + v.getWidth() + "x"
                        + v.getHeight() + ", line " + line + ") one sees " + (there ? seen.toShortString() : "nothing") + place(v));
            }
        }
    }

    /** A phone on its side: the name of the station and all the buttons are whole, and there is a picture. */
    @Test
    public void playerOfAPhoneOnItsSide() throws Exception {
        // a second station, so that there is one to go to
        StreamDatabase db = new StreamDatabase(ctx);
        UriBean other = TransportFactory.getTransport("http").createUri(Uri.parse("http://127.0.0.1:1/other.mp3"));
        other.setNickname(NAME);
        db.saveUri(other);
        db.close();
        playBroadcast();
        // the third one: a phone of 1080 pixels with the largest display size and larger letters;
        // the last ones: a wide foldable that is closed (Galaxy Z Fold8), which gets the layouts for wide windows; and open
        String[][] screens = {{"1480x720", "320", "360", "1.0"}, {"2400x1080", "420", "411", "1.0"}, {"2400x1080", "540", "320", "1.3"},
                {"1972x1248", "360", "555", "1.0"}, {"2448x1848", "360", "821", "1.0"}};
        try {
            for (String[] size : screens) {
                shell("wm size " + size[0]);
                shell("wm density " + size[1]);
                shell("settings put system font_scale " + size[3]);
                SystemClock.sleep(3000);
                for (final String look : new String[] {"light", "dark", "classic", "metro_dark", "metro_light"}) {
                    String on = look + ", " + size[2] + " dp high";
                    theme(look);
                    final Activity shown = show(MediaPlayerActivity.class);
                    await("the player in " + on, 10000, new Check() {
                        public boolean ok() {
                            Activity a = asItStands(shown);
                            return a.findViewById(R.id.record_button).isShown() && page(a) != null
                                    && page(a).findViewById(R.id.trackname).getHeight() > 0;
                        }
                    });
                    SystemClock.sleep(1000);
                    shot("side_" + look + "_" + size[2]);
                    final Activity player = asItStands(shown);
                    if (player != shown) android.util.Log.i("DevicesTest", "made anew: " + on);
                    float dp = player.getResources().getDisplayMetrics().density;
                    int high = player.findViewById(android.R.id.content).getRootView().getHeight()
                            - bars(player);
                    android.util.Log.i("DevicesTest", on + ": " + high / dp + " dp for the app");
                    if (high < 270 * dp) {
                        // no phone: its bar with the three buttons is at the side then
                        player.finish();
                        SystemClock.sleep(800);
                        continue;
                    }
                    android.view.View page = page(player);
                    whole(on, page, R.id.track_number_text, R.id.trackname);
                    whole(on, player.getWindow().getDecorView(), R.id.seek_bar, R.id.position_text, R.id.duration_text,
                            R.id.record_button, R.id.shuffle_button, R.id.previous_button, R.id.play_pause_button, R.id.next_button,
                            R.id.repeat_button, R.id.prev_station_button, R.id.next_station_button);
                    whole(on, page, R.id.album_art);
                    int picture = page.findViewById(R.id.album_art).getHeight();
                    assertTrue(on + ": the picture is only " + picture / dp + " dp high", picture >= 44 * dp);
                    assertEquals(on + ": the picture is no square", page.findViewById(R.id.album_art).getWidth(), picture, 2);
                    if (picture < 0.35f * high) android.util.Log.i("DevicesTest", on + ": a picture of " + picture / dp + " dp");
                    assertEquals(on + ": play is not in the middle", centre(player, R.id.player_controller),
                            centre(player, R.id.play_pause_button), 30 * dp); // (a camera at one side takes some of the width)
                    if (look.startsWith("metro")) {
                        android.view.View window = player.getWindow().getDecorView();
                        int time = top(window, R.id.position_text), stations = top(window, R.id.record_button);
                        assertTrue(on + ": the time is not between the picture and the buttons", time > top(page, R.id.album_art) + picture
                                && time < stations && time < top(window, R.id.play_pause_button));
                        if (high >= 600 * dp) columns(on, player); // two rows
                    }
                    if ("light".equals(look) || "metro_dark".equals(look)) {
                        // while it records, its time stands beside that of the player
                        startRecording();
                        await("the time of the recording in " + on, 20000, new Check() {
                            public boolean ok() {
                                android.widget.TextView label = player.findViewById(R.id.record_label);
                                return label.isShown() && label.getText().toString().matches("(.* )?0:0[2-9]"); // ("REC 0:02" in one row)
                            }
                        });
                        whole(on, player.getWindow().getDecorView(), R.id.record_label, R.id.position_text, R.id.record_button);
                        shot("side_" + look + "_" + size[2] + "_rec");
                        onMain(new Call() {
                            public void run() throws Exception {
                                service.stopRecording();
                            }
                        });
                        awaitEnd();
                    }
                    player.finish();
                    SystemClock.sleep(800);
                }
            }
        } finally {
            shell("wm size reset");
            shell("wm density reset");
            shell("settings put system font_scale 1.0");
            theme("light");
        }
    }

    /**
     * The Metro player upright: the picture, the time, and then the round buttons in two rows, one right above the
     * other and in the same columns, as on the "now playing" page.
     */
    @Test
    public void metroPlayerUpright() throws Exception {
        StreamDatabase db = new StreamDatabase(ctx);
        UriBean other = TransportFactory.getTransport("http").createUri(Uri.parse("http://127.0.0.1:1/other.mp3"));
        other.setNickname(NAME);
        db.saveUri(other);
        db.close();
        playBroadcast();
        // an ordinary phone, a wide foldable that is closed (Galaxy Z Fold8), and one that is open
        String[][] screens = {{"1080x2400", "420", "411"}, {"1248x1972", "360", "555"}, {"1848x2448", "360", "821"}};
        try {
            for (String[] size : screens) {
                shell("wm size " + size[0]);
                shell("wm density " + size[1]);
                SystemClock.sleep(3000);
                for (final String look : new String[] {"metro_dark", "metro_light"}) {
                    final String on = look + ", " + size[2] + " dp wide";
                    theme(look);
                    final Activity shown = show(MediaPlayerActivity.class);
                    await("the player in " + on, 10000, new Check() {
                        public boolean ok() {
                            Activity a = asItStands(shown);
                            return a.findViewById(R.id.record_button).isShown() && page(a) != null
                                    && page(a).findViewById(R.id.trackname).getHeight() > 0;
                        }
                    });
                    SystemClock.sleep(1000);
                    shot("upright_" + look + "_" + size[2]);
                    final Activity player = asItStands(shown);
                    float dp = player.getResources().getDisplayMetrics().density;
                    android.view.View page = page(player), all = player.getWindow().getDecorView();
                    whole(on, page, R.id.trackname, R.id.album_art, R.id.track_number_text);
                    whole(on, all, R.id.seek_bar, R.id.position_text, R.id.duration_text, R.id.prev_station_button, R.id.record_button,
                            R.id.next_station_button, R.id.previous_button, R.id.play_pause_button, R.id.next_button);
                    assertEquals(on + ": the picture is no square", page.findViewById(R.id.album_art).getWidth(),
                            page.findViewById(R.id.album_art).getHeight(), 2);
                    int number = top(page, R.id.track_number_text) + page.findViewById(R.id.track_number_text).getHeight();
                    int time = top(all, R.id.position_text), stations = top(all, R.id.record_button), play = top(all, R.id.play_pause_button);
                    int button = player.findViewById(R.id.record_button).getHeight();
                    android.util.Log.i("DevicesTest", on + ": " + number / dp + " number, " + time / dp + " time, " + stations / dp + " stations, " + play / dp + " play");
                    assertTrue(on + ": the time does not follow the picture", number <= time && time < stations);
                    assertTrue(on + ": the station buttons are too near the time", stations - time - player.findViewById(R.id.position_text).getHeight() >= 6 * dp);
                    assertTrue(on + ": something is between the two rows of buttons, or nothing", play - stations - button >= 6 * dp
                            && play - stations - button <= 32 * dp);
                    columns(on, player);
                    player.finish();
                    SystemClock.sleep(800);
                }
            }
        } finally {
            shell("wm size reset");
            shell("wm density reset");
            theme("light");
        }
    }

    /**
     * A player on every kind of screen: the picture is a whole square, nothing is cut off, and from top to bottom
     * (Metro) come the picture, the time with its bar, and the buttons, in columns where there are two rows of them.
     *
     * @param page    of the Metro panorama ("now playing") instead of the player
     * @param screens pixels, dpi, how it is called, and the size of the letters
     */
    private void everyScreen(String look, boolean page, String[][] screens) throws Exception {
        StreamDatabase db = new StreamDatabase(ctx);
        UriBean other = TransportFactory.getTransport("http").createUri(Uri.parse("http://127.0.0.1:1/other.mp3"));
        other.setNickname(NAME);
        db.saveUri(other);
        db.close();
        playBroadcast();
        StringBuilder wrong = new StringBuilder();
        theme(look);
        try {
            for (String[] size : screens) {
                shell("wm size " + size[0]);
                shell("wm density " + size[1]);
                shell("settings put system font_scale " + (size.length > 3 ? size[3] : "1.0"));
                SystemClock.sleep(2500);
                String on = (page ? "page_" : "every_") + (look.startsWith("metro") ? "" : look + "_") + size[2];
                try {
                    if (page) nowPlaying(on); else player(on, look.startsWith("metro"));
                } catch (AssertionError e) {
                    wrong.append("\n").append(on).append(": ").append(e.getMessage());
                }
            }
        } finally {
            shell("wm size reset");
            shell("wm density reset");
            shell("settings put system font_scale 1.0");
            theme("light");
        }
        assertEquals("", wrong.toString());
    }

    private static String window(String on, Activity a, android.view.View art) {
        android.content.res.Configuration c = a.getResources().getConfiguration();
        String is = on + " (" + c.screenWidthDp + "x" + c.screenHeightDp + " dp, letters " + c.fontScale + ")";
        android.util.Log.i("DevicesTest", is + ": a picture of " + Math.round(art.getHeight() / a.getResources().getDisplayMetrics().density) + " dp");
        return is;
    }

    private void player(final String on, boolean metro) throws Exception {
        final Activity shown = show(MediaPlayerActivity.class);
        await("the player", 10000, new Check() {
            public boolean ok() {
                Activity a = asItStands(shown);
                return a.findViewById(R.id.record_button).isShown() && page(a) != null
                        && page(a).findViewById(R.id.trackname).getHeight() > 0;
            }
        });
        shot(on);
        Activity player = asItStands(shown);
        try {
            float dp = player.getResources().getDisplayMetrics().density;
            android.view.View page = page(player), all = player.getWindow().getDecorView(), art = page.findViewById(R.id.album_art);
            String is = window(on, player, art);
            // half of a split screen, upright: in Light, Dark and Classic the name and the buttons come before the picture
            android.content.res.Configuration c = player.getResources().getConfiguration();
            boolean picture = metro || c.screenHeightDp >= (android.os.Build.VERSION.SDK_INT >= 35 ? 528 : 480)
                    || c.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            whole(is, page, R.id.trackname);
            if (picture) whole(is, page, R.id.album_art);
            whole(is, all, R.id.seek_bar, R.id.position_text, R.id.duration_text, R.id.prev_station_button, R.id.record_button,
                    R.id.next_station_button, R.id.previous_button, R.id.play_pause_button, R.id.next_button, R.id.shuffle_button,
                    R.id.repeat_button);
            assertEquals(is + ": the picture is no square", art.getWidth(), art.getHeight(), 2);
            assertTrue(is + ": a picture of " + art.getHeight() / dp + " dp", art.getHeight() >= 40 * dp || !picture);
            int time = top(all, R.id.position_text), stations = top(all, R.id.record_button), play = top(all, R.id.play_pause_button);
            if (!metro) return;
            assertTrue(is + ": the time is not between the picture and the buttons",
                    top(page, R.id.album_art) + art.getHeight() <= time && time < stations && time < play);
            int button = player.findViewById(R.id.record_button).getHeight();
            if (play > stations + button / 2 && player.findViewById(R.id.play_pause_button).getHeight() < 2 * (play - stations)) { // two rows
                assertTrue(is + ": something is between the two rows of buttons", play - stations - button <= 32 * dp);
                columns(is, player);
            }
        } finally {
            player.finish();
            SystemClock.sleep(600);
        }
    }

    private void nowPlaying(String on) throws Exception {
        final net.sourceforge.servestream.activity.MainActivity main =
                (net.sourceforge.servestream.activity.MainActivity) show(net.sourceforge.servestream.activity.MainActivity.class);
        try {
            onMain(new Call() {
                public void run() {
                    main.metroShow(1);
                }
            });
            await("the page", 10000, new Check() {
                public boolean ok() {
                    android.view.View bar = main.findViewById(R.id.metro_np_seek), record = main.findViewById(R.id.record_button);
                    return bar != null && bar.isShown() && record != null && record.isShown();
                }
            });
            shot(on);
            float dp = main.getResources().getDisplayMetrics().density;
            android.view.View all = main.getWindow().getDecorView(), art = main.findViewById(R.id.metro_np_art);
            String is = window(on, main, art);
            whole(is, all, R.id.metro_np_live, R.id.metro_np_art, R.id.metro_np_seek, R.id.metro_np_elapsed, R.id.metro_np_queue_pos,
                    R.id.prev_station_button, R.id.record_button, R.id.next_station_button, R.id.metro_np_prev, R.id.metro_np_play,
                    R.id.metro_np_next, R.id.metro_np_shuffle, R.id.metro_np_repeat, R.id.metro_np_queue);
            // (above the letters of the name its font has room that may lie outside of the page)
            android.widget.TextView name = main.findViewById(R.id.metro_np_title);
            android.graphics.Rect seen = new android.graphics.Rect();
            assertTrue(is + ": the name is not there", name.isShown() && name.getGlobalVisibleRect(seen) && seen.width() == name.getWidth());
            assertTrue(is + ": of the name one sees " + seen.toShortString(),
                    seen.height() >= name.getHeight() - Math.max(0, name.getBaseline() - 0.8f * name.getTextSize()) - 1);
            assertTrue(is + ": letters of " + name.getTextSize() / dp + " dp", name.getTextSize() >= 20 * dp - 1);
            assertEquals(is + ": the picture is no square", art.getWidth(), art.getHeight(), 2);
            assertTrue(is + ": a picture of " + art.getHeight() / dp + " dp", art.getHeight() >= 40 * dp);
        } finally {
            main.finish();
            SystemClock.sleep(600);
        }
    }

    private static final String[][] SCREENS = {
            {"720x1280", "360", "small"},             // 320x569 dp: an old, small phone
            {"1080x2340", "480", "narrow"},           // 360x780 dp
            {"904x2316", "420", "cover"},             // 344x882 dp: a foldable that is closed (Galaxy Z Fold4)
            {"1768x2208", "420", "fold"},             // 673x841 dp: a foldable that is open and nearly square (Galaxy Z Fold3, Pixel Fold)
            {"1248x1180", "360", "split"},            // 555x524 dp: two thirds of a wide foldable that is closed (Galaxy Z Fold8)
            {"1200x1920", "320", "tablet7"},          // 600x960 dp
            {"1600x2560", "320", "tablet10"},         // 800x1280 dp
            {"1080x2400", "540", "zoomed", "1.3"},    // 320x711 dp, large letters
            {"1080x2400", "420", "letters", "2.0"},   // the largest letters there are
            {"1080x1170", "420", "half"},             // 411x446 dp: half of a phone (split screen)
            {"948x1048", "420", "flip"},              // 361x399 dp: the small screen of a closed Galaxy Z Flip
    };

    /** The same, and a few that are held upright only. */
    private static String[][] upright() {
        String[][] all = java.util.Arrays.copyOf(SCREENS, SCREENS.length + 2);
        all[SCREENS.length] = new String[] {"640x960", "320", "tiny"};                   // 320x480 dp: the smallest phones there are
        all[SCREENS.length + 1] = new String[] {"1080x1330", "540", "zoomedhalf", "1.3"}; // half of "zoomed" (split screen), and the bars
        return all;
    }

    private static String[][] onTheirSide(String[][] screens) {
        String[][] turned = new String[screens.length][];
        for (int i = 0; i < turned.length; i++) {
            turned[i] = screens[i].clone();
            String[] size = turned[i][0].split("x");
            turned[i][0] = size[1] + "x" + size[0];
            turned[i][2] += "_side";
        }
        return turned;
    }

    @Test
    public void metroPlayerOnEveryScreen() throws Exception {
        everyScreen("metro_dark", false, upright());
    }

    @Test
    public void metroPlayerOnEveryScreenOnItsSide() throws Exception {
        everyScreen("metro_dark", false, onTheirSide(SCREENS));
    }

    @Test
    public void metroPageOnEveryScreen() throws Exception {
        everyScreen("metro_dark", true, upright());
    }

    @Test
    public void metroPageOnEveryScreenOnItsSide() throws Exception {
        everyScreen("metro_dark", true, onTheirSide(SCREENS));
    }

    @Test
    public void lightPlayerOnEveryScreen() throws Exception {
        everyScreen("light", false, upright());
    }

    @Test
    public void lightPlayerOnEveryScreenOnItsSide() throws Exception {
        everyScreen("light", false, onTheirSide(SCREENS));
    }

    /** The buttons of the two rows stand right above each other. */
    private static void columns(String on, Activity player) {
        assertEquals(on + ": record is not above play", centre(player, R.id.play_pause_button), centre(player, R.id.record_button), 2);
        assertEquals(on + ": previous", centre(player, R.id.previous_button), centre(player, R.id.prev_station_button), 2);
        assertEquals(on + ": next", centre(player, R.id.next_button), centre(player, R.id.next_station_button), 2);
    }

    private static int top(android.view.View in, int id) {
        int[] at = new int[2];
        in.findViewById(id).getLocationInWindow(at);
        return at[1];
    }

    /** How high the bars of Android at the top and at the bottom are together. */
    private static int bars(Activity a) {
        androidx.core.view.WindowInsetsCompat insets = androidx.core.view.ViewCompat.getRootWindowInsets(a.getWindow().getDecorView());
        if (insets == null) return 0;
        androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
        return bars.top + bars.bottom;
    }

    private static float centre(Activity screen, int id) {
        android.view.View v = screen.findViewById(id);
        int[] at = new int[2];
        v.getLocationInWindow(at);
        return at[0] + v.getWidth() / 2f;
    }

    private void theme(final String value) throws Exception {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit()
                .putString(net.sourceforge.servestream.utils.AppearanceSettings.KEY_THEME, value).commit();
        onMain(new Call() {
            public void run() {
                net.sourceforge.servestream.utils.AppearanceSettings.applyTheme(value);
            }
        });
    }

    /** A USB drive that is not plugged in: not offered, and the recording goes to the internal storage. */
    @Test
    public void missingUsbDriveFallsBack() throws Exception {
        Assume.assumeFalse("a USB drive is here", net.sourceforge.servestream.recorder.UsbStorage.isPresent(ctx));
        assertFalse(RecordingStore.available(ctx).contains(RecordingStore.USB));
        assertEquals(RecordingStore.hasSdCard(ctx), RecordingStore.available(ctx).contains(RecordingStore.SD_CARD));
        storage(RecordingStore.USB);
        playBroadcast();
        startRecording();
        SystemClock.sleep(3000);
        onMain(new Call() {
            public void run() throws Exception {
                service.stopRecording();
            }
        });
        awaitEnd();
        assertNotNull("not saved", newest());
        assertEquals(RecordingStore.INTERNAL, newest().storage);
    }

    /** What the system knows about the player service: "isForeground=true foregroundId=2 types=0x40000002 ...". */
    private String foreground() throws Exception {
        for (String line : shell("dumpsys activity services " + ctx.getPackageName()
                + "/.service.MediaPlaybackService").split("\n")) {
            if (line.contains("isForeground=")) return line.trim();
        }
        return "no foreground line";
    }

    /**
     * Android 15+ takes a media service out of the foreground ten minutes after its player was
     * paused (here: three seconds), and the recording would end with it. Listening at volume 0 or
     * to another app while a broadcast is recorded must not do that.
     */
    @Test
    public void recordingOutlivesALongPause() throws Exception {
        Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 35);
        String key = "media media_session_temp_user_engaged_duration_ms";
        shell("device_config put " + key + " 3000");
        try {
            playBroadcast();
            startRecording();
            String line = foreground();
            assertTrue(line, line.contains("isForeground=true") && line.contains("types=0x40000002"));
            onMain(new Call() {
                public void run() throws Exception {
                    service.pause();
                }
            });
            SystemClock.sleep(12000);
            line = foreground();
            assertTrue("while paused: " + line, line.contains("isForeground=true"));
            assertTrue("the recording ended", service.isRecording());
            onMain(new Call() {
                public void run() throws Exception {
                    service.play();
                }
            });
            await("plays again", 40000, new Check() {
                public boolean ok() throws Exception {
                    return service.isPlaying();
                }
            });
            onMain(new Call() {
                public void run() throws Exception {
                    service.stopRecording();
                }
            });
            awaitEnd();
            SystemClock.sleep(1500);
            line = foreground();
            assertTrue("a player only: " + line, line.contains("isForeground=true") && line.contains("types=0x00000002"));
            assertTrue("size " + newest().size, newest().size > 12000 * 16);
        } finally {
            shell("device_config delete " + key);
        }
    }

    /** "Keep recording while the screen is off?", in every look: on such a phone it leads to the settings. */
    @Test
    public void asksToRunInTheBackground() throws Exception {
        Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 23);
        whitelist(false);
        playBroadcast(); // the player screen closes when there is nothing to play
        final androidx.appcompat.app.AlertDialog[] window = new androidx.appcompat.app.AlertDialog[1];
        try {
            for (String look : new String[] {"light", "dark", "classic", "metro_dark", "metro_light"}) {
                theme(look);
                forgetBackgroundAnswers();
                final Activity player = show(MediaPlayerActivity.class);
                onMain(new Call() {
                    public void run() {
                        BackgroundPermission.sStrictPhoneForTest = false;
                        assertTrue("asked on a phone that lets apps run",
                                BackgroundPermission.askWithRecording(player) == null);
                        assertTrue("asked without a gap", BackgroundPermission.askAfterGap(player, null) == null);
                        BackgroundPermission.sStrictPhoneForTest = true;
                        window[0] = BackgroundPermission.askWithRecording(player);
                    }
                });
                assertNotNull(look, window[0]);
                assertSays(window[0], R.string.recording_keep_how_vivo);
                shot("background_" + look);
                assertTrue(look, window[0].isShowing());
                assertReadable(look, window[0].getButton(android.content.DialogInterface.BUTTON_POSITIVE));
                assertReadable(look, window[0].getButton(android.content.DialogInterface.BUTTON_NEGATIVE));
                if (look.startsWith("metro")) {
                    assertSquare(look, window[0], look, false);
                    assertRoom(look, window[0], window[0].getButton(android.content.DialogInterface.BUTTON_POSITIVE));
                }
                answer(window[0], android.content.DialogInterface.BUTTON_NEGATIVE);
                onMain(new Call() {
                    public void run() {
                        assertTrue("asked twice", BackgroundPermission.askWithRecording(player) == null);
                        window[0] = BackgroundPermission.askAfterGap(player, "Missing: 24:36.");
                    }
                });
                assertNotNull("not asked after a gap", window[0]);
                answer(window[0], android.content.DialogInterface.BUTTON_NEGATIVE);
                player.finish();
                SystemClock.sleep(800);
            }
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                // in every language: its own text, and room for it
                final String english = ctx.getString(R.string.recording_keep_how_vivo);
                theme("metro_dark");
                for (String language : new String[] {"ko-KR", "ko-KP", "ja-JP", "zh-CN", "zh-TW", "de-DE", "es-ES",
                        "fr-FR", "pl-PL", "ru-RU"}) {
                    shell("cmd locale set-app-locales " + ctx.getPackageName() + " --locales " + language);
                    SystemClock.sleep(1500);
                    final Activity player = show(MediaPlayerActivity.class);
                    onMain(new Call() {
                        public void run() {
                            window[0] = BackgroundPermission.askAfterGap(player,
                                    player.getString(R.string.recording_lost, "5:54:12"));
                        }
                    });
                    assertNotNull(language, window[0]);
                    shot("background_" + language);
                    String said = String.valueOf(((android.widget.TextView)
                            window[0].findViewById(android.R.id.message)).getText());
                    assertTrue(language + ": " + said, said.endsWith(player.getString(R.string.recording_keep_how_vivo)));
                    assertFalse(language + " is not translated", said.endsWith(english));
                    assertReadable(language, window[0].getButton(android.content.DialogInterface.BUTTON_POSITIVE));
                    assertReadable(language, window[0].getButton(android.content.DialogInterface.BUTTON_NEGATIVE));
                    answer(window[0], android.content.DialogInterface.BUTTON_NEGATIVE);
                    player.finish();
                    SystemClock.sleep(500);
                }
            }
        } finally {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                shell("cmd locale set-app-locales " + ctx.getPackageName());
            }
            BackgroundPermission.sStrictPhoneForTest = false;
            forgetBackgroundAnswers();
            theme("light");
        }
    }

    /**
     * Seen on a vivo X300 Ultra: "Allow" in Android's question changes nothing there, only the
     * battery settings of the phone do. So the way leads to them, what came of it is checked, and
     * those who answered Android's question before are asked once more.
     */
    @Test
    public void backgroundQuestionLeadsToWhatHelps() throws Exception {
        Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 23);
        final android.content.SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(ctx);
        final androidx.appcompat.app.AlertDialog[] window = new androidx.appcompat.app.AlertDialog[1];
        final Check appPage = new Check() {
            public boolean ok() throws Exception {
                String top = topScreen();
                return top.contains("com.android.settings") && !top.contains("RequestIgnoreBatteryOptimizations");
            }
        };
        final Check playerAgain = new Check() {
            public boolean ok() throws Exception {
                return topScreen().contains("MediaPlayerActivity");
            }
        };
        final Check shown = new Check() {
            public boolean ok() {
                return prefs.getBoolean("recording_background_settings", false);
            }
        };
        forgetBackgroundAnswers();
        whitelist(false);
        playBroadcast();
        final Activity player = show(MediaPlayerActivity.class);
        final Call recording = new Call() {
            public void run() {
                window[0] = BackgroundPermission.askWithRecording(player);
            }
        };
        final Call gap = new Call() {
            public void run() {
                window[0] = BackgroundPermission.askAfterGap(player, "Missing: 24:36.");
            }
        };
        try {
            // a strict phone: to the settings, and back without having changed anything
            BackgroundPermission.sStrictPhoneForTest = true;
            onMain(recording);
            assertNotNull(window[0]);
            answer(window[0], android.content.DialogInterface.BUTTON_POSITIVE);
            await("the page of the app in the settings", 10000, appPage);
            assertTrue(shown.ok());
            SystemClock.sleep(1500); // the page is still empty at first
            shot("background_settings");
            shell("input keyevent 4");
            await("the player", 10000, playerAgain);
            await("the player noticing that nothing was changed", 10000, new Check() {
                public boolean ok() {
                    return !prefs.getBoolean("recording_background_settings", false);
                }
            });
            SystemClock.sleep(1000); // the message comes a moment later
            shot("background_not_done");

            // the next recording asks again; this time the choice is made
            onMain(recording);
            assertNotNull("not asked again", window[0]);
            answer(window[0], android.content.DialogInterface.BUTTON_POSITIVE);
            await("the page of the app in the settings", 10000, appPage);
            whitelist(true);
            shell("input keyevent 4");
            await("the player", 10000, playerAgain);
            SystemClock.sleep(1000);
            shot("background_done");
            assertTrue("the answer is forgotten", shown.ok());
            onMain(recording);
            assertTrue("asked again", window[0] == null);

            // on the list, yet the phone stopped the app: only its settings can help
            BackgroundPermission.sStrictPhoneForTest = false;
            onMain(gap);
            assertNotNull(window[0]);
            assertSays(window[0], R.string.recording_keep_how_settings);
            answer(window[0], android.content.DialogInterface.BUTTON_NEGATIVE);

            // on the list by the settings: nothing to ask. By Android's question in 2.18.1 to 2.18.4: once more
            BackgroundPermission.sStrictPhoneForTest = true;
            forgetBackgroundAnswers();
            onMain(recording);
            assertTrue("asked although it is allowed", window[0] == null);
            prefs.edit().putBoolean("recording_background_asked", true).commit();
            onMain(recording);
            assertNotNull("those who answered Android's question", window[0]);
            answer(window[0], android.content.DialogInterface.BUTTON_NEGATIVE);
            onMain(recording);
            assertTrue("asked again", window[0] == null);

            // another phone, not on the list: Android's question first
            BackgroundPermission.sStrictPhoneForTest = false;
            forgetBackgroundAnswers();
            whitelist(false);
            onMain(gap);
            assertNotNull(window[0]);
            assertSays(window[0], R.string.recording_keep_how);
            answer(window[0], android.content.DialogInterface.BUTTON_POSITIVE);
            await("Android's own question", 10000, new Check() {
                public boolean ok() throws Exception {
                    return topScreen().contains("RequestIgnoreBatteryOptimizations");
                }
            });
            shot("background_question");
            shell("input keyevent 4");
            await("the player", 10000, playerAgain);

            // a gap while the player was not on the screen: the next recording says so, once
            BackgroundPermission.noteGap(ctx);
            onMain(recording);
            assertNotNull("a gap nobody was told about", window[0]);
            answer(window[0], android.content.DialogInterface.BUTTON_NEGATIVE);
            onMain(recording);
            assertTrue("told twice", window[0] == null);
        } finally {
            BackgroundPermission.sStrictPhoneForTest = false;
            forgetBackgroundAnswers();
            whitelist(false);
            player.finish();
        }
    }

    /** The line about the screen in front. */
    private static String topScreen() throws Exception {
        for (String line : shell("dumpsys activity activities").split("\n")) {
            String it = line.trim();
            if (it.startsWith("topResumedActivity") || it.startsWith("mResumedActivity")) return it;
        }
        return "";
    }

    private void whitelist(boolean on) throws Exception {
        shell("dumpsys deviceidle whitelist " + (on ? "+" : "-") + ctx.getPackageName());
        SystemClock.sleep(500);
        assertEquals(on, BackgroundPermission.allowed(ctx));
    }

    private void forgetBackgroundAnswers() {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit().remove("recording_background_asked")
                .remove("recording_background_asked_gap").remove("recording_background_settings")
                .remove("recording_background_gap").commit();
    }

    private void answer(final androidx.appcompat.app.AlertDialog window, final int button) throws Exception {
        onMain(new Call() {
            public void run() {
                window.getButton(button).performClick();
            }
        });
        SystemClock.sleep(500);
    }

    private void assertSays(androidx.appcompat.app.AlertDialog window, int text) {
        String said = String.valueOf(((android.widget.TextView) window.findViewById(android.R.id.message)).getText());
        assertTrue(said, said.endsWith(ctx.getString(text)));
    }

    /** "Delete?" and the like: on stock Android their buttons had white labels on white. */
    @Test
    public void dialogButtonsCanBeRead() throws Exception {
        playBroadcast();
        final android.app.AlertDialog[] window = new android.app.AlertDialog[1];
        try {
            for (String look : new String[] {"light", "dark", "classic", "metro_dark", "metro_light", "eink"}) {
                theme(look);
                final Activity player = show(MediaPlayerActivity.class);
                SystemClock.sleep(1000);
                onMain(new Call() {
                    public void run() {
                        window[0] = new android.app.AlertDialog.Builder(player).setMessage("Delete?")
                                .setPositiveButton(R.string.delete_label, null)
                                .setNegativeButton(android.R.string.cancel, null).show();
                    }
                });
                shot("dialog_" + look);
                assertReadable(look, window[0].getButton(android.content.DialogInterface.BUTTON_POSITIVE));
                assertReadable(look, window[0].getButton(android.content.DialogInterface.BUTTON_NEGATIVE));
                onMain(new Call() {
                    public void run() {
                        window[0].dismiss();
                        window[0] = new android.app.TimePickerDialog(player, null, 7, 30, false);
                        window[0].show();
                    }
                });
                shot("time_" + look);
                assertReadable("time, " + look, window[0].getButton(android.content.DialogInterface.BUTTON_POSITIVE));
                assertReadable("time, " + look, window[0].getButton(android.content.DialogInterface.BUTTON_NEGATIVE));
                if (look.startsWith("metro")) assertSquare("time, " + look, window[0], look, true);
                onMain(new Call() {
                    public void run() {
                        window[0].dismiss();
                        player.finish();
                    }
                });
                SystemClock.sleep(800);
            }
        } finally {
            theme("light");
        }
    }

    /** Metro: the windows that Android builds itself are flat square panels too, not the round ones of the phone. */
    @Test
    public void metroWindowsAreSquare() throws Exception {
        playBroadcast();
        StreamDatabase db = new StreamDatabase(ctx);
        final long station = db.getUris().get(0).getId();
        db.close();
        final boolean korean = android.os.Build.VERSION.SDK_INT >= 33;
        if (korean) {
            shell("cmd locale set-app-locales " + ctx.getPackageName() + " --locales ko-KR");
            SystemClock.sleep(1500);
        }
        final android.app.Dialog[] window = new android.app.Dialog[1];
        try {
            for (final String look : new String[] {"metro_dark", "metro_light"}) {
                theme(look);
                final androidx.fragment.app.FragmentActivity player =
                        (androidx.fragment.app.FragmentActivity) show(MediaPlayerActivity.class);
                SystemClock.sleep(1000);
                onMain(new Call() {
                    public void run() {
                        window[0] = new android.app.AlertDialog.Builder(player)
                                .setMessage(player.getString(R.string.recording_delete_confirm, NAME + " 2026-12-25"))
                                .setPositiveButton(R.string.delete_label, null)
                                .setNegativeButton(android.R.string.cancel, null).show();
                    }
                });
                checkMetroWindow(look, "question", window[0]);
                onMain(new Call() {
                    public void run() {
                        window[0].dismiss();
                        net.sourceforge.servestream.utils.SleepTimerDialog timer =
                                net.sourceforge.servestream.utils.SleepTimerDialog.newInstance(player, 45);
                        timer.show(player.getSupportFragmentManager(), "timer_test");
                        player.getSupportFragmentManager().executePendingTransactions();
                        window[0] = timer.getDialog();
                    }
                });
                checkMetroWindow(look, "timer", window[0]);
                onMain(new Call() {
                    public void run() {
                        window[0].dismiss();
                        net.sourceforge.servestream.utils.LoadingDialog opening = net.sourceforge.servestream.utils
                                .LoadingDialog.newInstance(player, player.getString(R.string.opening_url_message));
                        opening.show(player.getSupportFragmentManager(), "opening_test");
                        player.getSupportFragmentManager().executePendingTransactions();
                        window[0] = opening.getDialog();
                    }
                });
                checkMetroWindow(look, "opening", window[0]);
                close(window[0], player);

                Activity settings = show(net.sourceforge.servestream.activity.SettingsActivity.class);
                window[0] = openSetting(settings, "ui_theme");
                checkMetroWindow(look, "list", window[0]);
                close(window[0], settings);

                Activity editor = InstrumentationRegistry.getInstrumentation().startActivitySync(
                        new Intent(ctx, net.sourceforge.servestream.activity.UriEditorActivity.class)
                                .putExtra(Intent.EXTRA_TITLE, station).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                window[0] = openSetting(editor, "nickname");
                checkMetroWindow(look, "text", window[0]);
                close(window[0], editor);
            }
        } finally {
            if (korean) shell("cmd locale set-app-locales " + ctx.getPackageName());
            theme("light");
        }
    }

    private void close(final android.app.Dialog window, final Activity screen) throws Exception {
        onMain(new Call() {
            public void run() {
                window.dismiss();
                screen.finish();
            }
        });
        SystemClock.sleep(800);
    }

    /** Opens the window of a setting, as a tap on its row does. */
    private static android.app.Dialog openSetting(final Activity screen, final String key) throws Exception {
        SystemClock.sleep(1500); // the rows are bound a moment after the screen has opened
        final android.app.Dialog[] window = new android.app.Dialog[1];
        onMain(new Call() {
            public void run() {
                for (androidx.fragment.app.Fragment part : ((androidx.fragment.app.FragmentActivity) screen)
                        .getSupportFragmentManager().getFragments()) {
                    if (!(part instanceof net.sourceforge.servestream.preference.PreferenceFragment)) continue;
                    net.sourceforge.servestream.preference.PreferenceFragment settings =
                            (net.sourceforge.servestream.preference.PreferenceFragment) part;
                    android.preference.Preference setting = settings.findPreference(key);
                    android.widget.ListView list = settings.getListView();
                    for (int i = 0; i < list.getCount(); i++) {
                        if (list.getItemAtPosition(i) == setting) {
                            list.performItemClick(null, i, list.getItemIdAtPosition(i));
                        }
                    }
                    window[0] = ((android.preference.DialogPreference) setting).getDialog();
                }
            }
        });
        return window[0];
    }

    private void checkMetroWindow(String look, String name, android.app.Dialog window) throws Exception {
        assertNotNull(look + " " + name + " did not open", window);
        shot("window_" + look + "_" + name);
        assertSquare(look + " " + name, window, look, false);
        android.app.AlertDialog alert = (android.app.AlertDialog) window;
        android.widget.Button last = null;
        for (int which : new int[] {android.content.DialogInterface.BUTTON_NEGATIVE,
                android.content.DialogInterface.BUTTON_POSITIVE}) {
            android.widget.Button button = alert.getButton(which);
            if (button == null || !button.isShown()) continue;
            assertReadable(look + " " + name, button);
            last = button;
        }
        if (last != null) assertRoom(look + " " + name, window, last);
    }

    /** The last button is as far from the edges of the window as the text: 24 dp. */
    private static void assertRoom(String what, android.app.Dialog window, android.widget.Button last) {
        android.view.View decor = window.getWindow().getDecorView();
        android.graphics.Rect inset = new android.graphics.Rect();
        decor.getBackground().getPadding(inset);
        int[] panel = new int[2], button = new int[2];
        decor.getLocationOnScreen(panel);
        last.getLocationOnScreen(button);
        float dp = last.getResources().getDisplayMetrics().density;
        assertEquals(what + ", room beside the button", 24,
                (panel[0] + decor.getWidth() - inset.right - button[0] - last.getWidth()) / dp, 1.5);
        assertEquals(what + ", room below the button", 24,
                (panel[1] + decor.getHeight() - inset.bottom - button[1] - last.getHeight()) / dp, 1.5);
    }

    /** A flat square panel: its colour reaches into all four corners and ends there. A clock has a coloured head. */
    private static void assertSquare(String what, android.app.Dialog window, String look, boolean head) {
        int panel = "metro_dark".equals(look) ? 0xFF1F1F1F : 0xFFFFFFFF;
        android.graphics.Bitmap screen = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        android.view.View decor = window.getWindow().getDecorView();
        android.graphics.Rect inset = new android.graphics.Rect();
        decor.getBackground().getPadding(inset);
        int[] at = new int[2];
        decor.getLocationOnScreen(at);
        int left = at[0] + inset.left, right = at[0] + decor.getWidth() - inset.right - 1;
        int top = at[1] + inset.top, bottom = at[1] + decor.getHeight() - inset.bottom - 1;
        int[][] corners = {{left + 1, top + 1}, {right - 1, top + 1}, {left + 1, bottom - 1}, {right - 1, bottom - 1}};
        for (int[] p : corners) {
            int wanted = head && p[1] == top + 1 ? screen.getPixel(p[0] + (p[0] == left + 1 ? 60 : -60), p[1]) : panel;
            assertEquals(what + ", corner at " + p[0] + "," + p[1], Integer.toHexString(wanted),
                    Integer.toHexString(screen.getPixel(p[0], p[1])));
        }
        assertFalse(what + " has no edge", panel == screen.getPixel(left - 3, (top + bottom) / 2));
    }

    /** Compares the lightest and the darkest spot in the picture of a button: 3 is the least a label may have (the teal of the classic look has 3.7). */
    private static void assertReadable(String look, android.widget.Button button) {
        android.graphics.Rect seen = new android.graphics.Rect();
        assertTrue(look + ": \"" + button.getText() + "\" is not there", button.getGlobalVisibleRect(seen));
        assertEquals(look + ": \"" + button.getText() + "\" is cut off", button.getWidth() + " x " + button.getHeight(),
                seen.width() + " x " + seen.height());
        android.graphics.Bitmap screen = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        int[] at = new int[2];
        button.getLocationOnScreen(at);
        double dark = 1, light = 0;
        // the middle of the button: a border is not a label
        for (int y = at[1] + button.getHeight() / 4; y < at[1] + button.getHeight() * 3 / 4; y++) {
            for (int x = at[0] + button.getWidth() / 6; x < at[0] + button.getWidth() * 5 / 6; x++) {
                int c = screen.getPixel(x, y);
                double l = 0.2126 * linear(android.graphics.Color.red(c)) + 0.7152 * linear(android.graphics.Color.green(c))
                        + 0.0722 * linear(android.graphics.Color.blue(c));
                dark = Math.min(dark, l);
                light = Math.max(light, l);
            }
        }
        double contrast = (light + 0.05) / (dark + 0.05);
        assertTrue(look + ": \"" + button.getText() + "\" contrast " + contrast, contrast >= 3);
    }

    private static double linear(int channel) {
        double c = channel / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    /** The volume bar of the player shows the volume of the phone and must not write it back. */
    @Test
    public void volumeBarOnlyFollows() throws Exception {
        final android.media.AudioManager audio = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        final int before = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
        playBroadcast(); // the player screen closes when there is nothing to play
        final Activity player = show(MediaPlayerActivity.class);
        try {
            // it sits in the menu of the title bar
            final java.lang.reflect.Field field = MediaPlayerActivity.class.getDeclaredField("mVolume");
            field.setAccessible(true);
            await("volume bar", 10000, new Check() {
                public boolean ok() throws Exception {
                    return field.get(player) != null;
                }
            });
            final android.widget.SeekBar bar = (android.widget.SeekBar) field.get(player);
            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 5, 0);
            SystemClock.sleep(1500);
            assertEquals(audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC), bar.getMax());
            assertEquals(5, bar.getProgress());
            onMain(new Call() {
                public void run() {
                    bar.setProgress(2);
                }
            });
            SystemClock.sleep(500);
            assertEquals(5, audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC));
        } finally {
            player.finish();
            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, before, 0);
        }
    }

    @Test
    public void openingSomethingElseEndsTheRecording() throws Exception {
        playBroadcast();
        startRecording();
        SystemClock.sleep(3000);
        open("http://127.0.0.1:" + server.socket.getLocalPort() + "/other.mp3");
        awaitEnd();
        assertNotNull("what was recorded until then is kept", newest());
    }

    /** Ends the recording and gives what the app tells about it. */
    private Intent finishRecording() throws Exception {
        final Intent[] end = new Intent[1];
        BroadcastReceiver listener = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent.getBooleanExtra("finished", false)) end[0] = intent;
            }
        };
        androidx.core.content.ContextCompat.registerReceiver(ctx, listener,
                new IntentFilter(MediaPlaybackService.RECORDING_CHANGED),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
        try {
            onMain(new Call() {
                public void run() throws Exception {
                    service.stopRecording();
                }
            });
            await("the result", 15000, new Check() {
                public boolean ok() {
                    return end[0] != null;
                }
            });
        } finally {
            ctx.unregisterReceiver(listener);
        }
        assertTrue("not saved", end[0].getBooleanExtra("saved", false));
        assertEquals("result", net.sourceforge.servestream.recorder.Recorder.RESULT_STOPPED,
                end[0].getIntExtra("result", -1));
        return end[0];
    }

    /** Looks for every frame of the newest recording in the broadcast. {frames missing in between, frames there again} */
    private int[] compare(Station station, int seconds) throws Exception {
        Recording r = newest();
        assertNotNull("the recording is not in the list", r);
        assertTrue(r.name, r.name.endsWith(".aac"));
        List<byte[]> frames = Station.split(read(ctx.getContentResolver().openInputStream(Uri.parse(r.playUri()))));
        int missing = 0, again = 0, last = -1;
        for (int i = 0; i < frames.size(); i++) {
            Integer place = station.places.get(Station.sum(frames.get(i)));
            assertNotNull("a frame that was not sent", place);
            int all = station.frames.size(), step = (place - last + all) % all; // it begins anew after three minutes
            if (last >= 0 && step != 1) {
                android.util.Log.i("RecorderTest", "frame " + i + " of " + frames.size() + " is " + place + " after " + last);
                if (step == 0 || step > all / 2) again += (all - step) % all + 1;
                else missing += step - 1;
            }
            last = place;
        }
        assertTrue(frames.size() + " frames", frames.size() * Station.FRAME > seconds * 1000);
        return new int[] {missing, again};
    }

    /**
     * SBS and others: the address only names the stream, for a while. Seen on a vivo X300 Ultra:
     * it played, but could not be recorded. And when the name runs out or the server is away for a
     * moment, the recording goes on without a frame missing.
     */
    @Test
    public void stationThatNamesItsStream() throws Exception {
        final Station station = new Station(asset("sweep180.aac"));
        station.start();
        Activity player = null;
        try {
            play(station.address("/api/live"));
            // the station has been on the air for half a minute, the listener has not
            long since = service.position();
            assertTrue("the clock of the player shows " + since + " ms", since < 15000);
            int asked = station.asked.get();
            startRecording();
            assertTrue("the recorder did not ask for itself", station.asked.get() > asked);
            SystemClock.sleep(6000);

            // the name runs out, at different moments
            for (int i = 0; i < 4; i++) {
                station.token++;
                SystemClock.sleep(5300);
            }
            assertTrue("the recording ended", service.isRecording());

            asked = station.asked.get();
            station.token++;
            station.down = true;
            await("the recorder notices", 30000, new Check() {
                public boolean ok() throws Exception {
                    return service.getRecordingStart() == 0;
                }
            });
            assertTrue("the recording ended", service.isRecording());
            player = show(MediaPlayerActivity.class);
            shot("recording_break");
            station.down = false;
            await("the recording goes on", 30000, new Check() {
                public boolean ok() throws Exception {
                    return service.getRecordingStart() > 0;
                }
            });
            assertTrue("no new name", station.asked.get() > asked);
            SystemClock.sleep(6000);

            Intent end = finishRecording();
            assertEquals("missing", null, end.getStringExtra("lost"));
            int[] found = compare(station, 30);
            assertEquals("frames missing", 0, found[0]);
            assertEquals("frames there again", 0, found[1]);
        } finally {
            if (player != null) player.finish();
            station.socket.close();
        }
    }

    /**
     * A Windows Media station (mms://), which nobody runs any more: it is heard, its time counts from when the listener
     * came (the station has been on the air for an hour), and it is recorded.
     */
    @Test
    public void windowsMediaIsHeardAndRecorded() throws Exception {
        MmsServer media = new MmsServer(asset("sweep60.asf"));
        try {
            play(media.address("/live"));
            await("three seconds of it", 20000, new Check() {
                public boolean ok() throws Exception {
                    return service.position() >= 3000;
                }
            });
            long since = service.position();
            assertTrue("the clock of the player shows " + since + " ms", since < 30000);
            assertEquals("a broadcast has no length", 0, service.duration());
            assertEquals("[header /live, sound /live]", media.asked.toString());

            startRecording();
            SystemClock.sleep(6000);
            onMain(new Call() {
                public void run() throws Exception {
                    service.stopRecording();
                }
            });
            awaitEnd();
            Recording r = newest();
            assertNotNull("the recording is not in the list", r);
            assertTrue(r.name, r.name.endsWith(".mka"));
            if (android.os.Build.VERSION.SDK_INT != 29) { // (Android 10 lets only its own player open a recording, and that knows no WMA)
                open(r.playUri());
                await("the recording plays", 30000, new Check() {
                    public boolean ok() throws Exception {
                        return service.isPlaying() && service.position() > 500 && service.duration() > 5000 && service.duration() < 30000;
                    }
                });
            }
        } finally {
            media.close();
        }
    }

    /** 50 minutes of MP3 as an ordinary file on a server: the ten seconds of tone10.mp3 again and again. */
    private static final class LongFile extends Thread {
        static final int TIMES = 300;
        final ServerSocket socket = new ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"));
        final byte[] sound;

        LongFile(byte[] mp3) throws Exception {
            sound = mp3; // (nothing but frames)
            setDaemon(true);
            start();
        }

        @Override
        public void run() {
            while (!socket.isClosed()) {
                try {
                    final Socket s = socket.accept();
                    new Thread(new Runnable() {
                        public void run() {
                            try {
                                serve(s);
                                s.close();
                            } catch (Exception ignored) {
                                // the listener left
                            }
                        }
                    }).start();
                } catch (Exception ignored) {
                }
            }
        }

        private void serve(Socket s) throws Exception {
            StringBuilder text = new StringBuilder();
            while (text.indexOf("\r\n\r\n") < 0) {
                int c = s.getInputStream().read();
                if (c < 0) return;
                text.append((char) c);
            }
            long size = (long) sound.length * TIMES, at = 0;
            java.util.regex.Matcher range = java.util.regex.Pattern.compile("(?i)\r\nRange: *bytes=(\\d+)-").matcher(text);
            boolean part = range.find();
            if (part) at = Long.parseLong(range.group(1));
            s.getOutputStream().write(("HTTP/1.1 " + (part ? "206 Partial Content\r\nContent-Range: bytes " + at + "-" + (size - 1) + "/" + size
                    : "200 OK") + "\r\nContent-Type: audio/mpeg\r\nAccept-Ranges: bytes\r\nContent-Length: " + (size - at)
                    + "\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
            while (at < size && !text.toString().startsWith("HEAD")) {
                int from = (int) (at % sound.length);
                s.getOutputStream().write(sound, from, sound.length - from);
                at += sound.length - from;
            }
        }
    }

    /** One can go to any place in a long file, also beyond 35:47 (2 147 483 ms, where a number had run over). */
    @Test
    public void farIntoALongFile() throws Exception {
        final LongFile file = new LongFile(asset("tone10.mp3"));
        try {
            play("http://127.0.0.1:" + file.socket.getLocalPort() + "/long.mp3");
            assertTrue("it is " + service.duration() + " ms long", Math.abs(service.duration() - 3009000) < 20000);
            for (final int minute : new int[] {45, 10, 36}) {
                onMain(new Call() {
                    public void run() throws Exception {
                        service.seek(minute * 60000L);
                    }
                });
                await("minute " + minute, 20000, new Check() {
                    public boolean ok() throws Exception {
                        long ahead = service.position() - minute * 60000L;
                        return service.isPlaying() && ahead > 1000 && ahead < 15000;
                    }
                });
            }
        } finally {
            file.socket.close();
        }
    }

    /** A radio server that is away for a while: the recording goes on in the same file and says what is missing. */
    @Test
    public void saysWhatIsMissingAfterABreak() throws Exception {
        final Station station = new Station(asset("sweep180.aac"));
        station.start();
        try {
            play(station.address("/ice"));
            startRecording();
            SystemClock.sleep(6000);
            station.down = true;
            await("the recorder notices", 30000, new Check() {
                public boolean ok() throws Exception {
                    return service.getRecordingStart() == 0;
                }
            });
            SystemClock.sleep(15000);
            station.down = false;
            await("the recording goes on", 40000, new Check() {
                public boolean ok() throws Exception {
                    return service.getRecordingStart() > 0;
                }
            });
            SystemClock.sleep(6000);

            Intent end = finishRecording();
            int[] found = compare(station, 10);
            assertEquals("frames there again", 0, found[1]);
            long missing = Math.round(found[0] * Station.FRAME / 1000);
            assertTrue(missing + " s missing", missing >= 8 && missing <= 40);
            String said = end.getStringExtra("lost");
            boolean right = false;
            for (long t = missing - 2; t <= missing + 2; t++) {
                right |= ctx.getString(R.string.recording_lost_connection, MusicUtils.makeTimeString(ctx, t)).equals(said);
            }
            assertTrue(missing + " s are missing, it says: " + said, right);
            assertFalse("blames the phone", end.getBooleanExtra("asleep", true));
        } finally {
            station.socket.close();
        }
    }

    private static int toasts(Context ctx) throws Exception {
        int count = 0;
        for (String line : shell("dumpsys notification").split("\n")) {
            if (line.contains("ToastRecord{") && line.contains(ctx.getPackageName())) count++;
        }
        return count;
    }

    private boolean resultShown() {
        for (android.service.notification.StatusBarNotification n : ((android.app.NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE)).getActiveNotifications()) {
            if (n.getId() == 4) return true;
        }
        return false;
    }

    /** Several tries on a station that cannot be recorded: their messages do not come up later, over a recording that works. */
    @Test
    public void failuresAreNotToldLater() throws Exception {
        Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 23);
        final Station station = new Station(asset("sweep180.aac"));
        station.start();
        play(station.address("/ice"));
        final Activity player = show(MediaPlayerActivity.class);
        final Call tap = new Call() {
            public void run() {
                player.findViewById(R.id.record_button).performClick();
            }
        };
        try {
            await("the record button", 10000, new Check() {
                public boolean ok() {
                    return player.findViewById(R.id.record_button).isShown();
                }
            });
            station.full = true;
            for (int i = 0; i < 5; i++) {
                onMain(tap);
                SystemClock.sleep(200);
                await("try " + i, 20000, new Check() {
                    public boolean ok() throws Exception {
                        return !service.isRecording();
                    }
                });
                SystemClock.sleep(300);
            }
            int waiting = toasts(ctx);
            assertTrue("no message", waiting >= 1);
            assertTrue(waiting + " messages wait", waiting <= 1);
            assertTrue("no notification", resultShown());

            station.full = false;
            onMain(tap);
            await("the file starts to fill", 40000, new Check() {
                public boolean ok() throws Exception {
                    return service.getRecordingStart() > 0;
                }
            });
            assertEquals("messages about the earlier tries", 0, toasts(ctx));
            assertFalse("notification about the earlier tries", resultShown());
            SystemClock.sleep(3000);
            finishRecording();
        } finally {
            player.finish();
            station.socket.close();
        }
    }

    /**
     * A station on the internet, given as an argument (see smoke.sh); with "cut" the network goes
     * away for a while. For the ones in the bug report of 2026-12-26 and others of their kind.
     */
    @Test
    public void realStation() throws Exception {
        Bundle arguments = InstrumentationRegistry.getArguments();
        String address = arguments.getString("station");
        Assume.assumeTrue(address != null);
        boolean cut = "1".equals(arguments.getString("cut"));
        play(address);
        startRecording();
        SystemClock.sleep(15000);
        if (cut) {
            try {
                shell("cmd connectivity airplane-mode enable");
                SystemClock.sleep(20000);
            } finally {
                shell("cmd connectivity airplane-mode disable");
            }
            SystemClock.sleep(5000);
            assertTrue("the recording ended", service.isRecording());
            await("the recording goes on", 120000, new Check() {
                public boolean ok() throws Exception {
                    return service.getRecordingStart() > 0;
                }
            });
            SystemClock.sleep(15000);
        }
        Intent end = finishRecording();
        Recording r = newest();
        assertNotNull("the recording is not in the list", r);
        android.media.MediaMetadataRetriever file = new android.media.MediaMetadataRetriever();
        file.setDataSource(ctx, Uri.parse(r.playUri()));
        long length = Long.parseLong(file.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION));
        file.release();
        Bundle told = new Bundle();
        told.putString("recorded", r.name.substring(r.name.lastIndexOf('.')) + ", " + length / 1000.0 + " s, "
                + r.size / 1024 + " kB, " + (end.getStringExtra("lost") == null ? "nothing missing" : end.getStringExtra("lost")));
        InstrumentationRegistry.getInstrumentation().sendStatus(0, told);
        assertTrue("length " + length, length > (cut ? 25000 : 12000));
    }
}
