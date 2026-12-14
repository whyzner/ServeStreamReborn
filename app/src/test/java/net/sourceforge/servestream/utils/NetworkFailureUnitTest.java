package net.sourceforge.servestream.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.ProtocolException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import javax.net.ssl.SSLHandshakeException;

/**
 * Which failures count as "the network is down" (the service waits and
 * retries) and which as "the server answered oddly" (fall back to the
 * other player at once).
 */
public class NetworkFailureUnitTest {

    private static boolean networkFailure(Throwable t) throws Exception {
        Method m = HTTPRequestTask.class.getDeclaredMethod("isNetworkFailure", Throwable.class);
        m.setAccessible(true);
        return (Boolean) m.invoke(null, t);
    }

    @Test
    public void networkProblems() throws Exception {
        assertEquals(true, networkFailure(new SocketTimeoutException("timeout")));
        assertEquals(true, networkFailure(new UnknownHostException("radio.example")));
        assertEquals(true, networkFailure(new ConnectException("refused")));
        assertEquals(true, networkFailure(new NoRouteToHostException("no route")));
        assertEquals(true, networkFailure(new SocketException("Connection reset")));
        assertEquals(true, networkFailure(new IOException("wrapped", new UnknownHostException("x"))));
    }

    @Test
    public void serverProblems() throws Exception {
        // old Shoutcast servers answer "ICY 200 OK", which ends in a ProtocolException
        assertEquals(false, networkFailure(new ProtocolException("Unexpected status line: ICY 200 OK")));
        ProtocolException icy = new ProtocolException("Unexpected status line");
        icy.initCause(new SocketTimeoutException());
        assertEquals(false, networkFailure(icy));
        assertEquals(false, networkFailure(new IOException("Server returned HTTP response code: 500")));
        // a bad certificate: the FFmpeg player still gets a try
        assertEquals(false, networkFailure(new SSLHandshakeException("untrusted")));
        assertEquals(false, networkFailure(new IllegalStateException("odd")));
    }
}
