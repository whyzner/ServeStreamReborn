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

package net.sourceforge.servestream.keyboard;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Finds a station by what was typed. Nothing but the keys is needed for it: a name in Korean is also found by
 * the Latin letters on the keys one would press for it (Korean keyboards: ㄱ is R, ㅏ is K), by the part of a
 * syllable that is there so far, and by the first consonants of its syllables (ㄱㅌㅂㅅ).
 *
 * (No Android in here: StationFinderUnitTest.)
 */
public final class StationFinder {
    // the keys of a Korean keyboard, in the order Unicode has the letters of a syllable
    private static final String INITIAL = "rRseEfaqQtTdwWczxvg";
    private static final String[] MEDIAL = {"k", "o", "i", "O", "j", "p", "u", "P", "h", "hk", "ho", "hl", "y", "n", "nj", "np", "nl", "b", "m", "ml", "l"};
    private static final String[] FINAL = {"", "r", "R", "rt", "s", "sw", "sg", "e", "f", "fr", "fa", "fq", "ft", "fx", "fv", "fg", "a", "q", "qt", "t",
            "T", "d", "w", "c", "z", "x", "v", "g"};
    /** ㄱ to ㅎ as letters of their own (U+3131 on); the vowels follow in the order of MEDIAL. */
    private static final String[] ALONE = {"r", "R", "rt", "s", "sw", "sg", "e", "E", "f", "fr", "fa", "fq", "ft", "fx", "fv", "fg", "a", "q", "Q", "qt", "t",
            "T", "d", "w", "W", "c", "z", "x", "v", "g"};
    private static final char FIRST_SYLLABLE = '\uAC00', LAST_SYLLABLE = '\uD7A3', FIRST_LETTER = '\u3131', FIRST_VOWEL = '\u314F', LAST_LETTER = '\u3163';
    private static final String CONSONANTS = "rsefaqtdwczxvg";

    private StationFinder() {
    }

    /**
     * How well a station fits: 0 is best, -1 is not at all. The one Enter plays comes first, so a name that begins
     * with what was typed is better than one that has it somewhere, and that is better than an address.
     */
    public static int fit(String name, String address, String typed) {
        String letters = plain(typed);
        if (letters.length() == 0) return 0;
        String n = name == null ? "" : name;
        int fits = place(words(n), plain(n), letters);
        if (fits >= 0) return fits;
        String keys = keys(typed);
        if (keys.length() > 0) {
            fits = place(words(keysWithSpaces(n)), keys(n), keys);
            if (fits >= 0) return 3 + fits;
            if (keys.length() > 1) {
                String initials = initials(n);
                if (initials.startsWith(keys)) return 6;
                if (initials.contains(keys)) return 7;
            }
        }
        // (an address is long: a letter or two are in every one of them)
        return letters.length() > 2 && address != null && plain(withoutScheme(address)).contains(letters) ? 8 : -1;
    }

    /** Whether it is found as it was typed, and not by the keys of a Korean keyboard. */
    public static boolean isLatin(String name, String typed) {
        return name != null && plain(name).contains(plain(typed));
    }

    /** 0 at the beginning, 1 at the beginning of a word, 2 anywhere, -1 not at all. */
    private static int place(List<String> words, String whole, String typed) {
        if (whole.startsWith(typed)) return 0;
        for (int i = 1; i < words.size(); i++) {
            // (from there on, for one may type more than one word)
            StringBuilder rest = new StringBuilder();
            for (int j = i; j < words.size(); j++) rest.append(words.get(j));
            if (rest.toString().startsWith(typed)) return 1;
        }
        return whole.contains(typed) ? 2 : -1;
    }

    private static List<String> words(String text) {
        List<String> words = new ArrayList<String>();
        for (String word : text.split("[^\\p{L}\\p{N}]+")) {
            if (word.length() > 0) words.add(word.toLowerCase(Locale.ROOT));
        }
        return words;
    }

    /** Small letters and digits only: "SBS 파워FM" is found by "sbs파워" and "91.9" by "919". */
    private static String plain(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetterOrDigit(c)) out.append(Character.toLowerCase(c));
        }
        return out.toString();
    }

    private static String withoutScheme(String address) {
        int at = address.indexOf("://");
        return at < 0 ? address : address.substring(at + 3);
    }

    /** The keys one presses for this, all small (ㄲ and ㄱ are the same here), and nothing else. */
    static String keys(String text) {
        return plain(keysWithSpaces(text));
    }

    private static String keysWithSpaces(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= FIRST_SYLLABLE && c <= LAST_SYLLABLE) {
                int at = c - FIRST_SYLLABLE;
                out.append(INITIAL.charAt(at / 588)).append(MEDIAL[at % 588 / 28]).append(FINAL[at % 28]);
            } else if (c >= FIRST_VOWEL && c <= LAST_LETTER) {
                out.append(MEDIAL[c - FIRST_VOWEL]);
            } else if (c >= FIRST_LETTER && c < FIRST_VOWEL) {
                out.append(ALONE[c - FIRST_LETTER]);
            } else {
                out.append(c);
            }
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }

    /** The first consonant of each syllable, the first letter of each word, and digits. */
    static String initials(String name) {
        StringBuilder out = new StringBuilder();
        boolean inside = false; // of a word in other letters
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c >= FIRST_SYLLABLE && c <= LAST_SYLLABLE) {
                out.append(Character.toLowerCase(INITIAL.charAt((c - FIRST_SYLLABLE) / 588)));
                inside = false;
            } else if (Character.isDigit(c)) {
                out.append(c);
                inside = false;
            } else if (Character.isLetter(c)) {
                if (!inside) out.append(Character.toLowerCase(c));
                inside = true;
            } else {
                inside = false;
            }
        }
        return out.toString();
    }

    /** What these keys write on a Korean keyboard, for the eye: "ryxhd" is 교통. */
    public static String hangul(String typed) {
        StringBuilder out = new StringBuilder();
        int initial = -1, medial = -1, last = 0;
        for (int i = 0; i < typed.length(); i++) {
            char c = typed.charAt(i);
            String key = key(c);
            int consonant = INITIAL.indexOf(key), vowel = index(MEDIAL, key);
            if (consonant >= 0) {
                if (initial >= 0 && medial >= 0) {
                    int more = index(FINAL, FINAL[last] + key);
                    if (more > 0) {
                        last = more;
                        continue;
                    }
                }
                close(out, initial, medial, last);
                initial = consonant;
                medial = -1;
                last = 0;
            } else if (vowel >= 0) {
                if (initial >= 0 && medial < 0) {
                    medial = vowel;
                } else if (initial >= 0 && last == 0 && index(MEDIAL, MEDIAL[medial] + key) >= 0) {
                    medial = index(MEDIAL, MEDIAL[medial] + key);
                } else if (initial >= 0 && last > 0) {
                    // the last consonant belongs to this vowel
                    String end = FINAL[last];
                    int moves = INITIAL.indexOf(end.charAt(end.length() - 1));
                    close(out, initial, medial, index(FINAL, end.substring(0, end.length() - 1)));
                    initial = moves;
                    medial = vowel;
                    last = 0;
                } else {
                    close(out, initial, medial, last);
                    initial = medial = -1;
                    last = 0;
                    out.append((char) (FIRST_VOWEL + vowel));
                }
            } else {
                close(out, initial, medial, last);
                initial = medial = -1;
                last = 0;
                out.append(c);
            }
        }
        close(out, initial, medial, last);
        return out.toString();
    }

    /** Only some of the letters are others with the shift key. */
    private static String key(char c) {
        return String.valueOf("REQTWOP".indexOf(c) >= 0 ? c : Character.toLowerCase(c));
    }

    private static int index(String[] of, String what) {
        for (int i = 0; i < of.length; i++) {
            if (of[i].equals(what)) return i;
        }
        return -1;
    }

    private static void close(StringBuilder out, int initial, int medial, int last) {
        if (initial < 0) return;
        if (medial < 0) {
            out.append((char) (FIRST_LETTER + index(ALONE, String.valueOf(INITIAL.charAt(initial)))));
        } else {
            out.append((char) (FIRST_SYLLABLE + initial * 588 + medial * 28 + last));
        }
    }
}
