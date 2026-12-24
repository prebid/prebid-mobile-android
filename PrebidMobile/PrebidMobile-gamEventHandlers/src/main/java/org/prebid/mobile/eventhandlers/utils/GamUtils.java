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
import org.prebid.mobile.NativeAdUnit;
import org.prebid.mobile.eventhandlers.AdManagerRequestConfiguration;
import org.prebid.mobile.rendering.bidding.data.bid.Bid;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

public class GamUtils {

    // Track the actual targeting bundle because requests built from the same GAM builder can share it.
    private static final Map<Bundle, Map<String, TargetingChange>> appliedTargeting = new WeakHashMap<>();
    private static final String KEY_IS_PREBID_CREATIVE = "isPrebid";

    /**
     * Replaces the Prebid targeting of the request with the keywords in {@code extras}.
     * An empty bundle clears keywords previously applied by this helper. Targeting supplied
     * by the publisher or by the Original API's {@code fetchDemand(adRequest)} is preserved.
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

        handleGamCustomTargetingUpdate(adRequest, keywords);
    }

    public static void handleGamCustomTargetingUpdate(AdManagerAdRequest adRequest, Map<String, String> keywords) {
        Bundle bundle = adRequest.getCustomTargeting();
        synchronized (appliedTargeting) {
            Map<String, TargetingChange> previousChanges = appliedTargeting.remove(bundle);
            if (previousChanges != null) {
                for (Map.Entry<String, TargetingChange> entry : previousChanges.entrySet()) {
                    String key = entry.getKey();
                    TargetingChange change = entry.getValue();
                    // Keep updates made outside this helper since the previous call.
                    if (bundle.containsKey(key) && Objects.equals(bundle.getString(key), change.appliedValue)) {
                        if (change.previousValue == null) {
                            bundle.remove(key);
                        } else {
                            bundle.putString(key, change.previousValue);
                        }
                    }
                }
            }

            if (keywords == null || keywords.isEmpty()) {
                return;
            }

            Map<String, TargetingChange> changes = new HashMap<>();
            for (Map.Entry<String, String> entry : keywords.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();
                changes.put(key, new TargetingChange(bundle.getString(key), value));
                bundle.putString(key, value);
            }
            appliedTargeting.put(bundle, changes);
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

    private static final class TargetingChange {
        private final String previousValue;
        private final String appliedValue;

        private TargetingChange(String previousValue, String appliedValue) {
            this.previousValue = previousValue;
            this.appliedValue = appliedValue;
        }
    }
}
