package net.sourceforge.servestream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.media.MultiPlayer;
import net.sourceforge.servestream.service.MediaPlaybackService;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(AndroidJUnit4.class)
public class PlayerErrorTest {
    @Test
    public void failedOpenSendsPlaybackErrorMessage() throws InterruptedException {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File missing = new File(context.getCacheDir(), "missing-" + System.nanoTime() + ".mp3");
        CountDownLatch received = new CountDownLatch(1);
        AtomicInteger messageType = new AtomicInteger();

        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            MultiPlayer player = new MultiPlayer(context);
            try {
                player.setHandler(new Handler(Looper.getMainLooper(), message -> {
                    messageType.set(message.what);
                    received.countDown();
                    return true;
                }));
                player.setDataSource(missing.getAbsolutePath(), false);
            } finally {
                player.release();
            }
        });

        assertTrue("Playback error was not delivered", received.await(5, TimeUnit.SECONDS));
        assertEquals(MediaPlaybackService.ERROR, messageType.get());
    }

    // ---- a player that dies while nobody listens ----

    /** Ten seconds of quiet as a WAV file: every player can open it. */
    private static File quiet(Context context) throws Exception {
        int rate = 8000;
        int bytes = rate * 2 * 10;
        java.nio.ByteBuffer wav = java.nio.ByteBuffer.allocate(44 + bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes("US-ASCII")).putInt(36 + bytes).put("WAVEfmt ".getBytes("US-ASCII")).putInt(16)
                .putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2)
                .putShort((short) 2).putShort((short) 16).put("data".getBytes("US-ASCII")).putInt(bytes);
        File file = new File(context.getCacheDir(), "quiet.wav");
        java.io.FileOutputStream out = new java.io.FileOutputStream(file);
        out.write(wav.array());
        out.close();
        return file;
    }

    private static Object field(Object owner, String name) throws Exception {
        java.lang.reflect.Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner);
    }

    /** What the system says when it takes a player away: error 100, "media server died". */
    private static void takePlayerAway(final MultiPlayer player) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                ((net.sourceforge.servestream.media.AbstractMediaPlayer.OnErrorListener)
                        field(player, "onErrorListener")).onError(
                        (net.sourceforge.servestream.media.AbstractMediaPlayer) field(player, "mMediaPlayer"),
                        android.media.MediaPlayer.MEDIA_ERROR_SERVER_DIED, 2);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
    }

    /**
     * A vivo phone took the player of a recording away long after it had been heard to its end,
     * and the recording started to play again on its own.
     */
    @Test
    public void idlePlayerIsNotOpenedAgain() throws Exception {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final File file = quiet(context);
        final AtomicInteger prepared = new AtomicInteger();
        final AtomicInteger gone = new AtomicInteger();
        final MultiPlayer[] player = new MultiPlayer[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            player[0] = new MultiPlayer(context);
            player[0].setHandler(new Handler(Looper.getMainLooper(), message -> {
                if (message.what == MediaPlaybackService.PREPARED) prepared.incrementAndGet();
                if (message.what == MediaPlaybackService.PLAYER_GONE) gone.incrementAndGet();
                return true;
            }));
            player[0].setDataSource("file://" + file.getAbsolutePath(), false);
        });
        try {
            for (int i = 0; i < 100 && prepared.get() == 0; i++) android.os.SystemClock.sleep(100);
            assertEquals("opened", 1, prepared.get());
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> player[0].start());
            android.os.SystemClock.sleep(1500);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> player[0].pause());
            takePlayerAway(player[0]);
            android.os.SystemClock.sleep(4000);
            assertEquals("told the service", 1, gone.get());
            assertEquals("opened again on its own", 1, prepared.get());
            assertTrue("still counts as open", !player[0].isInitialized());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> player[0].release());
            file.delete();
        }
    }

    /** The same with the whole service: silent until play is pressed, then on from where it was paused. */
    @Test
    public void pausedPlayerComesBackWhereItWas() throws Exception {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final File file = quiet(context);
        final CountDownLatch connected = new CountDownLatch(1);
        final net.sourceforge.servestream.service.IMediaPlaybackService[] service =
                new net.sourceforge.servestream.service.IMediaPlaybackService[1];
        android.content.ServiceConnection connection = new android.content.ServiceConnection() {
            public void onServiceConnected(android.content.ComponentName name, android.os.IBinder binder) {
                service[0] = net.sourceforge.servestream.service.IMediaPlaybackService.Stub.asInterface(binder);
                connected.countDown();
            }

            public void onServiceDisconnected(android.content.ComponentName name) {
            }
        };
        assertTrue(context.bindService(new android.content.Intent(context, MediaPlaybackService.class), connection,
                Context.BIND_AUTO_CREATE));
        try {
            assertTrue(connected.await(30, TimeUnit.SECONDS));
            final long[] list = net.sourceforge.servestream.utils.MusicUtils.storeFile(context,
                    "file://" + file.getAbsolutePath());
            main(() -> service[0].open(list, 0));
            await("plays", () -> service[0].isPlaying() && service[0].position() > 3000);
            main(() -> service[0].pause());
            final long at = service[0].position();
            Object real = ((java.lang.ref.WeakReference<?>) field(service[0], "mService")).get();
            takePlayerAway((MultiPlayer) field(real, "mPlayer"));
            android.os.SystemClock.sleep(4000);
            assertTrue("started on its own", !service[0].isPlaying());
            main(() -> service[0].play());
            await("plays again", () -> service[0].isPlaying() && service[0].position() > 0);
            assertTrue("from " + at + " to " + service[0].position(), service[0].position() >= at - 500);
        } finally {
            main(() -> service[0].stop());
            context.unbindService(connection);
            file.delete();
        }
    }

    /**
     * The player of the phone dies while a file plays (a vivo phone did that on 2027-01-02, and the recording
     * began anew): the other player goes on where it was, also when nobody has asked for the time lately.
     */
    @Test
    public void playingPlayerGoesOnWhereItWas() throws Exception {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final File file = quiet(context);
        final CountDownLatch connected = new CountDownLatch(1);
        final net.sourceforge.servestream.service.IMediaPlaybackService[] service =
                new net.sourceforge.servestream.service.IMediaPlaybackService[1];
        android.content.ServiceConnection connection = new android.content.ServiceConnection() {
            public void onServiceConnected(android.content.ComponentName name, android.os.IBinder binder) {
                service[0] = net.sourceforge.servestream.service.IMediaPlaybackService.Stub.asInterface(binder);
                connected.countDown();
            }

            public void onServiceDisconnected(android.content.ComponentName name) {
            }
        };
        assertTrue(context.bindService(new android.content.Intent(context, MediaPlaybackService.class), connection,
                Context.BIND_AUTO_CREATE));
        try {
            assertTrue(connected.await(30, TimeUnit.SECONDS));
            final long[] list = net.sourceforge.servestream.utils.MusicUtils.storeFile(context,
                    "file://" + file.getAbsolutePath());
            main(() -> service[0].open(list, 0));
            await("plays", () -> service[0].isPlaying() && service[0].position() > 2000);
            final long at = service[0].position(), since = android.os.SystemClock.elapsedRealtime();
            android.os.SystemClock.sleep(2000);
            Object real = ((java.lang.ref.WeakReference<?>) field(service[0], "mService")).get();
            takePlayerAway((MultiPlayer) field(real, "mPlayer"));
            await("plays on", () -> service[0].isPlaying() && service[0].position() > 1000);
            android.os.SystemClock.sleep(1000);
            long now = service[0].position(), passed = android.os.SystemClock.elapsedRealtime() - since;
            assertTrue("was at " + at + ", is at " + now + " after " + passed + " ms", now > at + 1500 && now <= at + passed + 300);
            assertTrue("stands still", service[0].isPlaying());
        } finally {
            main(() -> service[0].stop());
            context.unbindService(connection);
            file.delete();
        }
    }

    private interface Call {
        void run() throws Exception;
    }

    private interface Check {
        boolean ok() throws Exception;
    }

    private static void main(final Call call) throws Exception {
        final Exception[] error = new Exception[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                call.run();
            } catch (Exception e) {
                error[0] = e;
            }
        });
        if (error[0] != null) throw error[0];
    }

    private static void await(String what, Check check) throws Exception {
        for (int i = 0; i < 150; i++) {
            if (check.ok()) return;
            android.os.SystemClock.sleep(100);
        }
        throw new AssertionError("timed out: " + what);
    }
}
