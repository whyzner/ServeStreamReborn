package net.sourceforge.servestream.recorder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Date;
import java.util.GregorianCalendar;

/** JVM tests for the names of recordings (no device needed). */
public class RecordingNameUnitTest {
    private static final Date DAY = new GregorianCalendar(2026, 11, 27, 0, 14, 2).getTime();

    @Test
    public void namesTellTheStationAndTheTime() {
        assertEquals("Radio Seoul 2026-12-27 00.14.02.mp3", RecordingName.of("Radio Seoul", DAY, "mp3"));
        assertEquals("CBS 표준FM 98.1 2026-12-27 00.14.02.aac", RecordingName.of("CBS 표준FM 98.1", DAY, "aac"));
        assertEquals("ServeStream 2026-12-27 00.14.02.ogg", RecordingName.of(null, DAY, "ogg"));
        assertEquals("ServeStream 2026-12-27 00.14.02.ogg", RecordingName.of(" ./ ", DAY, "ogg"));
    }

    @Test
    public void charactersFileSystemsRefuseAreLeftOut() {
        assertEquals("K-Radio 1230 (우리방송)", RecordingName.base("K-Radio 1230 (우리방송)"));
        assertEquals("AC DC Rock Pop", RecordingName.base("  AC/DC: Rock*?Pop\n"));
        assertEquals("hidden", RecordingName.base("..hidden"));
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 200; i++) longName.append('가');
        assertEquals(80, RecordingName.base(longName.toString()).length());
    }

    @Test
    public void theStationIsFoundInTheName() {
        for (String station : new String[] {"Radio Seoul", "SBS POWER FM 107.7", "CBS 표준FM 98.1", "K-Radio 1230 (우리방송)", "AC/DC: Rock", "2026-12-27 00.14.02", "Radio 2 (1)"}) {
            for (String extension : new String[] {"mp3", "aac", "ogg", "flac", "mp2", "mka"}) {
                String name = RecordingName.of(station, DAY, extension);
                String title = name.substring(0, name.lastIndexOf('.'));
                assertEquals(RecordingName.base(station), RecordingName.stationOf(name));
                assertEquals(RecordingName.base(station), RecordingName.stationOf(title));
                assertEquals(RecordingName.base(station), RecordingName.stationOf("1A2B-3C4D:Radio/" + name));
                assertEquals(RecordingName.base(station), RecordingName.stationOf(title + " (1)." + extension));
                assertEquals(RecordingName.base(station), RecordingName.stationOf(title + "(2)"));
            }
        }
    }

    @Test
    public void otherNamesAreNoRecordings() {
        assertNull(RecordingName.stationOf(null));
        assertNull(RecordingName.stationOf(""));
        assertNull(RecordingName.stationOf("Radio Seoul"));
        assertNull(RecordingName.stationOf("Radio Seoul 2026-12-27.mp3"));
        assertNull(RecordingName.stationOf("2026-12-27 00.14.02.mp3"));
        assertNull(RecordingName.stationOf("Radio Seoul 2026-12-27 00.14.02 live.mp3"));
        assertTrue(RecordingName.stationOf("song.mp3") == null);
    }
}
