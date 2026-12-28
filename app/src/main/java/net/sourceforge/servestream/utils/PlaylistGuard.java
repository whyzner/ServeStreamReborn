package net.sourceforge.servestream.utils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.util.regex.Pattern;

/**
 * XML playlists (ASX, XSPF) are read with a bundled JDOM 2 parser. A reply that
 * declares XML entities or an external DTD could make that parser read local
 * files or other addresses (XXE) or expand entities without end ("billion
 * laughs"). Real playlists never need either, so such replies are refused
 * before parsing. Everything else is passed on, without what the parsers
 * stumble over.
 */
public final class PlaylistGuard {

    /** Declarations come before the root element, near the start of the reply. */
    private static final int HEAD = 64 * 1024;

    private static final Pattern ENTITY = Pattern.compile("(?i)<!ENTITY");
    private static final Pattern EXTERNAL_DTD = Pattern.compile("(?i)<!DOCTYPE[^>\\[]*\\b(SYSTEM|PUBLIC)\\b");
    private static final Pattern ASX = Pattern.compile("(?i)<asx[\\s>]");

    private PlaylistGuard() {
    }

    /**
     * The same content as in, or an IOException if it declares entities or an external DTD.
     * Without the mark (BOM) some editors put before the text: the parsers take it for a part of the first line.
     */
    public static InputStream check(InputStream in) throws IOException {
        if (in == null) {
            return null;
        }
        byte[] head = readUpTo(in, HEAD);
        // ISO-8859-1 keeps every byte; dropping NULs also catches UTF-16 / UTF-32 text
        String text = new String(head, "ISO-8859-1").replace("\u0000", "");
        if (ENTITY.matcher(text).find() || EXTERNAL_DTD.matcher(text).find()) {
            throw new IOException("Playlist declares XML entities or an external DTD: refused");
        }
        int from = head.length >= 3 && head[0] == (byte) 0xEF && head[1] == (byte) 0xBB && head[2] == (byte) 0xBF ? 3 : 0;
        if (ASX.matcher(new String(head, from, head.length - from, "ISO-8859-1")).find()) {
            // the parser of ASX writes "&amp;" for every "&" on its own, because many of these lists have a bare "&"
            head = new String(head, from, head.length - from, "ISO-8859-1").replace("&amp;", "&").getBytes("ISO-8859-1");
            from = 0;
        }
        return new SequenceInputStream(new ByteArrayInputStream(head, from, head.length - from), in);
    }

    private static byte[] readUpTo(InputStream is, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while (out.size() < max && (n = is.read(buf, 0, Math.min(buf.length, max - out.size()))) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
