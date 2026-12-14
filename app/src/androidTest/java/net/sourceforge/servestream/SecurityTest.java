package net.sourceforge.servestream;

import static org.junit.Assert.assertTrue;

import android.util.Base64;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.transport.AbsTransport;
import net.sourceforge.servestream.transport.TransportFactory;

import net.sourceforge.servestream.utils.PlaylistGuard;

import org.junit.Test;

import java.io.ByteArrayInputStream;

import wseemann.media.jplaylistparser.parser.AutoDetectParser;
import wseemann.media.jplaylistparser.playlist.Playlist;
import wseemann.media.jplaylistparser.playlist.PlaylistEntry;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;

import android.net.Uri;

/**
 * Network security checks against small servers running on the phone itself:
 * certificates are checked, the app leaves the process-wide TLS settings alone,
 * a station's user name and password go only to that station's server, and a
 * redirect to a non-web address is refused cleanly.
 */
@RunWith(AndroidJUnit4.class)
public class SecurityTest {

    private static final String USER = "listener";
    private static final String PASS = "s3cret";

    interface Responder {
        String respond(String requestLine, Map<String, String> headers);
    }

    /** Answers every request with the responder's reply and remembers each request's headers. */
    static final class TinyServer implements Closeable {
        final ServerSocket socket;
        final List<Map<String, String>> requests = Collections.synchronizedList(new ArrayList<Map<String, String>>());
        private final Thread thread;

        TinyServer(ServerSocket s, final Responder responder) {
            socket = s;
            thread = new Thread(new Runnable() {
                public void run() {
                    while (!socket.isClosed()) {
                        Socket c;
                        try {
                            c = socket.accept();
                        } catch (IOException e) {
                            return;
                        }
                        try {
                            c.setSoTimeout(10000);
                            BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), "ISO-8859-1"));
                            String requestLine = in.readLine();
                            Map<String, String> headers = new HashMap<String, String>();
                            String line;
                            while ((line = in.readLine()) != null && line.length() > 0) {
                                int i = line.indexOf(':');
                                if (i > 0) {
                                    headers.put(line.substring(0, i).trim().toLowerCase(Locale.US), line.substring(i + 1).trim());
                                }
                            }
                            requests.add(headers);
                            OutputStream out = c.getOutputStream();
                            out.write(responder.respond(requestLine, headers).getBytes("ISO-8859-1"));
                            out.flush();
                        } catch (IOException ignored) {
                            // the client hung up, or refused our certificate
                        } finally {
                            try {
                                c.close();
                            } catch (IOException ignored) {
                            }
                        }
                    }
                }
            }, "TinyServer");
            thread.setDaemon(true);
            thread.start();
        }

        int port() {
            return socket.getLocalPort();
        }

        boolean anyRequestHad(String header) {
            synchronized (requests) {
                for (Map<String, String> h : requests) {
                    if (h.containsKey(header)) {
                        return true;
                    }
                }
            }
            return false;
        }

        public void close() {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static String audio() {
        return "HTTP/1.1 200 OK\r\nContent-Type: audio/mpeg\r\nContent-Length: 4\r\nConnection: close\r\n\r\nABCD";
    }

    private static String challenge() {
        return "HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Basic realm=\"radio\"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
    }

    private static String redirect(String location) {
        return "HTTP/1.1 302 Found\r\nLocation: " + location + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
    }

    private static AbsTransport transportFor(String address) {
        Uri uri = TransportFactory.getUri(address);
        UriBean bean = TransportFactory.getTransport(uri.getScheme()).createUri(uri);
        AbsTransport t = TransportFactory.getTransport(bean.getProtocol());
        t.setUri(bean);
        return t;
    }

    /** Connects and returns the content type, or "error: ..." for an I/O failure. */
    private static String connect(String address) throws IOException {
        AbsTransport t = transportFor(address);
        try {
            t.connect();
            return String.valueOf(t.getContentType());
        } catch (IOException e) {
            return "error: " + e;
        } finally {
            t.close();
        }
    }

    @Test
    public void untrustedCertificateIsRejected() throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        InputStream in = InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("selfsigned.p12");
        ks.load(in, "testpass".toCharArray());
        in.close();
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, "testpass".toCharArray());
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);

        SSLSocketFactory before = HttpsURLConnection.getDefaultSSLSocketFactory();
        TinyServer server = new TinyServer(ctx.getServerSocketFactory().createServerSocket(0), new Responder() {
            public String respond(String requestLine, Map<String, String> headers) {
                return audio();
            }
        });
        String result;
        try {
            result = connect("https://127.0.0.1:" + server.port() + "/stream");
        } finally {
            server.close();
        }
        List<String> problems = new ArrayList<String>();
        if (!result.startsWith("error:")) {
            problems.add("a server with a self-signed certificate was trusted (got " + result + ")");
        }
        if (HttpsURLConnection.getDefaultSSLSocketFactory() != before) {
            problems.add("the app replaced the TLS settings of the whole process");
        }
        System.out.println("SECURITYTEST untrusted certificate: " + result);
        assertTrue(problems.toString(), problems.isEmpty());
    }

    @Test
    public void stationPasswordStillWorksOnItsOwnServer() throws Exception {
        final String expected = "Basic " + Base64.encodeToString((USER + ":" + PASS).getBytes("UTF-8"), Base64.NO_WRAP);
        TinyServer server = new TinyServer(new ServerSocket(0), new Responder() {
            public String respond(String requestLine, Map<String, String> headers) {
                return expected.equals(headers.get("authorization")) ? audio() : challenge();
            }
        });
        String result;
        try {
            result = connect("http://" + USER + ":" + PASS + "@127.0.0.1:" + server.port() + "/stream");
        } finally {
            server.close();
        }
        System.out.println("SECURITYTEST own server with password: " + result);
        assertTrue("the station's own server did not get the password: " + result, result.startsWith("audio/mpeg"));
    }

    @Test
    public void stationPasswordIsNotSentToAnotherServer() throws Exception {
        final TinyServer other = new TinyServer(new ServerSocket(0), new Responder() {
            public String respond(String requestLine, Map<String, String> headers) {
                return headers.containsKey("authorization") ? audio() : challenge();
            }
        });
        TinyServer station = new TinyServer(new ServerSocket(0), new Responder() {
            public String respond(String requestLine, Map<String, String> headers) {
                // a different host name than the station's own address
                return redirect("http://localhost:" + other.port() + "/elsewhere");
            }
        });
        String result;
        try {
            result = connect("http://" + USER + ":" + PASS + "@127.0.0.1:" + station.port() + "/stream");
        } finally {
            station.close();
            other.close();
        }
        System.out.println("SECURITYTEST redirect to another server: " + result + ", other server requests "
                + other.requests.size() + ", got password " + other.anyRequestHad("authorization"));
        assertTrue("the station's password was sent to another server after a redirect",
                !other.anyRequestHad("authorization"));
    }

    @Test
    public void redirectToNonWebAddressFailsCleanly() throws Exception {
        TinyServer station = new TinyServer(new ServerSocket(0), new Responder() {
            public String respond(String requestLine, Map<String, String> headers) {
                return redirect("file:///system/etc/hosts");
            }
        });
        String result;
        try {
            result = connect("http://127.0.0.1:" + station.port() + "/stream");
        } catch (RuntimeException e) {
            result = "crash: " + e;
        } finally {
            station.close();
        }
        System.out.println("SECURITYTEST redirect to file address: " + result);
        assertTrue("a redirect to a file address was not refused as a network error: " + result,
                result.startsWith("error:"));
    }

    @Test
    public void trustedHttpsStationStillConnects() throws Exception {
        String result = connect("https://stream1.rcast.net/73730");
        System.out.println("SECURITYTEST public https station: " + result);
        assertTrue("a normal https station did not connect: " + result, result.startsWith("audio/"));
    }

    @Test
    public void xmlPlaylistCannotReadLocalFiles() throws Exception {
        String xspf = "<?xml version=\"1.0\"?>\n"
                + "<!DOCTYPE playlist [<!ENTITY secret SYSTEM \"file:///system/etc/hosts\">]>\n"
                + "<playlist version=\"1\" xmlns=\"http://xspf.org/ns/0/\"><trackList><track>"
                + "<location>http://example.com/a.mp3?x=&secret;</location></track></trackList></playlist>";
        // what the bundled XML parser does on its own (reported, not asserted)
        String raw;
        try {
            Playlist playlist = new Playlist();
            new AutoDetectParser().parse("http://example.com/list.xspf", "application/xspf+xml",
                    new ByteArrayInputStream(xspf.getBytes("UTF-8")), playlist);
            StringBuilder sb = new StringBuilder();
            for (PlaylistEntry e : playlist.getPlaylistEntries()) {
                sb.append(e.get(PlaylistEntry.URI)).append(' ');
            }
            raw = sb.toString().contains("localhost") ? "LOCAL FILE READ: " + sb : "no local file content: " + sb;
        } catch (Exception e) {
            raw = "parser refused it: " + e;
        }
        System.out.println("SECURITYTEST bundled XML playlist parser with an external entity: " + raw);
        // the app's playlist path refuses such a reply before it reaches the parser
        boolean refused = false;
        try {
            PlaylistGuard.check(new ByteArrayInputStream(xspf.getBytes("UTF-8")));
        } catch (IOException e) {
            refused = true;
        }
        assertTrue("a playlist declaring an external entity reached the parser (raw parser: " + raw + ")", refused);
    }
}
