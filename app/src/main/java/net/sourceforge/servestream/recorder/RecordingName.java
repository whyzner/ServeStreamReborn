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

package net.sourceforge.servestream.recorder;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The names of recordings: made of the station and the time it began, and back from the name to the station. */
public final class RecordingName {

    /** A number is added by the system when there is a file of that name already. */
    private static final Pattern RECORDING =
            Pattern.compile("(.+) \\d{4}-\\d{2}-\\d{2} \\d{2}\\.\\d{2}\\.\\d{2}(?: ?\\(\\d+\\))?(?:\\.[A-Za-z0-9]{2,4})?");

    private RecordingName() {
    }

    static String of(String station, Date began, String extension) {
        return base(station) + " " + new SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(began)
                + "." + extension;
    }

    /** The name of a station without characters file systems refuse. */
    public static String base(String station) {
        StringBuilder name = new StringBuilder();
        if (station != null) {
            for (int i = 0; i < station.length() && name.length() < 80; i++) {
                char c = station.charAt(i);
                if (c < 0x20 || c == 0x7f || "\\/:*?\"<>|#%+".indexOf(c) >= 0) {
                    c = ' ';
                }
                if (c == ' ' && (name.length() == 0 || name.charAt(name.length() - 1) == ' ')) {
                    continue;
                }
                name.append(c);
            }
        }
        String base = name.toString().trim();
        while (base.startsWith(".")) {
            base = base.substring(1).trim();
        }
        return base.length() == 0 ? "ServeStream" : base;
    }

    /**
     * The base() of the station a recording was made of, or null when this is not the name of one.
     *
     * @param name a file name, with or without its extension and the folders before it
     */
    public static String stationOf(String name) {
        if (name == null) {
            return null;
        }
        Matcher m = RECORDING.matcher(name.substring(name.lastIndexOf('/') + 1));
        return m.matches() ? m.group(1) : null;
    }
}
