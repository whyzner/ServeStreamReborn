import android.net.Uri;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.transport.*;
import net.sourceforge.servestream.utils.*;

/**
 * The phone's own code for backups, on a PC.
 *   write <list> <backup.json>   the list: name TAB address TAB star TAB played TAB picture, as a listener would add them
 *   read <backup.json>           says what the phone makes of it
 */
public class Phone {
    static String url(UriBean b) { try { return "" + b.getURL(); } catch (Exception e) { return "-"; } }
    static String say(UriBean b) {
        TreeMap<String, String> want = new TreeMap<String, String>();
        String same;
        try {
            TransportFactory.getTransport(b.getProtocol()).getSelectionArgs(b.getUri(), want);
            same = want.toString();
        } catch (Exception e) { same = e.toString(); }
        return b.getNickname() + "\t" + b.getProtocol() + "|" + b.getUsername() + "|" + b.getPassword() + "|" + b.getHostname() + "|" + b.getPort() + "|" + b.getPath() + "|" + b.getQuery()
                + "|" + b.getReference() + "\t" + b.getLastConnect() + "\t" + b.isFavorite() + "\t" + b.getUri() + "\t" + url(b) + "\t" + same;
    }

    public static void main(String[] a) throws Exception {
        if (a[0].equals("write")) {
            List<UriBean> all = new ArrayList<UriBean>();
            for (String line : Files.readAllLines(Paths.get(a[1]), StandardCharsets.UTF_8)) {
                String[] p = line.split("\t", -1);
                Uri uri = TransportFactory.getUri(p[1]);
                if (uri == null) { System.err.println("the phone does not take " + p[1]); continue; }
                UriBean b = TransportFactory.getTransport(uri.getScheme()).createUri(uri);
                b.setNickname(p[0].isEmpty() ? null : p[0]);
                b.setFavorite(p[2].equals("1"));
                b.setLastConnect(Long.parseLong(p[3]));
                b.setId(all.size() + 1);
                if (!p[4].isEmpty()) StationImages.all.put(b.getId(), Files.readAllBytes(Paths.get(p[4])));
                all.add(b);
            }
            Method m = BackupUtils.class.getDeclaredMethod("writeJSON", android.content.Context.class, List.class, int[].class);
            m.setAccessible(true);
            Files.write(Paths.get(a[2]), ((String) m.invoke(null, null, all, new int[1])).getBytes(StandardCharsets.UTF_8));
        } else {
            Method m = BackupUtils.class.getDeclaredMethod("parseBackup", String.class, List.class);
            m.setAccessible(true);
            List<String> images = new ArrayList<String>();
            List<?> all = (List<?>) m.invoke(null, new String(Files.readAllBytes(Paths.get(a[1])), StandardCharsets.UTF_8), images);
            for (int i = 0; i < all.size(); i++) {
                byte[] b = images.get(i) == null ? new byte[0] : android.util.Base64.decode(images.get(i), 0);
                System.out.println(say((UriBean) all.get(i)) + "\t" + b.length + " " + Arrays.hashCode(b));
            }
        }
    }
}
