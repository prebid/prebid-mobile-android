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

import androidx.annotation.Nullable;

import org.prebid.mobile.rendering.utils.helpers.Utils;

/**
 * A point in the timeline of a Linear creative: the {@code skipoffset} attribute of {@code <Linear>} and the
 * {@code offset} attribute of a {@code progress} {@code <Tracking>} element. VAST 3.0 and later allow either a time
 * ({@code HH:MM:SS} or {@code HH:MM:SS.mmm}) or a percentage of the creative's {@code <Duration>} ({@code n%}).
 */
public final class VastTimeOffset {

    private final long millis;
    private final double percentage;
    private final boolean isPercentage;

    private VastTimeOffset(long millis, double percentage, boolean isPercentage) {
        this.millis = millis;
        this.percentage = percentage;
        this.isPercentage = isPercentage;
    }

    /**
     * @return null for a missing value, or for a percentage that is not a finite, non-negative number. A time is
     * read with {@link Utils#getMsFrom(String)}, so every value that is not a percentage keeps the meaning it had
     * before percentages were supported.
     */
    @Nullable
    public static VastTimeOffset parse(@Nullable String value) {
        if (value == null) {
            return null;
        }

        String trimmed = value.trim();
        if (!trimmed.endsWith("%")) {
            return new VastTimeOffset(Utils.getMsFrom(value), 0, false);
        }

        try {
            double percentage = Double.parseDouble(trimmed.substring(0, trimmed.length() - 1).trim());
            if (Double.isNaN(percentage) || Double.isInfinite(percentage) || percentage < 0) {
                return null;
            }
            return new VastTimeOffset(0, percentage, true);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public boolean isPercentage() {
        return isPercentage;
    }

    /**
     * @param durationMillis the duration of the creative, 0 or less when unknown
     * @return the offset in milliseconds from the start of the creative, or -1 for a percentage of an unknown
     * duration, which VAST 4.3, section 3.14.3, lets the player ignore
     */
    public long toMillis(long durationMillis) {
        if (!isPercentage) {
            return millis;
        }
        if (durationMillis <= 0) {
            return -1;
        }
        return Math.round(durationMillis * percentage / 100);
    }
}
