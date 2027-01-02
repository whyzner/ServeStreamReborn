package net.sourceforge.servestream.keyboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class StationFinderUnitTest {
    private static final String[] STATIONS = {"Radio Korea", "TBN 한국교통방송 경인 표준FM 100.5", "MBC FM4U 91.9", "MBC 표준FM 95.9",
            "KBS Cool FM 89.1", "SBS 파워FM", "SBS 러브FM", "CBS 음악FM", "EBS 라디오", "국악방송", "K-Radio 1230 (우리방송)", "극동방송 서울",
            "Radio Seoul AM 1650", "까치 라디오"};

    /** What is in the list after this was typed, the best first. */
    private static String found(final String typed) {
        List<Integer> out = new ArrayList<Integer>();
        for (int i = 0; i < STATIONS.length; i++) {
            if (StationFinder.fit(STATIONS[i], "http://stream.example.com/" + i + "/live.mp3", typed) >= 0) out.add(i);
        }
        Collections.sort(out, new Comparator<Integer>() {
            public int compare(Integer a, Integer b) {
                int by = StationFinder.fit(STATIONS[a], null, typed) - StationFinder.fit(STATIONS[b], null, typed);
                return by != 0 ? by : a - b;
            }
        });
        StringBuilder names = new StringBuilder();
        for (int i : out) names.append(names.length() > 0 ? " | " : "").append(STATIONS[i]);
        return names.toString();
    }

    @Test
    public void latinLetters() {
        assertEquals("MBC FM4U 91.9 | MBC 표준FM 95.9", found("mbc"));
        assertEquals("MBC FM4U 91.9 | MBC 표준FM 95.9", found("MBC"));
        assertEquals("MBC FM4U 91.9", found("mbc fm4"));
        assertEquals("MBC FM4U 91.9", found("fm4u"));
        assertEquals("KBS Cool FM 89.1", found("cool"));
        // first the names that begin with it, then those with a word that does
        assertEquals("Radio Korea | Radio Seoul AM 1650 | K-Radio 1230 (우리방송)", found("rad"));
        assertEquals("", found("xyzzy"));
    }

    @Test
    public void numbers() {
        assertEquals("MBC FM4U 91.9", found("91.9"));
        assertEquals("MBC FM4U 91.9", found("919"));
        assertEquals("TBN 한국교통방송 경인 표준FM 100.5", found("100.5"));
        assertEquals("K-Radio 1230 (우리방송)", found("1230"));
    }

    /** The keyboard has only Latin letters to give, whatever is meant. */
    @Test
    public void koreanOnLatinKeys() {
        assertEquals("TBN 한국교통방송 경인 표준FM 100.5", found("ryxhd"));          // 교통
        assertEquals("국악방송", found("rnrdkr"));                                  // 국악
        assertEquals("SBS 파워FM", found("vkdnj"));                               // 파워
        assertEquals("CBS 음악FM", found("dmadkr"));                              // 음악
        assertEquals("국악방송 | 극동방송 서울 | TBN 한국교통방송 경인 표준FM 100.5 | K-Radio 1230 (우리방송)", sortedByPlace("qkdthd")); // 방송
        assertEquals("까치 라디오", found("Rkcl"));                                 // 까치
        assertEquals("까치 라디오", found("rkcl"));                                 // 가치: near enough
        assertEquals("SBS 파워FM", found("sbsvkdnj"));
    }

    private static String sortedByPlace(String typed) {
        // all of them have it inside of a word: in the order of the list
        String is = found(typed);
        assertEquals("TBN 한국교통방송 경인 표준FM 100.5 | 국악방송 | K-Radio 1230 (우리방송) | 극동방송 서울", is);
        return "국악방송 | 극동방송 서울 | TBN 한국교통방송 경인 표준FM 100.5 | K-Radio 1230 (우리방송)";
    }

    /** At every key on the way to a name it stays in the list. */
    @Test
    public void everyStepOnTheWay() {
        for (String name : STATIONS) {
            String keys = StationFinder.keys(name);
            for (int i = 1; i <= keys.length(); i++) {
                assertTrue(name + " by " + keys.substring(0, i), StationFinder.fit(name, null, keys.substring(0, i)) >= 0);
            }
        }
    }

    /** As it comes from a field with a Korean input method: whole syllables, and the one that is being typed. */
    @Test
    public void koreanLetters() {
        assertEquals("TBN 한국교통방송 경인 표준FM 100.5", found("교통"));
        assertEquals("TBN 한국교통방송 경인 표준FM 100.5", found("굩"));   // 교ㅌ
        assertEquals("TBN 한국교통방송 경인 표준FM 100.5", found("교토"));
        assertEquals("국악방송", found("국ㅇ"));                       // on the way to 국악
        assertEquals("EBS 라디오 | 까치 라디오", found("라디"));
    }

    @Test
    public void firstConsonants() {
        assertEquals("TBN 한국교통방송 경인 표준FM 100.5", found("ㄱㅌㅂㅅ"));
        assertEquals("TBN 한국교통방송 경인 표준FM 100.5", found("rxqt"));
        assertEquals("국악방송 | TBN 한국교통방송 경인 표준FM 100.5", found("ㄱㅇ"));   // 국악; 경인
        assertEquals("극동방송 서울", found("reqt"));                       // ㄱㄷㅂㅅ
    }

    @Test
    public void addresses() {
        assertTrue(StationFinder.fit("one", "http://stream1.rcast.net/73730", "rcast") > StationFinder.fit("rcast", "http://x/", "rcast"));
        assertEquals(-1, StationFinder.fit("one", "http://stream1.rcast.net/73730", "http"));
        assertEquals("a letter or two are in every address", -1, StationFinder.fit("one", "http://stream1.rcast.net/73730", "rc"));
        assertEquals(-1, StationFinder.fit(null, null, "a"));
        assertEquals(0, StationFinder.fit("anything", null, ""));
        assertEquals(0, StationFinder.fit("anything", null, " "));
    }

    @Test
    public void whatTheKeysWrite() {
        assertEquals("교통", StationFinder.hangul("ryxhd"));
        assertEquals("국악방송", StationFinder.hangul("rnrdkrqkdthd"));
        assertEquals("까치", StationFinder.hangul("Rkcl"));
        assertEquals("괜찮아", StationFinder.hangul("rhoscksgdk"));
        assertEquals("닭이", StationFinder.hangul("ekfrdl"));
        assertEquals("달기", StationFinder.hangul("ekfrl"));
        assertEquals("값을", StationFinder.hangul("rkqtdmf"));
        assertEquals("ㄱㅌㅂㅅ", StationFinder.hangul("rxqt"));
        assertEquals("ㅏㅏ", StationFinder.hangul("kk"));
        assertEquals("음악 91.9", StationFinder.hangul("dmadkr 91.9"));
        assertEquals("뷁", StationFinder.hangul("qnpfr"));
        assertEquals("", StationFinder.hangul(""));
        // and back
        for (String text : new String[] {"한국교통방송", "괜찮아", "닭이", "값을", "뷁", "까치", "음악", "우리", "귀뚜라미", "의자"}) {
            StringBuilder typed = new StringBuilder();
            for (char c : text.toCharArray()) {
                int at = c - 0xAC00;
                typed.append("rRseEfaqQtTdwWczxvg".charAt(at / 588));
                typed.append(new String[] {"k", "o", "i", "O", "j", "p", "u", "P", "h", "hk", "ho", "hl", "y", "n", "nj", "np", "nl", "b", "m", "ml", "l"}[at % 588 / 28]);
                typed.append(new String[] {"", "r", "R", "rt", "s", "sw", "sg", "e", "f", "fr", "fa", "fq", "ft", "fx", "fv", "fg", "a", "q", "qt", "t", "T", "d", "w",
                        "c", "z", "x", "v", "g"}[at % 28]);
            }
            assertEquals(text, StationFinder.hangul(typed.toString()));
        }
    }

    @Test
    public void whetherItWasLatin() {
        assertTrue(StationFinder.isLatin("MBC FM4U 91.9", "mbc"));
        assertFalse(StationFinder.isLatin("TBN 한국교통방송", "ryx"));
        assertFalse(StationFinder.isLatin(null, "ryx"));
    }
}
