/*
 *    Copyright 2018-2021 Prebid.org, Inc.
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

package org.prebid.mobile.rendering.utils.helpers;

import android.util.Base64;

import androidx.annotation.Nullable;
import org.json.JSONObject;
import org.prebid.mobile.LogUtil;
import org.prebid.mobile.rendering.models.internal.MacrosModel;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;

public class MacrosResolutionHelper {
    private static final String TAG = MacrosResolutionHelper.class.getSimpleName();

    private static final String MACROS_TARGETING_MAP_KEY = "%%PATTERN:TARGETINGMAP%%";
    private static final String MACROS_PATTERN_PREFIX = "%%PATTERN:";
    private static final String MACROS_PATTERN_POSTFIX = "%%";

    private static final String REGEX_NON_RESOLVED_MACROS = "\"?" + MACROS_PATTERN_PREFIX + ".*" + MACROS_PATTERN_POSTFIX + "\"?";

    private MacrosResolutionHelper() {

    }

    public static String resolveTargetingMarcos(String creative, Map<String, String> targetingMap) {
        if (targetingMap == null) {
            LogUtil.error(TAG, "resolveMacros: Failed. Targeting map is null.");
            return creative;
        }

        String targetingMapJson = new JSONObject(targetingMap).toString();
        creative = replace(MACROS_TARGETING_MAP_KEY, creative, targetingMapJson);

        for (Map.Entry<String, String> entry : targetingMap.entrySet()) {
            String macros = MACROS_PATTERN_PREFIX + entry.getKey() + MACROS_PATTERN_POSTFIX;
            creative = replace(macros, creative, entry.getValue());
        }

        creative = replace(REGEX_NON_RESOLVED_MACROS, creative, "null");

        return creative;
    }

    /**
     * The bidder's own bid, {@code ext.origbidcpm}, for {@code ${AUCTION_PRICE}}. It is in the bidder's currency
     * ({@code ext.origbidcur}), so it differs from {@code price} after currency conversion as well as after Prebid
     * Server's bid adjustments: a 1.00 EUR bid in a USD auction gives 1.0, not the converted price. Prebid.js fills
     * the macro the same way ({@code originalCpm || cpm}).
     * Returns {@code null} when {@code ext.origbidcpm} is missing, zero or not a number; callers then use {@code price}.
     */
    @Nullable
    public static String originalBidPrice(@Nullable JSONObject bid) {
        JSONObject ext = bid != null ? bid.optJSONObject("ext") : null;
        Object originalPrice = ext != null ? ext.opt("origbidcpm") : null;
        if (originalPrice instanceof Number && ((Number) originalPrice).doubleValue() != 0) {
            return originalPrice.toString();
        }
        return null;
    }

    public static Map<String, MacrosModel> auctionPriceMacros(String price) {
        Map<String, MacrosModel> macros = new HashMap<>();
        macros.put(MacrosModel.MACROS_AUCTION_PRICE, new MacrosModel(Matcher.quoteReplacement(price)));
        String encodedPrice = Base64.encodeToString(price.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        macros.put(MacrosModel.MACROS_AUCTION_PRICE_BASE_64, new MacrosModel(encodedPrice));
        return macros;
    }

    public static String resolveAuctionMacros(String target, Map<String, MacrosModel> replaceMacrosMap) {
        if (replaceMacrosMap == null || replaceMacrosMap.isEmpty()) {
            LogUtil.error(TAG, "resolveAuctionMacros: Failed. Macros map is null or empty.");
            return target;
        }

        for (Map.Entry<String, MacrosModel> modelEntry : replaceMacrosMap.entrySet()) {
            String macrosKey = modelEntry.getKey();
            String replaceValue = modelEntry.getValue().getReplaceValue();

            target = replace(macrosKey, target, replaceValue);
        }

        return target;
    }

    private static String replace(String macros, String input, String replacement) {
        if (input == null || input.isEmpty()) {
            return "";
        }

        if (replacement == null) {
            LogUtil.error(TAG, "replace: Failed. Replacement string is null. Maybe you need to use NativeAdConfiguration.setNativeStylesCreative");
            return "";
        }

        return input.replaceAll(macros, replacement);
    }
}
