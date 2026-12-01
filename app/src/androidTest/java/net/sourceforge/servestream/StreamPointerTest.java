package net.sourceforge.servestream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.bitmap.ImageCache;
import net.sourceforge.servestream.utils.MusicUtils;
import net.sourceforge.servestream.utils.StreamPointer;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;

@RunWith(AndroidJUnit4.class)
public class StreamPointerTest {
    @Test
    public void readsHtmlAndJsonPointersWhilePreservingWebPages() {
        String target = "https://cdn.example.test/radio/live.m3u8?token=example";
        assertEquals(target, StreamPointer.peek("text/html; charset=utf-8", body("\uFEFF" + target + "\r\n")).target);
        assertEquals(target, StreamPointer.peek("application/json",
                body("{\"logo\":\"https://example.test/logo.png\",\"service_url\":\"" + target + "\"}")).target);
        assertFalse(StreamPointer.peek("text/html", body("<html>Broadcast schedule</html>")).playAsOne());
    }

    @Test
    public void hlsIsOneStreamAndOrdinaryM3uStaysAPlaylist() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String hls = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\nfirst.ts\n#EXTINF:2,\nsecond.ts\n";
        String m3u = "#EXTM3U\n#EXTINF:-1,Radio #EXT-X-Example\nfirst.mp3\nsecond.mp3\n";
        assertEquals(1, MusicUtils.getFilesInPlaylist(context, "https://example.test/live.m3u8",
                "application/vnd.apple.mpegurl", body(hls)).length);
        assertEquals(2, MusicUtils.getFilesInPlaylist(context, "https://example.test/stations.m3u",
                "audio/x-mpegurl", body(m3u)).length);
        assertTrue(StreamPointer.peek("text/html", body(hls)).playAsOne());
    }

    @Test
    public void imageCacheUsesInternalStorageWhenExternalCacheUnavailable() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Context withoutExternalCache = new ContextWrapper(context) {
            @Override
            public File getExternalCacheDir() {
                return null;
            }
        };
        assertEquals(new File(context.getCacheDir(), "images"),
                ImageCache.getDiskCacheDir(withoutExternalCache, "images"));
    }

    private static ByteArrayInputStream body(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }
}
