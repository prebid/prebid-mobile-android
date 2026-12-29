package org.prebid.metrics;

import android.content.Context;
import android.view.View;

import org.prebid.mobile.AdSize;
import org.prebid.mobile.BannerAdUnit;
import org.prebid.mobile.InStreamVideoAdUnit;
import org.prebid.mobile.NativeAdUnit;
import org.prebid.mobile.PrebidNativeAd;
import org.prebid.mobile.RewardedVideoAdUnit;
import org.prebid.mobile.api.original.OnFetchDemandResult;
import org.prebid.mobile.api.original.PrebidAdUnit;
import org.prebid.mobile.api.original.PrebidRequest;
import org.prebid.mobile.api.rendering.BannerView;
import org.prebid.mobile.api.rendering.InterstitialAdUnit;
import org.prebid.mobile.api.rendering.RewardedAdUnit;

import java.util.Collections;

/**
 * Uses the public API the way an app that shows every ad format does. Nothing runs this code:
 * ad-formats.pro keeps it, so that R8 leaves the SDK code behind these calls in the measured APK.
 */
final class AdFormats {
    private static final String CONFIG_ID = "config";

    static void render(Context context) {
        new BannerView(context, CONFIG_ID, new AdSize(320, 50)).loadAd();
        InterstitialAdUnit interstitial = new InterstitialAdUnit(context, CONFIG_ID);
        interstitial.loadAd();
        interstitial.show();
        RewardedAdUnit rewarded = new RewardedAdUnit(context, CONFIG_ID);
        rewarded.loadAd();
        rewarded.show();
    }

    static void fetchDemand(Object adRequest, OnFetchDemandResult listener) {
        new BannerAdUnit(CONFIG_ID, 320, 50).fetchDemand(listener);
        new org.prebid.mobile.InterstitialAdUnit(CONFIG_ID).fetchDemand(listener);
        new RewardedVideoAdUnit(CONFIG_ID).fetchDemand(listener);
        new InStreamVideoAdUnit(CONFIG_ID, 640, 480).fetchDemand(listener);
        new NativeAdUnit(CONFIG_ID).fetchDemand(listener);
        new PrebidAdUnit(CONFIG_ID).fetchDemand(adRequest, new PrebidRequest(), listener);
    }

    static void showNative(String cacheId, View container) {
        PrebidNativeAd ad = PrebidNativeAd.create(cacheId);
        ad.registerView(container, Collections.singletonList(container), null);
    }
}
