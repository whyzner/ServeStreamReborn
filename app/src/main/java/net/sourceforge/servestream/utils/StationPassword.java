/*
 * ServeStream: A HTTP stream browser/player for Android
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.sourceforge.servestream.utils;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.database.StreamDatabase;
import net.sourceforge.servestream.transport.Address;

/**
 * The list of what plays has the addresses of stations without their user names and passwords,
 * because it is shown, handed on and written down. Whoever opens such an address asks here for them.
 */
public final class StationPassword {
    private static final String TAG = "StationPassword";

    private StationPassword() {
    }

    /**
     * @return the address with user name and password, when its station has them, or, for what a
     *         playlist led to, another station on the same server; otherwise the address as it is.
     *         They never go to any other server.
     */
    public static String into(Context context, String address) {
        if (address == null) {
            return null;
        }
        Uri target = Uri.parse(address);
        String scheme = target.getScheme();
        if (scheme == null || !scheme.toLowerCase(java.util.Locale.US).matches("https?|rtsp|rtmp")
                || target.getHost() == null || target.getEncodedUserInfo() != null) {
            return address;
        }
        UriBean who = null;
        StreamDatabase db = null;
        try {
            db = new StreamDatabase(context);
            for (UriBean station : db.getUris()) {
                boolean has = station.getUsername() != null && station.getPassword() != null;
                Uri its = station.getScrubbedUri();
                if (sameStream(its, target)) {
                    who = has ? station : null;
                    if (has) {
                        break;
                    }
                } else if (has && who == null && sameServer(its, target)) {
                    who = station;
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "could not look for a password", e);
        } finally {
            if (db != null) {
                db.close();
            }
        }
        return who == null ? address : Address.with(address, who.getUsername(), who.getPassword());
    }

    private static int port(Uri u) {
        int port = u.getPort();
        return port != -1 ? port : "https".equalsIgnoreCase(u.getScheme()) ? 443 : "http".equalsIgnoreCase(u.getScheme()) ? 80 : -1;
    }

    private static String path(Uri u) {
        String path = u.getPath();
        return path == null || path.length() == 0 ? "/" : path;
    }

    /** The same kind of address, server and port. */
    private static boolean sameServer(Uri a, Uri b) {
        return a.getScheme() != null && a.getScheme().equalsIgnoreCase(b.getScheme())
                && a.getHost() != null && a.getHost().equalsIgnoreCase(b.getHost()) && port(a) == port(b);
    }

    private static boolean sameStream(Uri a, Uri b) {
        return sameServer(a, b) && path(a).equals(path(b)) && String.valueOf(a.getQuery()).equals(String.valueOf(b.getQuery()));
    }
}
