/*
 *    Copyright 2018-2026 Prebid.org, Inc.
 *
 *    Licensed under the Apache License, Version 2.0 (the "License");
 *    you may not use this file except in compliance with the License.
 *    You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 *    Unless required by applicable law or agreed to in writing, software
 *    distributed under the License is distributed on an "AS IS" BASIS,
 *    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *    See the License for the specific language governing permissions and
 *    limitations under the License.
 */

package org.prebid.mobile.rendering.video.vast;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.prebid.mobile.rendering.utils.helpers.Utils;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

// The skipoffset of a Linear creative and the offset of a progress tracker: a time or, since VAST 3.0,
// a percentage of the creative's duration.
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 21)
public class VastTimeOffsetTest {

    @Test
    public void parse_times() {
        VastTimeOffset offset = VastTimeOffset.parse("00:00:05");
        assertFalse(offset.isPercentage());
        assertEquals(5_000, offset.toMillis(30_000));
        assertEquals(65_250, VastTimeOffset.parse("00:01:05.250").toMillis(30_000));
        assertEquals(5_500, VastTimeOffset.parse("00:00:05.5").toMillis(30_000));
        assertEquals(3_600_000, VastTimeOffset.parse("01:00:00").toMillis(-1));

        // Values that are not VAST times are read as Utils.getMsFrom reads them.
        assertEquals(-1, VastTimeOffset.parse("").toMillis(30_000));
        assertEquals(0, VastTimeOffset.parse("abc").toMillis(30_000));
    }

    @Test
    public void parse_percentages() {
        VastTimeOffset offset = VastTimeOffset.parse("25%");
        assertTrue(offset.isPercentage());
        assertEquals(7_500, offset.toMillis(30_000));
        assertEquals(3_750, VastTimeOffset.parse("12.5%").toMillis(30_000));
        assertEquals(30_000, VastTimeOffset.parse(" 100 % ").toMillis(30_000));
        assertEquals(0, VastTimeOffset.parse("0%").toMillis(30_000));
    }

    @Test
    public void percentageOfUnknownDuration() {
        assertEquals(-1, VastTimeOffset.parse("25%").toMillis(-1));
        assertEquals(-1, VastTimeOffset.parse("25%").toMillis(0));
        assertEquals(5_000, VastTimeOffset.parse("00:00:05").toMillis(0));
    }

    @Test
    public void parse_invalidValues() {
        assertNull(VastTimeOffset.parse(null));
        assertNull(VastTimeOffset.parse("%"));
        assertNull(VastTimeOffset.parse("abc%"));
        assertNull(VastTimeOffset.parse("-10%"));
        assertNull(VastTimeOffset.parse("NaN%"));
        assertNull(VastTimeOffset.parse("Infinity%"));
    }

    // The date format that reads VAST times stopped before the milliseconds.
    @Test
    public void getMsFrom_keepsMilliseconds() {
        assertEquals(15_000, Utils.getMsFrom("00:00:15"));
        assertEquals(15_500, Utils.getMsFrom("00:00:15.500"));
        assertEquals(15_500, Utils.getMsFrom("00:00:15.5"));
        assertEquals(15_050, Utils.getMsFrom("00:00:15.05"));
        assertEquals(3_723_004, Utils.getMsFrom("01:02:03.004"));
        assertEquals(-1, Utils.getMsFrom(""));
        assertEquals(-1, Utils.getMsFrom(null));
    }
}
