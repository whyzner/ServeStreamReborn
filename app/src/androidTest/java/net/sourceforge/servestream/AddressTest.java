package net.sourceforge.servestream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.ServiceConnection;
import android.database.Cursor;
import android.database.DatabaseErrorHandler;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.IBinder;
import android.os.SystemClock;
import android.preference.PreferenceManager;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.database.StreamDatabase;
import net.sourceforge.servestream.preference.PreferenceConstants;
import net.sourceforge.servestream.provider.Media;
import net.sourceforge.servestream.service.IMediaPlaybackService;
import net.sourceforge.servestream.service.MediaPlaybackService;
import net.sourceforge.servestream.transport.TransportFactory;
import net.sourceforge.servestream.utils.BackupUtils;
import net.sourceforge.servestream.utils.MusicUtils;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Addresses: what is made of what was typed, what older versions made of it, and rtsp that is heard. */
@RunWith(AndroidJUnit4.class)
public class AddressTest {
    private Context ctx;
    private IMediaPlaybackService service;
    private ServiceConnection connection;

    /** The app with a list of stations of its own, so that the one on the device is left alone. */
    private static final class OtherList extends ContextWrapper {
        OtherList(Context base) {
            super(base);
        }

        @Override
        public File getDatabasePath(String name) {
            return super.getDatabasePath("addresstest_" + name);
        }

        @Override
        public SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory) {
            return SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory);
        }

        @Override
        public SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory,
                DatabaseErrorHandler errors) {
            return SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory);
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }
    }

    @Before
    public void setUp() {
        ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        remove();
    }

    @After
    public void tearDown() throws Exception {
        remove();
        if (connection != null) {
            onMain(new Call() {
                public void run() throws Exception {
                    service.stop();
                }
            });
            PreferenceManager.getDefaultSharedPreferences(ctx).edit().remove(PreferenceConstants.USE_FFMPEG_PLAYER)
                    .remove(PreferenceConstants.TIME_SHIFT).commit();
            SystemClock.sleep(1000);
            ctx.unbindService(connection);
        }
    }

    private void remove() {
        SQLiteDatabase.deleteDatabase(new OtherList(ctx).getDatabasePath(StreamDatabase.DATABASE_NAME));
    }

    private static String made(String typed) {
        Uri uri = TransportFactory.getUri(typed);
        return uri == null ? null : uri.toString();
    }

    @Test
    public void whatIsMadeOfWhatIsTyped() {
        String[][] all = {
                {"rtsp://a.example/live", "rtsp://a.example:554/live"},
                {"rtsp://a.example:8554/live?x=1#part", "rtsp://a.example:8554/live?x=1#part"},
                {"rtsp://a.example:80/live", "rtsp://a.example:80/live"},
                {"rtsp://me:pw@a.example/live", "rtsp://me:pw@a.example:554/live"},
                {"rtsp://a.example", "rtsp://a.example:554"},
                {"rtsp://[::1]/live", "rtsp://[::1]:554/live"},
                // a shortcut or the station for Bluetooth of an older version
                {"rtsp://a.example:80/live#a.example", "rtsp://a.example:554/live"},
                {"rtsp://a.example:80/live#a.example:80", "rtsp://a.example:554/live"},
                {"rtsp://a.example:8554/live#a.example:8554", "rtsp://a.example:8554/live"},
                {"rtsp://me:pw@a.example:80/live#me:pw@a.example", "rtsp://me:pw@a.example:554/live"},
                {"rtsp://a.example/live#a.example.com", "rtsp://a.example:554/live#a.example.com"},
                {"mms://a.example/live", "mms://a.example/live"},
                {"mms://a.example:-1:-1/live?x=:-1", "mms://a.example/live?x=:-1"},
                {"mmsh://a.example:-1", "mmsh://a.example"},
                {"mmst://a.example:1755/live", "mmst://a.example:1755/live"},
                {"rtmp://a.example/live", "rtmp://a.example:1935/live"},
                {"http://a.example/live", "http://a.example:80/live"},
                {"http://me:p%40w@a.example/x", "http://me:p%40w@a.example:80/x"},
                {"http://[::1]:8000/live", "http://[::1]:8000/live"},
                {"http://my_radio.example/live", "http://my_radio.example:80/live"},
                {"Http://a.example/Live", "http://a.example:80/Live"},
                {"HTTPS://a.example/live", "https://a.example:443/live"},
                // nothing that could be opened. Some of these ended the app.
                {"http:abc", null}, {"http://", null}, {"http:///x", null}, {"http://a.example:port/x", null}, {"https:abc", null},
                {"rtsp:abc", null}, {"rtsp://", null}, {"rtsp:///x", null}, {"rtsp://a.example:port/x", null},
                {"rtmp:abc", null}, {"rtmp://", null}, {"rtmp://a.example:port/x", null},
                {"mms:abc", null}, {"mms://", null}, {"", null}, {"abc", null}, {":", null}, {"http", null},
        };
        StringBuilder wrong = new StringBuilder();
        for (String[] one : all) {
            String made;
            try {
                made = made(one[0]);
            } catch (RuntimeException e) {
                made = e.toString();
            }
            if (one[1] == null ? made != null : !one[1].equals(made)) {
                wrong.append("\n").append(one[0]).append(" became ").append(made).append(" instead of ").append(one[1]);
            }
        }
        assertEquals("", wrong.toString());
        for (String odd : new String[] {"rtsp://a.example/100%", "rtmp://a.example/%zz", "http://a.example/%"}) {
            assertNotNull(odd, TransportFactory.getUri(odd)); // (a stray "%" ended the app, too)
        }
    }

    /** Playing a station of the list finds it there: it is not added a second time. */
    @Test
    public void playedStationIsNotAddedAgain() {
        StreamDatabase db = new StreamDatabase(new OtherList(ctx));
        try {
            for (String typed : new String[] {"http://a.example/live", "https://me:pw@a.example/x?y=z#part", "rtsp://a.example/live",
                    "rtsp://me:pw@a.example:8554/live#part", "rtmp://a.example/live", "http://[::1]:8000/live", "rtsp://[::1]/live", "http://me:p%40w:x@a.example/live", "mms://a.example/live", "mmsh://a.example/live?x=y",
                    "mmst://a.example:1755/live", "file:///sdcard/a b.mp3"}) {
                Uri uri = TransportFactory.getUri(typed);
                assertNull(typed + " is there already", TransportFactory.findUri(db, uri));
                UriBean station = TransportFactory.getTransport(uri.getScheme()).createUri(uri);
                station.setNickname("My station");
                db.saveUri(station);
                assertFalse(station.getUri().toString(), station.getUri().toString().contains(":-1"));
                // as the list does it when a station is tapped
                UriBean found = TransportFactory.findUri(db, TransportFactory.getUri(station.getUri().toString()));
                assertNotNull(typed + " is not found again as " + station.getUri(), found);
                assertEquals(typed, station.getId(), found.getId());
            }
        } finally {
            db.close();
        }
    }

    private static final String[][] OLD = {
            // name, protocol, user, password, server, port, path, reference; then the name and the address it has to have
            {"rtsp://a.example:80/live#a.example:80", "rtsp", null, null, "a.example", "80", "/live", "a.example",
                    "rtsp://a.example:554/live", "rtsp://a.example:554/live"},
            {"Played", "rtsp", null, null, "a.example", "80", "/live", "a.example:80", "Played", "rtsp://a.example:554/live"},
            {"With a port", "rtsp", null, null, "b.example", "8554", "/live", "b.example:8554", "With a port", "rtsp://b.example:8554/live"},
            {"rtsp://c.example:80/live#me:pw@c.example:80", "rtsp", "me", "pw", "c.example", "80", "/live", "me:pw@c.example",
                    "rtsp://c.example:554/live", "rtsp://me:pw@c.example:554/live"},
            {"mms://d.example/live", "mms", null, null, "d.example", "-1", "/live", null, "mms://d.example/live", "mms://d.example/live"},
            {"mms://d.example:-1/live", "mms", null, null, "d.example:-1", "-1", "/live", null, "mms://d.example/live", "mms://d.example/live"},
            {"Twice", "mmsh", null, null, "e.example:-1:-1", "-1", "/live", null, "Twice", "mmsh://e.example/live"},
            {"Web", "http", null, null, "f.example", "80", "/live", "f.example", "Web", "http://f.example:80/live#f.example"},
    };

    private static void assertPutRight(List<UriBean> stations, int from) {
        for (int i = from; i < OLD.length; i++) {
            UriBean station = stations.get(i - from);
            assertEquals(OLD[i][8], station.getNickname());
            assertEquals(OLD[i][0], OLD[i][9], station.getUri().toString());
        }
    }

    @Test
    public void stationsOfAnOlderVersionArePutRight() {
        Context other = new OtherList(ctx);
        new StreamDatabase(other).close();
        SQLiteDatabase db = SQLiteDatabase.openDatabase(other.getDatabasePath(StreamDatabase.DATABASE_NAME).getPath(), null,
                SQLiteDatabase.OPEN_READWRITE);
        for (int i = 0; i < OLD.length; i++) {
            String[] row = new String[9];
            row[0] = String.valueOf(i + 1);
            System.arraycopy(OLD[i], 0, row, 1, 8);
            db.execSQL("INSERT INTO streams (listposition, nickname, protocol, username, password, hostname, port, path, reference, favorite, lastconnect)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, 5)", row);
        }
        db.setVersion(6);
        db.close();

        StreamDatabase now = new StreamDatabase(other);
        List<UriBean> stations = now.getUris();
        now.close();
        assertEquals(OLD.length, stations.size());
        assertPutRight(stations, 0);
        for (UriBean station : stations) {
            assertTrue("no longer a favourite", station.isFavorite());
            assertEquals(5, station.getLastConnect());
        }
    }

    @Test
    public void backupOfAnOlderVersionIsPutRight() throws Exception {
        Context other = new OtherList(ctx);
        String[] names = {"nickname", "protocol", "username", "password", "hostname", "port", "path", "reference"};
        org.json.JSONArray list = new org.json.JSONArray();
        for (String[] old : OLD) {
            org.json.JSONObject one = new org.json.JSONObject();
            for (int i = 0; i < names.length; i++) {
                if (old[i] != null) one.put(names[i], i == 5 ? (Object) Integer.valueOf(old[i]) : old[i]);
            }
            list.put(one);
        }
        String backup = new org.json.JSONObject().put("backup", new org.json.JSONObject().put("uri", list)).toString();
        BackupUtils.Counts counts = BackupUtils.readBackup(other, new ByteArrayInputStream(backup.getBytes("UTF-8")));
        // the second one and the sixth are the first and the fifth once more
        assertEquals(OLD.length - 2, counts.stations);
        StreamDatabase db = new StreamDatabase(other);
        List<UriBean> stations = db.getUris();
        db.close();
        stations.add(1, stations.get(0));
        stations.add(5, stations.get(4));
        for (int i = 0; i < OLD.length; i++) {
            assertEquals(OLD[i][0], OLD[i][9], stations.get(i).getUri().toString());
        }
        // and once more: nothing is added
        counts = BackupUtils.readBackup(other, new ByteArrayInputStream(backup.getBytes("UTF-8")));
        assertEquals(0, counts.stations);
    }

    /* ---- rtsp ---- */

    /**
     * A small rtsp server: /mp3 (MPEG audio, which the player of the system does not know in rtsp) and
     * /pcmu (what telephones speak), sent inside the connection or by UDP, whatever is asked for.
     */
    private static final class Rtsp extends Thread {
        final ServerSocket socket;
        final List<String> asked = Collections.synchronizedList(new ArrayList<String>());
        final byte[] mp3;

        Rtsp(byte[] mp3) throws Exception {
            this.mp3 = mp3;
            socket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
            setDaemon(true);
        }

        String address(String path) {
            return "rtsp://127.0.0.1:" + socket.getLocalPort() + path;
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

        private void serve(final Socket s) throws Exception {
            DataInputStream in = new DataInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            DatagramSocket[] udp = null;
            int[] to = null;
            try {
                while (true) {
                    int first = in.read();
                    if (first < 0) return;
                    if (first == '$') { // what the listener reports (RTCP), inside the connection
                        in.read();
                        in.skipBytes(in.readUnsignedShort());
                        continue;
                    }
                    StringBuilder text = new StringBuilder().append((char) first);
                    while (text.indexOf("\r\n\r\n") < 0) {
                        int c = in.read();
                        if (c < 0) return;
                        text.append((char) c);
                    }
                    String request = text.toString().trim(), url = request.split(" ")[1], number = "0", transport = null;
                    for (String line : request.split("\r\n")) {
                        String lower = line.toLowerCase(java.util.Locale.US);
                        if (lower.startsWith("cseq:")) number = line.substring(5).trim();
                        if (lower.startsWith("transport:")) transport = line.substring(10).trim();
                    }
                    asked.add(request.split("\r\n")[0]);
                    final boolean speech = url.contains("/pcmu");
                    String head = "", body = "";
                    if (request.startsWith("OPTIONS")) {
                        head = "Public: OPTIONS, DESCRIBE, SETUP, TEARDOWN, PLAY\r\n";
                    } else if (request.startsWith("DESCRIBE")) {
                        if (!url.endsWith("/pcmu") && !url.endsWith("/mp3")) { // as a server that does not know "/mp3#127.0.0.1"
                            out.write(("RTSP/1.0 404 Not Found\r\nCSeq: " + number + "\r\n\r\n").getBytes("UTF-8"));
                            continue;
                        }
                        body = "v=0\r\no=- 1 1 IN IP4 127.0.0.1\r\ns=Test\r\nc=IN IP4 0.0.0.0\r\nt=0 0\r\na=control:*\r\na=range:npt=now-\r\n"
                                + (speech ? "m=audio 0 RTP/AVP 0\r\na=rtpmap:0 PCMU/8000\r\n" : "m=audio 0 RTP/AVP 14\r\na=rtpmap:14 MPA/90000\r\n")
                                + "a=control:track1\r\n";
                        head = "Content-Base: " + url + "/\r\nContent-Type: application/sdp\r\nContent-Length: " + body.length() + "\r\n";
                    } else if (request.startsWith("SETUP")) {
                        if (transport != null && transport.contains("interleaved")) {
                            head = "Transport: RTP/AVP/TCP;unicast;interleaved=0-1;ssrc=12345678\r\n";
                        } else {
                            java.util.regex.Matcher port = java.util.regex.Pattern.compile("client_port=(\\d+)-(\\d+)").matcher(String.valueOf(transport));
                            assertTrue(transport, port.find());
                            to = new int[] {Integer.parseInt(port.group(1)), Integer.parseInt(port.group(2))};
                            for (int p = 20000; udp == null; p += 2) {
                                try {
                                    udp = new DatagramSocket[] {new DatagramSocket(p, InetAddress.getByName("127.0.0.1")), null};
                                    udp[1] = new DatagramSocket(p + 1, InetAddress.getByName("127.0.0.1"));
                                } catch (java.net.BindException e) {
                                    if (udp != null) udp[0].close();
                                    udp = null;
                                }
                            }
                            head = "Transport: RTP/AVP/UDP;unicast;client_port=" + to[0] + "-" + to[1] + ";server_port=" + udp[0].getLocalPort()
                                    + "-" + udp[1].getLocalPort() + ";ssrc=12345678\r\n";
                        }
                        head += "Session: 4711;timeout=60\r\n";
                    } else if (request.startsWith("PLAY")) {
                        head = "Session: 4711\r\nRange: npt=now-\r\nRTP-Info: url=" + url + (url.endsWith("/") ? "" : "/") + "track1;seq=1;rtptime=0\r\n";
                    } else {
                        head = "Session: 4711\r\n";
                    }
                    synchronized (out) {
                        out.write(("RTSP/1.0 200 OK\r\nCSeq: " + number + "\r\n" + head + "\r\n" + body).getBytes("UTF-8"));
                        out.flush();
                    }
                    if (request.startsWith("TEARDOWN")) return;
                    if (request.startsWith("PLAY")) send(s, out, udp, to, speech);
                }
            } finally {
                if (udp != null) {
                    udp[0].close();
                    udp[1].close();
                }
            }
        }

        private void send(final Socket s, final OutputStream out, final DatagramSocket[] udp, final int[] to, final boolean speech) {
            Thread t = new Thread(new Runnable() {
                public void run() {
                    try {
                        final long began = SystemClock.elapsedRealtime();
                        long at = 0; // samples
                        int rate = speech ? 8000 : 44100, next = 0;
                        for (int n = 0; !s.isClosed(); n++) {
                            byte[] sound;
                            int samples;
                            if (speech) {
                                samples = 160;
                                sound = new byte[samples];
                                for (int i = 0; i < samples; i++) sound[i] = (byte) (((at + i) / 8) % 2 == 0 ? 0x90 : 0x10); // 500 Hz
                            } else {
                                // frames of MPEG 1 layer 3
                                int[] kbps = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
                                int[] rates = {44100, 48000, 32000};
                                if (next + 4 > mp3.length || (mp3[next] & 0xff) != 0xff) next = first(mp3);
                                rate = rates[(mp3[next + 2] >> 2) & 3];
                                int size = 144000 * kbps[(mp3[next + 2] >> 4) & 15] / rate + ((mp3[next + 2] >> 1) & 1);
                                if (next + size > mp3.length) {
                                    next = first(mp3);
                                    n--;
                                    continue;
                                }
                                samples = 1152;
                                sound = new byte[4 + size]; // (RFC 2250: four bytes before the sound)
                                System.arraycopy(mp3, next, sound, 4, size);
                                next += size;
                            }
                            int clock = (int) (speech ? at : at * 90000 / rate);
                            if (n % 200 == 0) {
                                long ntp = System.currentTimeMillis() + 2208988800000L;
                                ByteBuffer report = ByteBuffer.allocate(28).putInt(0x80c80006).putInt(0x12345678).putInt((int) (ntp / 1000))
                                        .putInt((int) ((ntp % 1000 << 32) / 1000)).putInt(clock).putInt(n).putInt(n * sound.length);
                                put(1, report.array());
                            }
                            put(0, ByteBuffer.allocate(12 + sound.length).put((byte) 0x80).put((byte) (speech ? 0 : 14)).putShort((short) (n + 1))
                                    .putInt(clock).putInt(0x12345678).put(sound).array());
                            at += samples;
                            long wait = began + at * 1000 / rate - 300 - SystemClock.elapsedRealtime(); // (300 ms at once)
                            if (wait > 0) SystemClock.sleep(wait);
                        }
                    } catch (Exception ignored) {
                    }
                }

                private void put(int channel, byte[] packet) throws Exception {
                    if (udp != null) {
                        udp[channel].send(new DatagramPacket(packet, packet.length, InetAddress.getByName("127.0.0.1"), to[channel]));
                        return;
                    }
                    synchronized (out) {
                        out.write(ByteBuffer.allocate(4 + packet.length).put((byte) '$').put((byte) channel).putShort((short) packet.length)
                                .put(packet).array());
                        out.flush();
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        private static int first(byte[] mp3) {
            int i = 0;
            if (mp3[0] == 'I' && mp3[1] == 'D') i = 10 + (mp3[6] << 21 | mp3[7] << 14 | mp3[8] << 7 | mp3[9]);
            while ((mp3[i] & 0xff) != 0xff || (mp3[i + 1] & 0xe0) != 0xe0) i++;
            return i;
        }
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
        if (error[0] != null) throw new AssertionError(error[0]);
    }

    private static byte[] asset(String name) throws Exception {
        InputStream in = InstrumentationRegistry.getInstrumentation().getContext().getAssets().open(name);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bytes.write(buf, 0, n);
        in.close();
        return bytes.toByteArray();
    }

    private void hear(Rtsp server, String path, boolean ffmpeg) throws Exception {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit().putBoolean(PreferenceConstants.USE_FFMPEG_PLAYER, ffmpeg).commit();
        server.asked.clear();
        Uri uri = TransportFactory.getUri(server.address(path));
        UriBean station = TransportFactory.getTransport(uri.getScheme()).createUri(uri);
        final long[] list = MusicUtils.storeFile(ctx, station.getScrubbedUri().toString());
        assertEquals(1, list.length);
        onMain(new Call() {
            public void run() throws Exception {
                service.open(list, 0);
            }
        });
        String what = path + (ffmpeg ? " with FFmpeg" : "");
        long end = SystemClock.elapsedRealtime() + 40000, reached = 0;
        while (SystemClock.elapsedRealtime() < end && reached < 3000) {
            reached = service.isPlaying() ? service.position() : 0;
            SystemClock.sleep(200);
        }
        List<String> asked = new ArrayList<>(server.asked);
        android.util.Log.i("AddressTest", what + ": " + reached + " ms, " + asked);
        assertTrue(what + " was not heard: " + reached + " ms, " + asked, reached >= 3000);
        boolean described = false;
        for (String line : asked) {
            if (line.startsWith("DESCRIBE")) {
                described = true;
                assertEquals(what, "DESCRIBE " + server.address(path) + " RTSP/1.0", line);
            }
        }
        assertTrue(what + ": " + asked, described);
        onMain(new Call() {
            public void run() throws Exception {
                service.stop();
            }
        });
    }

    private void bind() throws Exception {
        final CountDownLatch connected = new CountDownLatch(1);
        ServiceConnection c = new ServiceConnection() {
            public void onServiceConnected(ComponentName name, IBinder binder) {
                service = IMediaPlaybackService.Stub.asInterface(binder);
                connected.countDown();
            }

            public void onServiceDisconnected(ComponentName name) {
            }
        };
        assertTrue(ctx.bindService(new Intent(ctx, MediaPlaybackService.class), c, Context.BIND_AUTO_CREATE));
        assertTrue("service did not connect", connected.await(30, TimeUnit.SECONDS));
        connection = c;
    }

    @Test
    public void rtspIsHeard() throws Exception {
        bind();
        Rtsp server = new Rtsp(asset("tone10.mp3"));
        server.start();
        try {
            hear(server, "/pcmu", false); // the player of the system
            hear(server, "/mp3", false);  // which does not know this one: FFmpeg gets its turn
            hear(server, "/mp3", true);
        } finally {
            server.socket.close();
        }
    }

    /* ---- user name and password ---- */

    private static final String NAME = "Guarded Radio";
    private static final String USER = "listener", PASSWORD = "p@ss:w/o#rd 1%";

    /** An http server: /live.mp3 wants a user name and a password, /moved too and leads to another server, /open.mp3 wants none. */
    private static final class Guarded extends Thread {
        final ServerSocket socket;
        final byte[] mp3;
        final List<String> asked = Collections.synchronizedList(new ArrayList<String>());
        volatile String elsewhere;

        Guarded(byte[] mp3) throws Exception {
            this.mp3 = mp3;
            socket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
            setDaemon(true);
            start();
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
            StringBuilder text = new StringBuilder();
            while (text.indexOf("\r\n\r\n") < 0) {
                int c = s.getInputStream().read();
                if (c < 0) return;
                text.append((char) c);
            }
            String who = null;
            for (String line : text.toString().split("\r\n")) {
                if (line.toLowerCase(java.util.Locale.US).startsWith("authorization: basic ")) {
                    who = new String(android.util.Base64.decode(line.substring(21).trim(), 0), "UTF-8");
                }
            }
            String path = text.toString().split(" ")[1];
            asked.add(path + " by " + who);
            OutputStream out = s.getOutputStream();
            if (!path.equals("/open.mp3") && !(USER + ":" + PASSWORD).equals(who)) {
                out.write("HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Basic realm=\"radio\"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes("UTF-8"));
                return;
            }
            if (path.equals("/moved")) {
                out.write(("HTTP/1.1 302 Found\r\nLocation: " + elsewhere + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
                return;
            }
            out.write("HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\nicy-name: Guarded\r\n\r\n".getBytes("UTF-8"));
            if (text.toString().startsWith("HEAD")) return;
            out.write(mp3, 0, 64000); // four seconds at once
            for (int at = 64000; ; at = (at + 1600) % (mp3.length - 1600)) {
                out.write(mp3, at, 1600);
                out.flush();
                SystemClock.sleep(100);
            }
        }
    }

    private void hear(UriBean station, String what) throws Exception {
        final long[] list = MusicUtils.storeFile(ctx, station.getScrubbedUri().toString()); // as the list of stations does it
        onMain(new Call() {
            public void run() throws Exception {
                service.open(list, 0);
            }
        });
        long end = SystemClock.elapsedRealtime() + 40000, reached = 0;
        while (SystemClock.elapsedRealtime() < end && reached < 2500) {
            reached = service.isPlaying() ? service.position() : 0;
            SystemClock.sleep(200);
        }
        assertTrue(what + " was not heard: " + reached + " ms", reached >= 2500);
        assertFalse(what + ": the password is in what plays: " + service.getMediaUri(), String.valueOf(service.getMediaUri()).contains("@"));
    }

    /** A station with a user name and a password is heard and recorded, and no other server is told them. */
    @Test
    public void stationWithAPasswordIsHeard() throws Exception {
        bind();
        byte[] mp3 = asset("tone10.mp3");
        Guarded server = new Guarded(mp3), other = new Guarded(mp3);
        server.elsewhere = "http://localhost:" + other.socket.getLocalPort() + "/open.mp3";
        StreamDatabase db = new StreamDatabase(ctx);
        try {
            UriBean[] stations = new UriBean[2];
            for (int i = 0; i < 2; i++) {
                Uri uri = TransportFactory.getUri(server.address(i == 0 ? "/live.mp3" : "/moved"));
                stations[i] = TransportFactory.getTransport(uri.getScheme()).createUri(uri);
                stations[i].setNickname(NAME);
                stations[i].setUsername(USER); // as the editor does it
                stations[i].setPassword(PASSWORD);
                db.saveUri(stations[i]);
                UriBean found = TransportFactory.findUri(db, TransportFactory.getUri(stations[i].getUri().toString()));
                assertNotNull("not found again: " + stations[i].getUri(), found);
                assertEquals(stations[i].getId(), found.getId());
            }
            hear(stations[0], "the station");
            onMain(new Call() {
                public void run() throws Exception {
                    assertTrue(service.canRecord());
                    service.startRecording();
                }
            });
            long end = SystemClock.elapsedRealtime() + 20000;
            while (service.getRecordingStart() <= 0 && SystemClock.elapsedRealtime() < end) SystemClock.sleep(200);
            assertTrue("it is not recorded: " + server.asked, service.getRecordingStart() > 0);
            SystemClock.sleep(3000);
            onMain(new Call() {
                public void run() throws Exception {
                    service.stopRecording();
                }
            });
            hear(stations[1], "the station that leads to another server");
            PreferenceManager.getDefaultSharedPreferences(ctx).edit().putBoolean(PreferenceConstants.TIME_SHIFT, true).commit();
            hear(stations[0], "the station with the time shift");
            assertTrue("the time shift does not know the password", service.canShift());
            android.util.Log.i("AddressTest", "asked: " + server.asked + ", the other: " + other.asked);
            assertFalse("the other server was not asked", other.asked.isEmpty());
            for (String line : other.asked) {
                assertTrue("told another server: " + line, line.endsWith(" by null"));
            }
        } finally {
            for (UriBean u : db.getUris()) {
                if (NAME.equals(u.getNickname())) db.deleteUri(u);
            }
            db.close();
            server.socket.close();
            other.socket.close();
            for (net.sourceforge.servestream.recorder.RecordingStore.Recording r : net.sourceforge.servestream.recorder.RecordingStore.list(ctx)) {
                if (r.name.startsWith(NAME)) net.sourceforge.servestream.recorder.RecordingStore.delete(ctx, r);
            }
        }
    }

    /**
     * Lists of stations of every kind are read. (Android 7 to 14 refused to load the reader of ASX and XSPF, and
     * the app ended when such a list was opened.)
     */
    @Test
    public void listsOfStationsAreRead() throws Exception {
        String asx = "video/x-ms-asf", xspf = "application/xspf+xml", mark = "\uFEFF";
        String entry = "<asx version=\"3.0\"><title>x</title><entry><title>A %1$s B</title><ref href=\"http://127.0.0.1/b?x=1%1$sy=2\"/></entry>"
                + "<entry><ref href=\"mms://127.0.0.1/live\"/></entry></asx>";
        String track = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><playlist version=\"1\" xmlns=\"http://xspf.org/ns/0/\"><trackList><track>"
                + "<location>http://127.0.0.1/c?x=1&amp;y=2</location><title>A &amp; B</title></track></trackList></playlist>";
        String two = "[http://127.0.0.1/b?x=1&y=2 A & B, mms://127.0.0.1/live " + Media.UNKNOWN_STRING + "]", one = "[http://127.0.0.1/c?x=1&y=2 A & B]";
        assertEquals("ASX", two, read("http://127.0.0.1/a.asx", asx, String.format(entry, "&amp;")));
        assertEquals("ASX with a bare &", two, read("http://127.0.0.1/a.asx", asx, String.format(entry, "&")));
        assertEquals("ASX with a mark before it", two, read("http://127.0.0.1/a.asx", asx, mark + String.format(entry, "&amp;")));
        assertEquals("XSPF", one, read("http://127.0.0.1/a.xspf", xspf, track));
        assertEquals("XSPF with a mark before it", one, read("http://127.0.0.1/a.xspf", xspf, mark + track));
        assertEquals("M3U", "[http://127.0.0.1/d eins, http://127.0.0.1/100%.mp3 " + Media.UNKNOWN_STRING + "]",
                read("http://127.0.0.1/a.m3u", "audio/x-mpegurl", mark + "#EXTM3U\n#EXTINF:-1,eins\nhttp://127.0.0.1/d\nhttp://127.0.0.1/100%.mp3\n"));
        assertEquals("PLS", "[http://127.0.0.1/e zwei]",
                read("http://127.0.0.1/a.pls", "audio/x-scpls", "[playlist]\nNumberOfEntries=1\nFile1=http://127.0.0.1/e\nTitle1=zwei\n"));
        assertEquals("not a list at all", "[http://127.0.0.1/x " + Media.UNKNOWN_STRING + "]", read("http://127.0.0.1/x", "text/plain", "x"));
    }

    /** What a list has in it, as the player gets it: addresses and names. */
    private String read(String address, String type, String text) throws Exception {
        ctx.getContentResolver().delete(Media.MediaColumns.CONTENT_URI, null, null);
        List<String> found = new ArrayList<>();
        for (long id : MusicUtils.getFilesInPlaylist(ctx, address, type, new ByteArrayInputStream(text.getBytes("UTF-8")))) {
            Cursor c = ctx.getContentResolver().query(Media.MediaColumns.CONTENT_URI, null, Media.MediaColumns._ID + "=" + id, null, null);
            assertTrue(address + ": number " + id + " is not there", c.moveToFirst());
            found.add(c.getString(c.getColumnIndex(Media.MediaColumns.URI)) + " " + c.getString(c.getColumnIndex(Media.MediaColumns.TITLE)));
            c.close();
        }
        return found.toString();
    }

    /** A port that is none (the editor took "99999999999") does not keep the list from opening. */
    @Test
    public void listWithAPortThatIsNoneOpens() {
        Context other = new OtherList(ctx);
        new StreamDatabase(other).close();
        for (String port : new String[] {"99999999999", "-1", "", "x"}) {
            SQLiteDatabase db = SQLiteDatabase.openDatabase(other.getDatabasePath(StreamDatabase.DATABASE_NAME).getPath(), null,
                    SQLiteDatabase.OPEN_READWRITE);
            db.execSQL("DELETE FROM streams");
            db.execSQL("INSERT INTO streams (listposition, nickname, protocol, hostname, port, path) VALUES (1, 'x', 'http', 'a.example', ?, '/live')",
                    new String[] {port});
            StreamDatabase now = new StreamDatabase(other);
            assertEquals(port, 1, now.getUris().size());
            assertEquals(port, "http://a.example/live", now.getUris().get(0).getUri().toString());
            now.close();
            db.setVersion(6); // an older version of the app: the usual port is put in
            db.close();
            now = new StreamDatabase(other);
            assertEquals(port, "http://a.example:80/live", now.getUris().get(0).getUri().toString());
            now.close();
        }
    }
}
