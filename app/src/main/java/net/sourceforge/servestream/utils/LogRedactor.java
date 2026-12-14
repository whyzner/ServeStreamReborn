package net.sourceforge.servestream.utils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stream addresses for log lines and crash reports: the user name and
 * password, the query (tokens, keys) and the fragment are replaced, the
 * scheme, host, port and path stay so the line is still useful.
 */
public final class LogRedactor {

    private static final Pattern ADDRESS = Pattern.compile(
            "(?i)\\b([a-z][a-z0-9+.-]*://)([^/\\s?#@]*@)?([^/\\s?#]*)([^\\s?#]*)(\\?[^\\s#]*)?(#\\S*)?");

    private LogRedactor() {
    }

    /** Every address in the text, cleaned as described above. */
    public static String text(String s) {
        if (s == null) {
            return null;
        }
        Matcher m = ADDRESS.matcher(s);
        StringBuffer sb = new StringBuffer(s.length());
        while (m.find()) {
            String clean = m.group(1)
                    + (m.group(2) != null ? "***@" : "")
                    + m.group(3)
                    + m.group(4)
                    + (m.group(5) != null || m.group(6) != null ? "?***" : "");
            m.appendReplacement(sb, Matcher.quoteReplacement(clean));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
