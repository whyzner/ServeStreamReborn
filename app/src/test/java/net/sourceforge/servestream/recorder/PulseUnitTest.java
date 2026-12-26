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

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PulseUnitTest {
    private static long at(int h, int m, double s) {
        return Math.round((h * 3600 + m * 60 + s) * 1000);
    }

    private static void run(Pulse pulse, long from, long to) {
        for (long now = from; now <= to; now += Pulse.TICK) pulse.tick(now);
    }

    /** Two recordings on a vivo X300 Ultra that the phone stopped; 128 kbit/s, so 16 bytes a millisecond. */
    @Test
    public void theTwoRecordingsOnVivo() {
        Pulse first = new Pulse();
        run(first, at(12, 50, 21.195), at(12, 53, 55.296));
        run(first, at(13, 18, 44.190), at(13, 18, 49.686));
        first.tick(at(13, 18, 53.163));
        assertEquals(at(0, 24, 36), first.lost(at(13, 18, 53.163) - at(12, 50, 21.195), 3765668 / 16, 0), 1000);

        Pulse second = new Pulse();
        run(second, at(13, 19, 24.135), at(13, 25, 28.708));
        second.tick(at(14, 5, 51.983));
        assertEquals(at(0, 40, 15), second.lost(at(14, 5, 51.983) - at(13, 19, 24.135), 5963098 / 16, 0), 1000);
    }

    @Test
    public void nothingIsMissingWhenTheAppKeptRunning() {
        Pulse pulse = new Pulse();
        run(pulse, 1000, 291000);
        assertEquals("the server sends eight seconds ahead", 0, pulse.lost(290000, 297600, 0));
        assertEquals("the server lags", 0, pulse.lost(290000, 278000, 0));
    }

    @Test
    public void aBusyPhoneIsNotAStop() {
        Pulse pulse = new Pulse();
        for (long now = 1000; now < 600000; now += 12000) pulse.tick(now);
        assertEquals(0, pulse.asleep());
    }

    @Test
    public void aShortStopThatTheBufferBridged() {
        Pulse pulse = new Pulse();
        run(pulse, 1000, 61000);
        run(pulse, 81000, 121000);
        assertEquals("nothing lost", 0, pulse.lost(120000, 123000, 0));
        assertEquals("the connection was lost", 17000, pulse.lost(120000, 103000, 0));
    }

    @Test
    public void theConnectionWasAway() {
        Pulse pulse = new Pulse();
        run(pulse, 1000, 601000);
        assertEquals("a break that an HLS playlist bridged", 0, pulse.lost(600000, 606000, 0));
        assertEquals("a frame at the seam", 0, pulse.lost(600000, 604000, 23));
        assertEquals("known exactly, although the file began ahead of the clock", 12000,
                pulse.lost(600000, 608000, 12000));
    }

    /** The phone stops the app, and that breaks the connection: the same time is not counted twice. */
    @Test
    public void theSameTimeIsNotCountedTwice() {
        Pulse pulse = new Pulse();
        run(pulse, 1000, 61000);
        run(pulse, 1061000, 1121000);
        assertEquals(1000000, pulse.asleep());
        assertEquals(990000, pulse.lost(1120000, 136000, 990000));
        assertEquals("another break of two minutes", 1110000, pulse.lost(1420000, 310000, 120000));
    }
}
