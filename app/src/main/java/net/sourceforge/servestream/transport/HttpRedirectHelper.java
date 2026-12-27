package net.sourceforge.servestream.transport;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.util.Locale;

/**
 * Opens an HTTP(S) connection and follows redirects by hand. The platform
 * does not follow redirects that switch between http and https, which
 * leaves callers looking at the redirect page instead of the stream.
 *
 * A station's user name and password are sent only to the station's own
 * server (same scheme, host and port), never to a server a redirect points
 * to. Certificates are checked by the platform (system and user-installed
 * certificate authorities, see res/xml/network_security_config.xml).
 */
public final class HttpRedirectHelper {
    private static final int MAX_REDIRECTS = 5;

    public interface Configurator {
        void configure(HttpURLConnection connection);
    }

    private HttpRedirectHelper() {
    }

    static HttpURLConnection open(URL start, Configurator configurator) throws IOException {
        return open(start, configurator, null, null);
    }

    /** User name and password, if there are any, go to the server of this address only, not where it may lead. */
    public static HttpURLConnection open(URL start, Configurator configurator,
            String username, String password) throws IOException {
        URL current = start;

        for (int redirects = 0; ; redirects++) {
            if (!isWebAddress(current)) {
                // e.g. a redirect to file:// or jar:// - not a stream server
                throw new IOException("Redirect to an unsupported address type: " + current.getProtocol());
            }
            URLConnection opened = current.openConnection();
            LegacyTrust.apply(opened);
            if (!(opened instanceof HttpURLConnection)) {
                throw new IOException("Not an HTTP connection: " + current.getProtocol());
            }
            HttpURLConnection connection = (HttpURLConnection) opened;
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(6000);
            connection.setReadTimeout(6000);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("User-Agent", "ServeStream");
            if (username != null && password != null && sameServer(start, current)) {
                connection.setRequestProperty("Authorization", basicAuthorization(username, password));
            }
            if (configurator != null) {
                configurator.configure(connection);
            }

            int code;
            try {
                code = connection.getResponseCode();
            } catch (IOException e) {
                connection.disconnect();
                throw e;
            }
            if (isRedirect(code) && redirects < MAX_REDIRECTS) {
                String location = connection.getHeaderField("Location");
                if (location != null) {
                    URL next = new URL(current, location);
                    connection.disconnect();
                    current = next;
                    continue;
                }
            }

            return connection;
        }
    }

    static boolean isWebAddress(URL url) {
        String p = url.getProtocol();
        return "http".equalsIgnoreCase(p) || "https".equalsIgnoreCase(p);
    }

    /** Same scheme, host and port (an https to http downgrade is another server). */
    static boolean sameServer(URL a, URL b) {
        return a.getProtocol().equalsIgnoreCase(b.getProtocol())
                && a.getHost().toLowerCase(Locale.US).equals(b.getHost().toLowerCase(Locale.US))
                && effectivePort(a) == effectivePort(b);
    }

    private static int effectivePort(URL u) {
        return u.getPort() != -1 ? u.getPort() : u.getDefaultPort();
    }

    /** The "Basic" Authorization header value (RFC 7617, UTF-8). */
    static String basicAuthorization(String username, String password) {
        try {
            return "Basic " + base64((username + ":" + password).getBytes("UTF-8"));
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final char[] B64 =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    /** Standard Base64 with padding (java.util.Base64 needs API 26). */
    static String base64(byte[] in) {
        StringBuilder sb = new StringBuilder((in.length + 2) / 3 * 4);
        for (int i = 0; i < in.length; i += 3) {
            int b0 = in[i] & 0xff;
            int b1 = i + 1 < in.length ? in[i + 1] & 0xff : 0;
            int b2 = i + 2 < in.length ? in[i + 2] & 0xff : 0;
            sb.append(B64[b0 >> 2]);
            sb.append(B64[((b0 & 3) << 4) | (b1 >> 4)]);
            sb.append(i + 1 < in.length ? B64[((b1 & 15) << 2) | (b2 >> 6)] : '=');
            sb.append(i + 2 < in.length ? B64[b2 & 63] : '=');
        }
        return sb.toString();
    }

    private static boolean isRedirect(int code) {
        return code == HttpURLConnection.HTTP_MOVED_PERM
                || code == HttpURLConnection.HTTP_MOVED_TEMP
                || code == HttpURLConnection.HTTP_SEE_OTHER
                || code == 307
                || code == 308;
    }
}
