package net.sourceforge.servestream.transport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.URL;
import java.util.Random;

/** Which server may receive a station's password, and how it is encoded. */
public class HttpRedirectHelperUnitTest {

    @Test
    public void passwordStaysOnTheSameServer() throws Exception {
        URL station = new URL("http://radio.example:8000/live");
        assertTrue(HttpRedirectHelper.sameServer(station, new URL("http://radio.example:8000/other")));
        assertTrue(HttpRedirectHelper.sameServer(station, new URL("http://RADIO.example:8000/x")));
        assertFalse(HttpRedirectHelper.sameServer(station, new URL("http://cdn.example:8000/live")));
        assertFalse(HttpRedirectHelper.sameServer(station, new URL("http://radio.example:8001/live")));
        assertFalse(HttpRedirectHelper.sameServer(station, new URL("https://radio.example:8000/live")));
        // default ports count as the same port
        assertTrue(HttpRedirectHelper.sameServer(new URL("https://a.example/x"), new URL("https://a.example:443/y")));
        // https -> http on the same host is a downgrade: no password over plain text
        assertFalse(HttpRedirectHelper.sameServer(new URL("https://a.example/x"), new URL("http://a.example/x")));
    }

    @Test
    public void onlyWebAddressesAreFollowed() throws Exception {
        assertTrue(HttpRedirectHelper.isWebAddress(new URL("http://a/b")));
        assertTrue(HttpRedirectHelper.isWebAddress(new URL("HTTPS://a/b")));
        assertFalse(HttpRedirectHelper.isWebAddress(new URL("file:///etc/hosts")));
        assertFalse(HttpRedirectHelper.isWebAddress(new URL("jar:file:/x.jar!/y")));
    }

    @Test
    public void basicAuthorizationHeader() {
        assertEquals("Basic bGlzdGVuZXI6czNjcmV0", HttpRedirectHelper.basicAuthorization("listener", "s3cret"));
        // RFC 7617 example
        assertEquals("Basic QWxhZGRpbjpvcGVuIHNlc2FtZQ==", HttpRedirectHelper.basicAuthorization("Aladdin", "open sesame"));
    }

    @Test
    public void base64MatchesTheStandardEncoder() {
        Random r = new Random(7);
        for (int n = 0; n < 64; n++) {
            byte[] b = new byte[n];
            r.nextBytes(b);
            assertEquals(java.util.Base64.getEncoder().encodeToString(b), HttpRedirectHelper.base64(b));
        }
    }
}
