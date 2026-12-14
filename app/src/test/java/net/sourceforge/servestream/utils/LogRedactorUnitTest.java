package net.sourceforge.servestream.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** Stream addresses in logs and crash reports lose passwords and tokens. */
public class LogRedactorUnitTest {

    @Test
    public void passwordAndTokenAreHidden() {
        assertEquals("http://***@radio.example:8000/live",
                LogRedactor.text("http://listener:s3cret@radio.example:8000/live"));
        assertEquals("https://radiolive.sbs.co.kr/powerfm/powerfm.stream/playlist.m3u8?***",
                LogRedactor.text("https://radiolive.sbs.co.kr/powerfm/powerfm.stream/playlist.m3u8?token=abc&expires=1"));
        assertEquals("mmsh://host/path?***", LogRedactor.text("mmsh://host/path#frag"));
    }

    @Test
    public void plainAddressesAndTextStay() {
        assertEquals("https://stream1.example/73730", LogRedactor.text("https://stream1.example/73730"));
        assertEquals("no address here", LogRedactor.text("no address here"));
        assertNull(LogRedactor.text(null));
    }

    @Test
    public void everyAddressInALongerTextIsCleaned() {
        String in = "java.io.FileNotFoundException: http://u:p@a.example/x?k=1\n"
                + "\tat Foo (Foo.java:1) then https://b.example/y.m3u8?token=2 end";
        String out = "java.io.FileNotFoundException: http://***@a.example/x?***\n"
                + "\tat Foo (Foo.java:1) then https://b.example/y.m3u8?*** end";
        assertEquals(out, LogRedactor.text(in));
    }
}
