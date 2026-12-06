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
}
