/*
 *    Copyright 2018-2019 Prebid.org, Inc.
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

package org.prebid.mobile;

import static org.prebid.mobile.PrebidMobile.AUTO_REFRESH_DELAY_MAX;
import static org.prebid.mobile.PrebidMobile.AUTO_REFRESH_DELAY_MIN;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.text.TextUtils;
import android.view.View;

import androidx.annotation.IntRange;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import org.jetbrains.annotations.NotNull;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.data.BidInfo;
import org.prebid.mobile.api.data.FetchDemandResult;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.api.original.OnFetchDemandResult;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.rendering.bidding.data.bid.BidResponse;
import org.prebid.mobile.rendering.bidding.listeners.BidRequesterListener;
import org.prebid.mobile.rendering.bidding.loader.BidLoader;
import org.prebid.mobile.rendering.sdk.PrebidContextHolder;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;

/**
 * Base ad unit for the original API.
 */
public abstract class AdUnit {

    private static final String TAG = "AdUnit";

    protected AdUnitConfiguration configuration = new AdUnitConfiguration();

    @Nullable
    protected BidLoader bidLoader;
    /**
     * Loaders of earlier fetches that were replaced while their bid request was in flight. They
     * no longer refresh, and {@link #destroy()} cancels them along with the current one.
     */
    private final List<BidLoader> replacedBidLoaders = new ArrayList<>();
    @Nullable
    protected Object adObject;
    @Nullable
    protected BidResponse bidResponse;

    protected final VisibilityMonitor visibilityMonitor = new VisibilityMonitor();
    protected WeakReference<View> adViewReference = new WeakReference<>(null);

    protected boolean allowNullableAdObject = false;
    protected boolean activateInterstitialPrebidImpressionTracker = false;

    public AdUnit(@NotNull String configId) {
        configuration.setConfigId(configId);
        configuration.setIsOriginalAdUnit(true);
    }

    AdUnit(@NonNull String configId, @NonNull EnumSet<AdFormat> adTypes) {
        this(configId);
        configuration.setAdFormats(adTypes);
    }


    /**
     * Auto refresh interval for banner ad.
     */
    public void setAutoRefreshInterval(
            @IntRange(from = AUTO_REFRESH_DELAY_MIN / 1000, to = AUTO_REFRESH_DELAY_MAX / 1000) int seconds
    ) {
        configuration.setAutoRefreshDelay(seconds);
    }

    /**
     * Resumes auto refresh interval after stopping.
     */
    public void resumeAutoRefresh() {
        LogUtil.verbose("Resuming auto refresh...");
        if (bidLoader != null) {
            bidLoader.resumeRefresh();
        }
    }

    /**
     * Stops auto refresh interval.
     */
    public void stopAutoRefresh() {
        LogUtil.verbose("Stopping auto refresh...");
        if (bidLoader != null) {
            bidLoader.stopRefresh();
        }
    }

    /**
     * Destroy ad unit and stop downloading. Every fetch demand in progress, including one of an
     * earlier call, is cancelled and its listener is not called.
     */
    public void destroy() {
        if (bidLoader != null) {
            bidLoader.destroy();
        }
        for (BidLoader replacedBidLoader : replacedBidLoaders) {
            replacedBidLoader.destroy();
        }
        replacedBidLoaders.clear();
        visibilityMonitor.stopTracking();
    }

    /**
     * Loads ad and applies keywords to the ad object.
     * <p>
     * The listener is called for every bid request, including auto refreshes, unless the ad unit
     * is destroyed first. If the SDK has not finished initializing, it is called right away with
     * {@link ResultCode#SDK_NOT_INITIALIZED}. If the request does not finish within its connect
     * and read timeouts plus one second, it is cancelled and the listener gets
     * {@link ResultCode#TIMEOUT}.
     * <p>
     * Calling this method again stops the auto refresh of the earlier call. A request of the
     * earlier call that is still in flight completes, with the keywords applied to its own ad
     * object, and no refresh follows it.
     *
     * @param adObject AdMob's ({@code AdManagerAdRequest} or {@code AdManagerAdRequest.Builder})
     *                 or AppLovin's ({@code MaxNativeAdLoader}) ad object
     * @param listener callback when operation is completed (success or fail)
     */
    public void fetchDemand(Object adObject, @NonNull OnCompleteListener listener) {
        LogUtil.debug(TAG, "Fetch demand called");
        // The previous fetch's response doesn't describe this one: a validation failure below
        // must not report its bid.
        bidResponse = null;
        if (TextUtils.isEmpty(PrebidMobile.getPrebidServerAccountId())) {
            LogUtil.error("Empty account id.");
            listener.onComplete(ResultCode.INVALID_ACCOUNT_ID);
            return;
        }
        if (TextUtils.isEmpty(configuration.getConfigId())) {
            LogUtil.error("Empty config id.");
            listener.onComplete(ResultCode.INVALID_CONFIG_ID);
            return;
        }
        if (PrebidMobile.getPrebidServerHost().equals(Host.CUSTOM)) {
            if (TextUtils.isEmpty(PrebidMobile.getPrebidServerHost().getHostUrl())) {
                LogUtil.error("Empty host url for custom Prebid Server host.");
                listener.onComplete(ResultCode.INVALID_HOST_URL);
                return;
            }
        }

        HashSet<AdSize> sizes = configuration.getSizes();
        for (AdSize size : sizes) {
            if (size.getWidth() < 0 || size.getHeight() < 0) {
                LogUtil.error("Invalid size: " + size);
                listener.onComplete(ResultCode.INVALID_SIZE);
                return;
            }
        }

        Context context = PrebidContextHolder.getContext();
        if (context != null) {
            ConnectivityManager conMgr = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (conMgr != null && context.checkCallingOrSelfPermission("android.permission.ACCESS_NETWORK_STATE") == PackageManager.PERMISSION_GRANTED) {
                NetworkInfo activeNetworkInfo = conMgr.getActiveNetworkInfo();
                if (activeNetworkInfo == null || !activeNetworkInfo.isConnected()) {
                    LogUtil.debug("No network connection available.");
                    listener.onComplete(ResultCode.NETWORK_ERROR);
                    return;
                }
            }
        } else {
            LogUtil.error("Invalid context");
            listener.onComplete(ResultCode.INVALID_CONTEXT);
            return;
        }

        if (Util.supportedAdObject(adObject) || allowNullableAdObject) {
            this.adObject = adObject;
            retireBidLoader();
            bidLoader = new BidLoader(
                    configuration,
                    createBidListener(listener)
            );

            if (configuration.getAutoRefreshDelay() > 0) {
                BidLoader.BidRefreshListener bidRefreshListener = () -> true;
                bidLoader.setBidRefreshListener(bidRefreshListener);
                LogUtil.verbose("Start fetching bids with auto refresh millis: " + configuration.getAutoRefreshDelay());
            } else {
                bidLoader.setBidRefreshListener(null);
                LogUtil.verbose("Start a single fetching.");
            }

            bidLoader.load();
        } else {
            this.adObject = null;
            listener.onComplete(ResultCode.INVALID_AD_OBJECT);
        }

    }

    /**
     * Only the latest fetch drives auto refresh. The loader of the previous fetch never refreshes
     * again, but if its bid request is still in flight it is kept, so the response reaches the
     * listener of its own fetch, unless {@link #destroy()} comes first.
     */
    private void retireBidLoader() {
        if (bidLoader != null) {
            bidLoader.stopRefresh();
            replacedBidLoaders.add(bidLoader);
            bidLoader = null;
        }
        Iterator<BidLoader> iterator = replacedBidLoaders.iterator();
        while (iterator.hasNext()) {
            BidLoader replacedBidLoader = iterator.next();
            if (!replacedBidLoader.isLoading()) {
                replacedBidLoader.destroy();
                iterator.remove();
            }
        }
    }

    /**
     * Loads ad and saves it to cache.
     *
     * @param listener callback when operation is completed (success or fail)
     */
    public void fetchDemand(OnFetchDemandResult listener) {
        if (listener == null) {
            LogUtil.error("Parameter OnFetchDemandResult in fetchDemand() must be not null.");
            return;
        }

        allowNullableAdObject = true;

        fetchDemand(null, resultCode -> {
            listener.onComplete(createBidInfo(resultCode));
        });
    }

    /**
     * Loads ad, applies keywords to the ad object, and calls listener with bid info data.
     * Like {@link #fetchDemand(Object, OnCompleteListener)}, but returns the full {@link BidInfo}
     * (including the price, currency, creative id and ad id of the attached bid) instead of only
     * the result code.
     *
     * @param adObject AdMob's ({@code AdManagerAdRequest} or {@code AdManagerAdRequest.Builder})
     *                 or AppLovin's ({@code MaxNativeAdLoader}) ad object
     * @param listener callback when operation is completed (success or fail)
     */
    public void fetchDemandBidInfo(Object adObject, OnFetchDemandResult listener) {
        // Not a fetchDemand overload: an implicitly typed lambda fits both OnCompleteListener and
        // OnFetchDemandResult, so existing fetchDemand(adObject, resultCode -> ...) calls would no
        // longer compile.
        if (listener == null) {
            LogUtil.error("Parameter OnFetchDemandResult in fetchDemandBidInfo() must be not null.");
            return;
        }

        fetchDemand(adObject, resultCode -> {
            listener.onComplete(createBidInfo(resultCode));
        });
    }

    /**
     * Applies the native visibility tracker for tracking `burl` url.
     *
     * @param adView the ad view object (f.e. {@code AdManagerAdView})
     */
    public void activatePrebidImpressionTracker(View adView) {
        adViewReference = new WeakReference<>(adView);
    }

    public String getPbAdSlot() {
        return configuration.getPbAdSlot();
    }

    public void setPbAdSlot(String pbAdSlot) {
        configuration.setPbAdSlot(pbAdSlot);
    }

    @Nullable
    public String getGpid() {
        return configuration.getGpid();
    }

    public void setGpid(@Nullable String gpid) {
        configuration.setGpid(gpid);
    }

    @Nullable
    public String getImpOrtbConfig() {
        return configuration.getImpOrtbConfig();
    }

    /**
     * Sets imp level OpenRTB config JSON string that will be merged with the original imp object in the bid request.
     * Expected format: {@code "{"new_field": "value"}"}.
     * @param ortbConfig JSON config string.
     */
    public void setImpOrtbConfig(@Nullable String ortbConfig) {
        configuration.setImpOrtbConfig(ortbConfig);
    }

    @Nullable
    public String getGlobalOrtbConfig() {
        return configuration.getGlobalOrtbConfig();
    }

    /**
     * Sets the global OpenRTB configuration string for the ad unit. It takes precedence over `TargetingParams.setGlobalOrtbConfig`.
     * Expected format: {@code "{"new_field": "value"}"}.
     * @param ortbConfig The global OpenRTB JSON configuration string to set. Can be `null` to clear the configuration.
     */
    public void setGlobalOrtbConfig(@Nullable String ortbConfig) {
        configuration.setGlobalOrtbConfig(ortbConfig);
    }

    /**
     * Builds the {@link BidInfo} reported for the last fetch.
     */
    @NonNull
    protected BidInfo createBidInfo(@NonNull ResultCode resultCode) {
        return BidInfo.create(resultCode, bidResponse, configuration);
    }

    /**
     * Creates the bid listener of one fetch, after {@link #adObject} is set for it. Implementations
     * read the ad object here, not in the callbacks: the response of an earlier fetch can arrive
     * after a newer fetch has replaced the field, and must not change the newer ad object.
     */
    protected BidRequesterListener createBidListener(OnCompleteListener originalListener) {
        Object adObject = this.adObject;
        return new BidRequesterListener() {
            @Override
            public void onFetchCompleted(BidResponse response) {
                bidResponse = response;

                HashMap<String, String> keywords = response.getTargeting();
                LogUtil.debug(TAG, "Bid response received successfully: " + keywords);

                Util.apply(keywords, adObject);
                originalListener.onComplete(ResultCode.SUCCESS);

                registerVisibilityTrackerIfNeeded(bidResponse);
            }

            @Override
            public void onError(AdException exception) {
                LogUtil.error(TAG, "Bid response error: " + exception);
                bidResponse = null;

                Util.apply(null, adObject);
                originalListener.onComplete(convertToResultCode(exception));
            }
        };
    }

    protected ResultCode convertToResultCode(AdException renderingException) {
        FetchDemandResult fetchDemandResult = FetchDemandResult.parseErrorMessage(renderingException.getMessage());
        LogUtil.error("Prebid", "Can't download bids: " + fetchDemandResult);
        return fetchDemandResult.toResultCode();
    }


    @VisibleForTesting
    public AdUnitConfiguration getConfiguration() {
        return configuration;
    }

    private void registerVisibilityTrackerIfNeeded(BidResponse response) {
        if (response == null || response.getWinningBid() == null || response.getWinningBid().getBurl() == null) {
            return;
        }
        if (response.isVideo()) {
            LogUtil.debug(TAG, "VisibilityTracker ignored due to the video ad");
            return;
        }

        String burl = response.getWinningBid().getBurl();

        String cacheId = response.getTargeting().get("hb_cache_id");
        if (cacheId == null) {
            LogUtil.warning(TAG, "Can't register visibility tracker. There is no hb_cache_id keyword.");
            return;
        }

        boolean isBannerTracker = !(this instanceof InterstitialAdUnit);
        if (isBannerTracker) {
            bannerVisibilityTracker(burl, cacheId);
        } else if (activateInterstitialPrebidImpressionTracker) {
            interstitialVisibilityTracker(burl, cacheId);
        }
    }

    private void bannerVisibilityTracker(String burl, String cacheId) {
        View adViewContainer = adViewReference != null ? adViewReference.get() : null;
        if (adViewContainer == null) {
            return;
        }

        visibilityMonitor.trackView(adViewContainer, burl, cacheId);
    }

    private void interstitialVisibilityTracker(String burl, String cacheId) {
        visibilityMonitor.trackInterstitial(burl, cacheId);
    }

}

