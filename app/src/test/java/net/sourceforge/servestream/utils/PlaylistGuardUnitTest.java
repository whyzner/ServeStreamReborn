package net.sourceforge.servestream.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** XML playlists with entity or external DTD declarations are refused; everything else passes unchanged. */
public class PlaylistGuardUnitTest {

    private static String readAll(InputStream in, String cs) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toString(cs);
    }

    private static void refused(String body, String cs) throws IOException {
        try {
            PlaylistGuard.check(new ByteArrayInputStream(body.getBytes(cs)));
            fail("accepted: " + body);
        } catch (IOException expected) {
            // refused
        }
    }

    private static void passes(String body) throws IOException {
        assertEquals(body, readAll(PlaylistGuard.check(new ByteArrayInputStream(body.getBytes("UTF-8"))), "UTF-8"));
    }

    @Test
    public void entitiesAndExternalDtdAreRefused() throws IOException {
        refused("<?xml version=\"1.0\"?><!DOCTYPE p [<!ENTITY s SYSTEM \"file:///system/etc/hosts\">]><playlist>&s;</playlist>", "UTF-8");
        refused("<!DOCTYPE lolz [<!entity lol \"lol\"><!ENTITY lol2 \"&lol;&lol;\">]><asx>&lol2;</asx>", "UTF-8");
        refused("<!DOCTYPE playlist SYSTEM \"http://evil.example/x.dtd\"><playlist/>", "UTF-8");
        refused("<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.0//EN\" \"http://www.w3.org/TR/xhtml1/DTD/xhtml1-strict.dtd\"><html/>", "UTF-8");
        // the same in UTF-16, where every other byte is zero
        refused("<?xml version=\"1.0\" encoding=\"UTF-16\"?><!DOCTYPE p [<!ENTITY s SYSTEM \"file:///x\">]><p>&s;</p>", "UTF-16LE");
    }

    @Test
    public void ordinaryPlaylistsPassUnchanged() throws IOException {
        passes("<?xml version=\"1.0\" encoding=\"UTF-8\"?><playlist version=\"1\" xmlns=\"http://xspf.org/ns/0/\"><trackList>"
                + "<track><location>http://a.example/b.mp3</location><title>A &amp; B</title></track></trackList></playlist>");
        passes("<asx version=\"3.0\"><entry><ref href=\"mms://a.example/live\"/></entry></asx>");
        passes("#EXTM3U\n#EXTINF:-1,Radio\nhttp://a.example/stream\n");
        passes("[playlist]\nFile1=http://a.example/stream\nNumberOfEntries=1\n");
        passes("<!DOCTYPE html><html><body><a href=\"x.mp3\">x</a></body></html>");
        StringBuilder big = new StringBuilder("#EXTM3U\n");
        while (big.length() < 200 * 1024) {
            big.append("http://a.example/").append(big.length()).append(".mp3\n");
        }
        passes(big.toString());
    }
}
