package net.sourceforge.servestream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.service.IMediaPlaybackService;
import net.sourceforge.servestream.service.MediaPlaybackService;
import net.sourceforge.servestream.transport.TransportFactory;
import net.sourceforge.servestream.utils.MusicUtils;
import net.sourceforge.servestream.utils.Utils;

import org.junit.Assume;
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

/** How long the listener waits for a station, and what he is told when there is no internet. */
@RunWith(AndroidJUnit4.class)
public class QuickStartTest {
    private interface Check {
        boolean ok() throws Exception;
    }

    private static boolean await(long ms, Check check) throws Exception {
        long end = SystemClock.elapsedRealtime() + ms;
        while (SystemClock.elapsedRealtime() < end) {
            if (check.ok()) return true;
            SystemClock.sleep(50);
        }
        return false;
    }

    private static byte[] read(InputStream in) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bytes.write(buf, 0, n);
        in.close();
        return bytes.toByteArray();
    }

    private static void shell(String command) throws Exception {
        ParcelFileDescriptor said = InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(command);
        read(new FileInputStream(said.getFileDescriptor()));
        said.close();
    }

    /**
     * A station in MP3 that sends 2.7 s at once and then no faster than it plays, from the middle of a frame on
     * (as one of the owner's does, which took 5.5 s on a Galaxy Tab S10 FE): FFmpeg waited for 200 frames of it.
     */
    @Test
    public void mp3StationBeginsSoon() throws Exception {
        final Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final byte[] sound = read(InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("tone10.mp3")); // 128 kbit/s
        final ServerSocket socket = new ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"));
        Thread station = new Thread(new Runnable() {
            public void run() {
                while (!socket.isClosed()) {
                    try {
                        final Socket s = socket.accept();
                        Thread t = new Thread(new Runnable() {
                            public void run() {
                                try {
                                    byte[] request = new byte[4096];
                                    int n = s.getInputStream().read(request);
                                    OutputStream out = s.getOutputStream();
                                    out.write("HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\nicy-name: Test\r\n\r\n".getBytes("UTF-8"));
                                    if (n > 4 && new String(request, 0, 4, "UTF-8").startsWith("HEAD")) return;
                                    long start = SystemClock.elapsedRealtime(), sent = 0;
                                    int at = 12345 % sound.length;
                                    while (true) {
                                        long due = (SystemClock.elapsedRealtime() - start + 2700) * 16;
                                        while (sent < due) {
                                            int part = (int) Math.min(due - sent, sound.length - at);
                                            out.write(sound, at, part);
                                            at = (at + part) % sound.length;
                                            sent += part;
                                        }
                                        out.flush();
                                        SystemClock.sleep(20);
                                    }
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
        });
        station.setDaemon(true);
        station.start();

        final IMediaPlaybackService[] service = new IMediaPlaybackService[1];
        final CountDownLatch connected = new CountDownLatch(1);
        ServiceConnection connection = new ServiceConnection() {
            public void onServiceConnected(ComponentName name, IBinder binder) {
                service[0] = IMediaPlaybackService.Stub.asInterface(binder);
                connected.countDown();
            }

            public void onServiceDisconnected(ComponentName name) {
            }
        };
        assertTrue(ctx.bindService(new Intent(ctx, MediaPlaybackService.class), connection, Context.BIND_AUTO_CREATE));
        try {
            assertTrue(connected.await(30, TimeUnit.SECONDS));
            final long[] list = MusicUtils.storeFile(ctx, "http://127.0.0.1:" + socket.getLocalPort() + "/live.mp3");
            // the first time the player itself has to be loaded
            for (int i = 0; i < 2; i++) {
                final long start = SystemClock.elapsedRealtime();
                InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
                    public void run() {
                        try {
                            service[0].open(list, 0);
                        } catch (Exception e) {
                            throw new AssertionError(e);
                        }
                    }
                });
                assertTrue("does not play", await(20000, new Check() {
                    public boolean ok() throws Exception {
                        return service[0].isPlaying() && service[0].position() > 0;
                    }
                }));
                long took = SystemClock.elapsedRealtime() - start;
                Log.i("DevicesTest", "an MP3 station began after " + took + " ms");
                if (i == 1) assertTrue("it took " + took + " ms", took < 3500);
                // and it goes on without a gap
                long from = SystemClock.elapsedRealtime(), heard = service[0].position();
                SystemClock.sleep(6000);
                assertEquals("the pace of the sound", SystemClock.elapsedRealtime() - from, service[0].position() - heard, 900);
                InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
                    public void run() {
                        try {
                            service[0].stop();
                        } catch (Exception e) {
                            throw new AssertionError(e);
                        }
                    }
                });
                SystemClock.sleep(1000);
            }
        } finally {
            ctx.unbindService(connection);
            socket.close();
        }
    }

    /** With Wi-Fi off a tap on a station said that its address could not be opened (a Galaxy XCover 5, 2027-01-02). */
    @Test
    public void saysThatThereIsNoInternet() throws Exception {
        final Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        UriBean station = TransportFactory.getTransport("http").createUri(Uri.parse("http://127.0.0.1:1/live.mp3"));
        UriBean file = TransportFactory.getTransport("file").createUri(Uri.parse("file:///sdcard/Music/not_there.mp3"));
        Assume.assumeTrue("no network here", Utils.isOnline(ctx));
        assertEquals(R.string.url_not_opened_message, Utils.notOpenedMessage(ctx, station));
        try {
            shell("svc wifi disable");
            shell("svc data disable");
            Assume.assumeTrue("the network stays", await(20000, new Check() {
                public boolean ok() {
                    return !Utils.isOnline(ctx);
                }
            }));
            assertEquals(R.string.no_internet_message, Utils.notOpenedMessage(ctx, station));
            assertEquals(R.string.url_not_opened_message, Utils.notOpenedMessage(ctx, file));
        } finally {
            shell("svc wifi enable");
            shell("svc data enable");
            await(30000, new Check() {
                public boolean ok() {
                    return Utils.isOnline(ctx);
                }
            });
        }
    }
}
