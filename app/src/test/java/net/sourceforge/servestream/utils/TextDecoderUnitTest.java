package net.sourceforge.servestream.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Station titles and file tags arrive as bytes: UTF-8 (emoji included) is read
 * as UTF-8, anything else in the old code page of the device language.
 */
public class TextDecoderUnitTest {

    private static byte[] bytes(String text, String charset) {
        return text.getBytes(Charset.forName(charset));
    }

    @Test
    public void utf8IsReadAsUtf8InEveryLanguage() {
        String text = "안녕하세요 Привет 東京 Café";
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        for (Locale locale : new Locale[] {Locale.US, Locale.KOREA, Locale.JAPAN,
                Locale.SIMPLIFIED_CHINESE, Locale.TRADITIONAL_CHINESE, new Locale("ru"), new Locale("ar")}) {
            assertEquals(locale.toString(), text, TextDecoder.decode(utf8, locale));
        }
    }

    @Test
    public void emojiAndOtherCharactersOutsideTheBasicPlane() {
        String text = "🎵 Radio 🇰🇷 𠜎";
        assertEquals(text, TextDecoder.decode(text.getBytes(StandardCharsets.UTF_8), Locale.US));
    }

    @Test
    public void byteOrderMarkIsDropped() {
        byte[] bom = {(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'L', 'i', 'v', 'e'};
        assertEquals("Live", TextDecoder.decode(bom, Locale.US));
    }

    @Test
    public void koreanStations() {
        assertEquals("가요 톱10", TextDecoder.decode(bytes("가요 톱10", "EUC-KR"), Locale.KOREA));
        // characters that only the Windows code page (CP949) has
        assertEquals("똠방각하 똘똘이", TextDecoder.decode(bytes("똠방각하 똘똘이", "x-windows-949"), Locale.KOREA));
        // North Korean app language (ko-KP) is still Korean
        assertEquals("조선중앙방송", TextDecoder.decode(bytes("조선중앙방송", "EUC-KR"), new Locale("ko", "KP")));
    }

    @Test
    public void japaneseAndChineseStations() {
        assertEquals("東京の天気", TextDecoder.decode(bytes("東京の天気", "Shift_JIS"), Locale.JAPAN));
        assertEquals("你好世界", TextDecoder.decode(bytes("你好世界", "GBK"), Locale.SIMPLIFIED_CHINESE));
        assertEquals("你好世界", TextDecoder.decode(bytes("你好世界", "Big5"), Locale.TRADITIONAL_CHINESE));
        assertEquals("香港電台", TextDecoder.decode(bytes("香港電台", "Big5-HKSCS"), new Locale("zh", "HK")));
        assertEquals("香港電台", TextDecoder.decode(bytes("香港電台", "Big5"),
                new Locale.Builder().setLanguage("zh").setScript("Hant").build()));
    }

    @Test
    public void europeanAndOtherStations() {
        assertEquals("Привет, мир", TextDecoder.decode(bytes("Привет, мир", "windows-1251"), new Locale("ru")));
        assertEquals("Добрий ранок", TextDecoder.decode(bytes("Добрий ранок", "windows-1251"), new Locale("uk")));
        assertEquals("Zażółć gęślą jaźń", TextDecoder.decode(bytes("Zażółć gęślą jaźń", "windows-1250"), new Locale("pl")));
        assertEquals("Καλημέρα", TextDecoder.decode(bytes("Καλημέρα", "windows-1253"), new Locale("el")));
        assertEquals("Günaydın İstanbul", TextDecoder.decode(bytes("Günaydın İstanbul", "windows-1254"), new Locale("tr")));
        assertEquals("שלום", TextDecoder.decode(bytes("שלום", "windows-1255"), new Locale("he")));
        assertEquals("مرحبا", TextDecoder.decode(bytes("مرحبا", "windows-1256"), new Locale("ar")));
        assertEquals("สวัสดี", TextDecoder.decode(bytes("สวัสดี", "x-windows-874"), new Locale("th")));
    }

    @Test
    public void westernTextEverywhere() {
        // Latin-1 / windows-1252 titles (curly quotes, accents) from Western stations
        String text = "Café “live” – Ñandú";
        assertEquals(text, TextDecoder.decode(bytes(text, "windows-1252"), Locale.US));
        assertEquals(text, TextDecoder.decode(bytes(text, "windows-1252"), Locale.GERMANY));
    }

    @Test
    public void anyBytesGiveText() {
        // bytes that no code page of the language accepts still come out (ISO-8859-1, one character each)
        byte[] odd = {(byte) 0x81, (byte) 0x8d, (byte) 0x8f, (byte) 0x90, (byte) 0x9d};
        assertEquals("\u0081\u008d\u008f\u0090\u009d", TextDecoder.decode(odd, Locale.US));
        assertEquals("", TextDecoder.decode(new byte[0], Locale.KOREA));
        assertNull(TextDecoder.decode(null, Locale.KOREA));
        // no language (or an unusual one): windows-1252 then ISO-8859-1
        assertEquals("é", TextDecoder.decode(new byte[] {(byte) 0xe9}, null));
        assertEquals("é", TextDecoder.decode(new byte[] {(byte) 0xe9}, new Locale("sw")));
    }

    @Test
    public void codePageListsEndWithWestern() {
        for (Locale locale : new Locale[] {Locale.US, Locale.KOREA, Locale.JAPAN, Locale.CHINA,
                Locale.TAIWAN, new Locale("ru"), new Locale("vi"), new Locale("th"), null}) {
            List<String> names = TextDecoder.legacyCharsets(locale);
            assertEquals(String.valueOf(locale), "windows-1252", names.get(names.size() - 1));
        }
        assertEquals("x-windows-949", TextDecoder.legacyCharsets(Locale.KOREA).get(0));
        assertEquals("Big5-HKSCS", TextDecoder.legacyCharsets(Locale.TAIWAN).get(0));
        assertEquals("GB18030", TextDecoder.legacyCharsets(Locale.CHINA).get(0));
        assertTrue(TextDecoder.legacyCharsets(new Locale("ru")).contains("KOI8-R"));
    }
}
