package net.sourceforge.servestream.utils;
/** In the place of the app's own: the pictures are in memory. */
public class StationImages {
    public static final java.util.Map<Long, byte[]> all = new java.util.HashMap<Long, byte[]>();
    public static byte[] readBytes(android.content.Context c, long id) { return all.get(id); }
    public static boolean has(android.content.Context c, long id) { return all.containsKey(id); }
    public static boolean saveBytes(android.content.Context c, long id, byte[] b) { all.put(id, b); return true; }
}
