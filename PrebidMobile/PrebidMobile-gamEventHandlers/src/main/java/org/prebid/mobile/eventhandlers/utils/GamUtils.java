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

package org.prebid.mobile.eventhandlers.utils;

import android.os.Bundle;
import com.google.android.gms.ads.admanager.AdManagerAdRequest;
import com.google.android.gms.ads.nativead.NativeAd;
import com.google.android.gms.ads.nativead.NativeCustomFormatAd;
import org.prebid.mobile.LogUtil;
import org.prebid.mobile.NativeAdUnit;
import org.prebid.mobile.eventhandlers.AdManagerRequestConfiguration;
import org.prebid.mobile.rendering.bidding.data.bid.Bid;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

public class GamUtils {

    private static final String TAG = GamUtils.class.getSimpleName();
    static final HashSet<String> RESERVED_KEYS;
    private static final String KEY_IS_PREBID_CREATIVE = "isPrebid";

    static {
        RESERVED_KEYS = new HashSet<>();
    }

    /**
     * Replaces the Prebid targeting of the request with the keywords in {@code extras}.
     * <p>
     * With no keywords in {@code extras} the request is left as it is. In the Original API,
     * {@code fetchDemand(adRequest)} has already set the targeting on the request, and removing it here
     * would cost the ad its Prebid demand.
     */
    public static void prepare(AdManagerAdRequest adRequest, Bundle extras) {
        Map<String, String> keywords = new HashMap<>();
        for (String key : extras.keySet()) {
            Object value = extras.get(key);
            if (value instanceof String) {
                if (!key.equals(NativeAdUnit.BUNDLE_KEY_CACHE_ID)) {
                    keywords.put(key, (String) value);
                }
            }
        }

        if (keywords.isEmpty()) {
            LogUtil.debug(TAG, "prepare: no keywords to add, the request is left as it is");
            return;
        }

        handleGamCustomTargetingUpdate(adRequest, keywords);
    }

    public static void handleGamCustomTargetingUpdate(AdManagerAdRequest adRequest, Map<String, String> keywords) {
        removeUsedCustomTargetingForGam(adRequest);

        if (keywords == null || keywords.isEmpty()) {
            LogUtil.error(TAG, "prepare: Failed. Result contains invalid keywords");
            return;
        }

        Bundle bundle = adRequest.getCustomTargeting();
        for (String key : keywords.keySet()) {
            bundle.putString(key, keywords.get(key));
            addReservedKeys(key);
        }
    }

    public static AdManagerAdRequest buildAdManagerRequest(
            Bid bid,
            AdManagerRequestConfiguration requestConfiguration
    ) {
        AdManagerAdRequest.Builder builder = new AdManagerAdRequest.Builder();
        if (requestConfiguration != null) {
            requestConfiguration.configure(builder);
        }

        AdManagerAdRequest adRequest = builder.build();
        if (bid != null) {
            Map<String, String> targetingMap = new HashMap<>(bid.getPrebid().getTargeting());
            handleGamCustomTargetingUpdate(adRequest, targetingMap);
        }

        return adRequest;
    }

    public static boolean didPrebidWin(NativeAd unifiedNativeAd) {
        if (unifiedNativeAd == null) {
            return false;
        }

        final String body = unifiedNativeAd.getBody();
        return KEY_IS_PREBID_CREATIVE.equals(body);
    }

    public static boolean didPrebidWin(NativeCustomFormatAd ad) {
        if (ad == null) {
            return false;
        }

        CharSequence isPrebidValue = ad.getText(KEY_IS_PREBID_CREATIVE);

        return isPrebidValue != null && "1".contentEquals(isPrebidValue);
    }

    private static void removeUsedCustomTargetingForGam(AdManagerAdRequest adRequestObj) {
        Bundle bundle = adRequestObj.getCustomTargeting();
        if (RESERVED_KEYS != null) {
            for (String key : RESERVED_KEYS) {
                bundle.remove(key);
            }
        }
    }

    private static void addReservedKeys(String key) {
        synchronized (RESERVED_KEYS) {
            RESERVED_KEYS.add(key);
        }
    }
}
