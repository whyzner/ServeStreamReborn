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
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RetryUnitTest {
    /** Tries that fail at once, until it gives up: how many there were. */
    private static int tries(Retry retry, long eachTakes) {
        int tries = 0;
        long wait;
        while ((wait = retry.next()) >= 0) {
            retry.spent(wait + eachTakes);
            tries++;
        }
        return tries;
    }

    @Test
    public void atOnceThenOftenThenSeldom() {
        Retry retry = new Retry();
        long[] waits = new long[60];
        for (int i = 0; i < waits.length; i++) {
            waits[i] = retry.next();
            retry.spent(waits[i]);
        }
        assertEquals("the first try is made at once", 0, waits[0]);
        assertEquals(1000, waits[1]);
        for (int i = 1; i < waits.length; i++) assertTrue(waits[i] >= waits[i - 1]);
        assertEquals(30000, waits[waits.length - 1]);
    }

    @Test
    public void givesUpAfterAnHour() {
        Retry retry = new Retry();
        int tries = tries(retry, 0);
        assertTrue("tries: " + tries, tries > 100 && tries < 200);
        assertEquals(-1, retry.next());
    }

    @Test
    public void aGoodConnectionStartsOver() {
        Retry retry = new Retry();
        tries(retry, 0);
        retry.held(Retry.GOOD - 1);
        assertEquals("one that broke off again soon does not", -1, retry.next());
        retry.held(Retry.GOOD);
        assertEquals(0, retry.next());
        assertEquals(1000, retry.next());
    }

    /** The phone stopped the app for eight hours in the middle of a try: that time does not count. */
    @Test
    public void aStoppedAppDoesNotGiveUp() {
        Retry retry = new Retry();
        retry.next();
        retry.spent(8 * 60 * 60 * 1000L);
        assertTrue(retry.next() >= 0);
    }
}
