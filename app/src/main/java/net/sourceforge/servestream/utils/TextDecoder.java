package net.sourceforge.servestream.utils;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Text that comes from a stream or a file tag (a station's "now playing" title,
 * an artist name) as raw bytes. Valid UTF-8 is read as UTF-8 (emoji included).
 * Anything else was written in the old code page of its language: Korean
 * stations often send EUC-KR/CP949, Russian ones windows-1251, Japanese ones
 * Shift_JIS. That code page is guessed from the device language, then Western
 * windows-1252, then ISO-8859-1, which reads any byte.
 *
 * Called from the native code (FFmpeg metadata): handing such bytes straight to
 * JNI NewStringUTF showed broken text, and aborted the app wherever Android
 * checks JNI (emulators, debug builds, some devices).
 */
public final class TextDecoder {

    private TextDecoder() {
    }

    /** Decodes with the device language's guess. Never null for non-null bytes. */
    public static String decode(byte[] bytes) {
        return decode(bytes, Locale.getDefault());
    }

    public static String decode(byte[] bytes, Locale locale) {
        if (bytes == null) {
            return null;
        }
        int start = 0;
        if (bytes.length >= 3 && (bytes[0] & 0xff) == 0xef && (bytes[1] & 0xff) == 0xbb && (bytes[2] & 0xff) == 0xbf) {
            start = 3; // UTF-8 byte order mark
        }
        String text = strict(bytes, start, StandardCharsets.UTF_8);
        if (text != null) {
            return text;
        }
        for (String name : legacyCharsets(locale)) {
            Charset cs = charset(name);
            if (cs != null && (text = strict(bytes, 0, cs)) != null) {
                return text;
            }
        }
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    /** Old code pages to try for a language, most likely first; windows-1252 last. */
    static List<String> legacyCharsets(Locale locale) {
        List<String> names = new ArrayList<String>();
        String lang = locale != null ? locale.getLanguage() : "";
        String country = locale != null ? locale.getCountry() : "";
        String script = locale != null ? locale.getScript() : "";
        if ("ko".equals(lang)) {
            names.add("x-windows-949");
            names.add("windows-949");
            names.add("MS949");
            names.add("EUC-KR");
        } else if ("ja".equals(lang)) {
            names.add("windows-31j");
            names.add("Shift_JIS");
            names.add("EUC-JP");
        } else if ("zh".equals(lang)) {
            boolean traditional = "Hant".equals(script) || "TW".equals(country)
                    || "HK".equals(country) || "MO".equals(country);
            if (traditional) {
                names.add("Big5-HKSCS");
                names.add("Big5");
                names.add("GB18030");
            } else {
                names.add("GB18030");
                names.add("GBK");
                names.add("Big5");
            }
        } else if (in(lang, "ru", "uk", "be", "bg", "sr", "mk", "kk", "ky", "tg", "mn")) {
            names.add("windows-1251");
            names.add("KOI8-R");
        } else if (in(lang, "pl", "cs", "sk", "hu", "sl", "hr", "ro", "bs", "sq")) {
            names.add("windows-1250");
        } else if ("el".equals(lang)) {
            names.add("windows-1253");
        } else if (in(lang, "tr", "az")) {
            names.add("windows-1254");
        } else if (in(lang, "he", "iw", "yi", "ji")) {
            names.add("windows-1255");
        } else if (in(lang, "ar", "fa", "ur")) {
            names.add("windows-1256");
        } else if (in(lang, "lt", "lv", "et")) {
            names.add("windows-1257");
        } else if ("vi".equals(lang)) {
            names.add("windows-1258");
        } else if ("th".equals(lang)) {
            names.add("x-windows-874");
            names.add("TIS-620");
        }
        names.add("windows-1252");
        return names;
    }

    private static boolean in(String value, String... options) {
        for (String o : options) {
            if (o.equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static Charset charset(String name) {
        try {
            return Charset.isSupported(name) ? Charset.forName(name) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The text if every byte is valid in the charset, else null. */
    private static String strict(byte[] bytes, int start, Charset cs) {
        try {
            return cs.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, start, bytes.length - start))
                    .toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }
}
