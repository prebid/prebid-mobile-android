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

package org.prebid.mobile.api.rendering;

import android.content.Context;
import android.content.res.TypedArray;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.Pair;
import android.view.View;
import android.widget.FrameLayout;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import org.prebid.mobile.AdSize;
import org.prebid.mobile.LogUtil;
import org.prebid.mobile.PrebidMobile;
import org.prebid.mobile.VideoParameters;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.data.AdUnitFormat;
import org.prebid.mobile.api.data.VideoPlacementType;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.api.rendering.listeners.BannerVideoListener;
import org.prebid.mobile.api.rendering.listeners.BannerViewListener;
import org.prebid.mobile.api.rendering.pluginrenderer.PluginEventListener;
import org.prebid.mobile.api.rendering.pluginrenderer.PrebidMobilePluginRegister;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.core.R;
import org.prebid.mobile.rendering.bidding.data.bid.Bid;
import org.prebid.mobile.rendering.bidding.data.bid.BidResponse;
import org.prebid.mobile.rendering.bidding.interfaces.BannerEventHandler;
import org.prebid.mobile.rendering.bidding.interfaces.StandaloneBannerEventHandler;
import org.prebid.mobile.rendering.bidding.listeners.BannerEventListener;
import org.prebid.mobile.rendering.bidding.listeners.BidRequesterListener;
import org.prebid.mobile.rendering.bidding.listeners.DisplayVideoListener;
import org.prebid.mobile.rendering.bidding.listeners.DisplayViewListener;
import org.prebid.mobile.rendering.bidding.loader.BidLoader;
import org.prebid.mobile.rendering.models.AdPosition;
import org.prebid.mobile.rendering.models.PlacementType;
import org.prebid.mobile.rendering.models.internal.VisibilityTrackerOption;
import org.prebid.mobile.rendering.models.ntv.NativeEventTracker;
import org.prebid.mobile.rendering.utils.broadcast.ScreenStateReceiver;
import org.prebid.mobile.rendering.utils.helpers.RenderingExceptionParser;
import org.prebid.mobile.rendering.utils.helpers.VisibilityChecker;
import org.prebid.mobile.rendering.views.webview.mraid.Views;

import java.util.EnumSet;
import java.util.Set;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;

/**
 * Ad view for banner ad with rendering API.
 */
public class BannerView extends FrameLayout {

    private final static String TAG = BannerView.class.getSimpleName();

    /**
     * Reported by {@link #getCreativeSize()} when a creative is displayed but its size is unknown.
     */
    private static final AdSize UNKNOWN_CREATIVE_SIZE = new AdSize(0, 0);

    private final AdUnitConfiguration adUnitConfig = new AdUnitConfiguration();
    private BannerEventHandler eventHandler;

    private String configId;

    private DisplayView displayView;
    private BidLoader bidLoader;
    private BidResponse bidResponse;
    private AdException prebidException;
    private final Handler expirationHandler = new Handler(Looper.getMainLooper());
    private Runnable expirationRunnable;
    private long bidExpirationUptimeMillis;
    private boolean isBidAdLoaded;
    private boolean expired;
    private boolean isRefreshStopped;
    // Size of the creative currently displayed, null when nothing is displayed. See getCreativeSize().
    @Nullable
    private AdSize creativeSize;
    // Size of the Prebid creative that is still loading, applied once it loads.
    @Nullable
    private AdSize pendingCreativeSize;

    private final ScreenStateReceiver screenStateReceiver = new ScreenStateReceiver();

    @Nullable
    private BannerViewListener bannerViewListener;
    @Nullable
    private BannerVideoListener bannerVideoListener;

    private int refreshIntervalSec = 0;

    private boolean isPrimaryAdServerRequestInProgress;
    private boolean adFailed;

    private String nativeStylesCreative = null;

    /**
     * True once the publisher configured the formats through {@link #setAdUnitFormats(EnumSet)}.
     * Such an explicit choice takes precedence over the format implied by
     * {@link #setVideoPlacementType(VideoPlacementType)}.
     */
    private boolean adUnitFormatsConfigured;

    //region ==================== Listener implementation
    private final DisplayViewListener displayViewListener = new DisplayViewListener() {
        @Override
        public void onAdLoaded() {
            // Publish the new creative's size before the host is told it loaded.
            if (pendingCreativeSize != null) {
                creativeSize = pendingCreativeSize;
                pendingCreativeSize = null;
            }
            isBidAdLoaded = true;
            if (bannerViewListener != null) {
                bannerViewListener.onAdLoaded(BannerView.this);
            }
            // The bid may have expired while the creative was loading.
            expireAdIfNeeded();
        }

        @Override
        public void onAdDisplayed() {
            // Once the impression is tracked, the bid can no longer expire.
            cancelExpiration();
            if (bannerViewListener != null) {
                bannerViewListener.onAdDisplayed(BannerView.this);
                eventHandler.trackImpression();
            }
        }

        @Override
        public void onAdFailed(AdException exception) {
            // The Prebid creative failed to render, so nothing is displayed.
            clearCreativeSize();
            if (bannerViewListener != null) {
                bannerViewListener.onAdFailed(BannerView.this, exception);
            }
        }

        @Override
        public void onAdClicked() {
            if (bannerViewListener != null) {
                bannerViewListener.onAdClicked(BannerView.this);
            }
        }

        @Override
        public void onAdClosed() {
            if (bannerViewListener != null) {
                bannerViewListener.onAdClosed(BannerView.this);
            }
        }
    };

    private final DisplayVideoListener displayVideoListener = new DisplayVideoListener() {
        @Override
        public void onVideoCompleted() {
            if (bannerVideoListener != null) {
                bannerVideoListener.onVideoCompleted(BannerView.this);
            }
        }

        @Override
        public void onVideoPaused() {
            if (bannerVideoListener != null) {
                bannerVideoListener.onVideoPaused(BannerView.this);
            }
        }

        @Override
        public void onVideoResumed() {
            if (bannerVideoListener != null) {
                bannerVideoListener.onVideoResumed(BannerView.this);
            }
        }

        @Override
        public void onVideoUnMuted() {
            if (bannerVideoListener != null) {
                bannerVideoListener.onVideoUnMuted(BannerView.this);
            }
        }

        @Override
        public void onVideoMuted() {
            if (bannerVideoListener != null) {
                bannerVideoListener.onVideoMuted(BannerView.this);
            }
        }
    };

    @Nullable
    private BidRequesterListener bidRequesterListener = new BidRequesterListener() {
        @Override
        public void onFetchCompleted(BidResponse response) {
            bidResponse = response;
            prebidException = null;
            // bid.exp counts from the auction, so the countdown starts as soon as the bid arrives.
            scheduleExpirationIfNeeded();

            isPrimaryAdServerRequestInProgress = true;
            eventHandler.requestAdWithBid(getWinnerBid());
        }

        @Override
        public void onError(AdException exception) {
            bidResponse = null;
            prebidException = exception;

            eventHandler.requestAdWithBid(null);
        }
    };

    private final BannerEventListener bannerEventListener = new BannerEventListener() {
        @Override
        public void onPrebidSdkWin() {
            markPrimaryAdRequestFinished();

            AdException parsedException = RenderingExceptionParser.getPrebidException(bidResponse, prebidException);
            if (parsedException != null) {
                notifyErrorListener(parsedException);
                return;
            }

            displayPrebidView();
        }

        @Override
        public void onAdServerWin(View view, @Nullable AdSize adSize) {
            markPrimaryAdRequestFinished();

            // Report the ad server's creative, never the Prebid bid that lost to it.
            pendingCreativeSize = null;
            creativeSize = view != null ? toCreativeSize(adSize) : null;

            notifyAdLoadedListener();
            displayAdServerView(view);
        }

        /**
         * Called only when third-party SDK (GAM) failed to load ad.
         */
        @Override
        public void onAdFailed(AdException gamException) {
            markPrimaryAdRequestFinished();

            boolean prebidAlsoWithoutAd = RenderingExceptionParser.isBidInvalid(bidResponse);
            if (prebidAlsoWithoutAd) {
                AdException parsedException = RenderingExceptionParser.getPrebidException(bidResponse, prebidException);
                String prebidStatus = parsedException != null ? parsedException.getMessage() : "Unknown";
                notifyErrorListener(new AdException(AdException.NO_BIDS, "GAM status: \"" + gamException.getMessage() + "\". Prebid status: \"" + prebidStatus + "\""));
                return;
            }

            onPrebidSdkWin();
        }

        @Override
        public void onAdClicked() {
            if (bannerViewListener != null) {
                bannerViewListener.onAdClicked(BannerView.this);
            }
        }

        @Override
        public void onAdClosed() {
            if (bannerViewListener != null) {
                bannerViewListener.onAdClosed(BannerView.this);
            }
        }
    };
    //endregion ==================== Listener implementation

    /**
     * Instantiates an BannerView with the ad details as an attribute.
     *
     * @param attrs includes:
     *              <p>
     *              adUnitID
     *              refreshIntervalInSec
     */
    public BannerView(
        @NonNull
            Context context,
        @Nullable
            AttributeSet attrs
    ) {
        super(context, attrs);

        eventHandler = new StandaloneBannerEventHandler();
        reflectAttrs(attrs);
        init();
    }

    /**
     * Instantiates an BannerView for the given configId and adSize.
     */
    public BannerView(
        Context context,
        String configId,
        AdSize size
    ) {
        super(context);
        eventHandler = new StandaloneBannerEventHandler();
        this.configId = configId;
        adUnitConfig.addSize(size);

        init();
    }

    /**
     * Instantiates an BannerView for GAM prebid integration.
     */
    public BannerView(
        Context context,
        String configId,
        @NonNull
            BannerEventHandler eventHandler
    ) {
        super(context);
        this.eventHandler = eventHandler;
        this.configId = configId;

        init();
    }

    /**
     * Executes ad loading if no request is running.
     */
    public void loadAd() {
        if (bidLoader == null) {
            LogUtil.error(TAG, "loadAd: Failed. BidLoader is not initialized.");
            return;
        }

        if (isPrimaryAdServerRequestInProgress) {
            LogUtil.debug(TAG, "loadAd: Skipped. Loading is in progress.");
            // This load armed the refresh timer when its bids arrived, and the stop cancelled it.
            // Nothing else arms it again before the next load.
            if (isRefreshStopped) {
                isRefreshStopped = false;
                bidLoader.resumeRefresh();
            }
            return;
        }

        // A successful load re-arms the BidLoader refresh timer.
        isRefreshStopped = false;
        bidLoader.load();
    }

    /**
     * Cancels BidLoader refresh timer.
     */
    public void stopRefresh() {
        isRefreshStopped = true;
        if (bidLoader != null) {
            bidLoader.stopRefresh();
        }
    }

    /**
     * Cleans up resources when destroyed.
     */
    public void destroy() {
        if (eventHandler != null) {
            eventHandler.destroy();
        }
        if (bidLoader != null) {
            bidLoader.destroy();
        }
        if (displayView != null) {
            displayView.destroy();
        }
        cancelExpiration();
        clearCreativeSize();
        bidRequesterListener = null;

        PrebidMobilePluginRegister.getInstance().unregisterEventListener(adUnitConfig.getFingerprint());

        screenStateReceiver.unregister();
    }

    //region ==================== getters and setters
    public void setAutoRefreshDelay(int seconds) {
        if (!adUnitConfig.isAdType(AdFormat.BANNER)) {
            LogUtil.info(TAG, "Autorefresh is available only for Banner ad type");
            return;
        }
        if (seconds < 0) {
            LogUtil.error(TAG, "setRefreshIntervalInSec: Failed. Refresh interval must be >= 0");
            return;
        }
        adUnitConfig.setAutoRefreshDelay(seconds);
    }

    public int getAutoRefreshDelayInMs() {
        return adUnitConfig.getAutoRefreshDelay();
    }

    public void addAdditionalSizes(AdSize... sizes) {
        adUnitConfig.addSizes(sizes);
    }

    public Set<AdSize> getAdditionalSizes() {
        return adUnitConfig.getSizes();
    }

    public void setBannerListener(BannerViewListener bannerListener) {
        bannerViewListener = bannerListener;
    }

    public void setBannerVideoListener(BannerVideoListener bannerVideoListener) {
        this.bannerVideoListener = bannerVideoListener;
    }

    public void setPluginEventListener(PluginEventListener pluginEventListener) {
        PrebidMobilePluginRegister.getInstance().registerEventListener(pluginEventListener, adUnitConfig.getFingerprint());
    }

    /**
     * Sets the video placement type and, unless the formats were explicitly configured through
     * {@link #setAdUnitFormats(EnumSet)}, switches the ad unit to a video only request.
     */
    public void setVideoPlacementType(VideoPlacementType videoPlacement) {
        if (!adUnitFormatsConfigured) {
            adUnitConfig.setAdFormat(AdFormat.VAST);
        }

        final PlacementType placementType = VideoPlacementType.mapToPlacementType(videoPlacement);
        adUnitConfig.setPlacementType(placementType);
    }

    @Nullable
    public VideoPlacementType getVideoPlacementType() {
        return VideoPlacementType.mapToVideoPlacementType(adUnitConfig.getPlacementTypeValue());
    }

    /**
     * Sets the ad unit formats requested on a single impression.
     * <p>
     * Defaults to {@link AdUnitFormat#BANNER}. Pass {@link AdUnitFormat#VIDEO} for an outstream
     * video banner, or both values to let display and video demand compete on the same impression.
     * <p>
     * A null or empty set is ignored and the current value is kept.
     * <p>
     * Auto refresh is deferred while a video creative is playing and resumes once playback
     * finishes, so a video is never torn down mid playback.
     */
    public void setAdUnitFormats(@Nullable EnumSet<AdUnitFormat> adUnitFormats) {
        if (adUnitFormats == null || adUnitFormats.isEmpty()) {
            LogUtil.warning(TAG, "Ad unit formats must contain at least one item. The current value is kept.");
            return;
        }

        adUnitConfig.setAdUnitFormats(adUnitFormats, false);
        adUnitFormatsConfigured = true;
    }

    @NonNull
    public EnumSet<AdUnitFormat> getAdUnitFormats() {
        return adUnitConfig.getAdUnitFormats();
    }

    /**
     * Sets the {@link VideoParameters} for the video imp of this {@link BannerView}. Applies
     * whenever the ad unit requests video: a video-only {@code BannerView}
     * ({@code setAdUnitFormats(EnumSet.of(VIDEO))} or {@link #setVideoPlacementType}) or a
     * multiformat one (see {@link #setAdUnitFormats(EnumSet)}).
     * <p>
     * The fields you set override the SDK video defaults; the fields you leave unset keep them.
     *
     * @param videoParameters the video parameters to apply to the request, or null to use only
     *                        the SDK defaults
     */
    public void setVideoParameters(@Nullable VideoParameters videoParameters) {
        adUnitConfig.setVideoParameters(videoParameters);
    }

    /**
     * @return the {@link VideoParameters} set with {@link #setVideoParameters(VideoParameters)},
     * or null if none were set
     */
    @Nullable
    public VideoParameters getVideoParameters() {
        return adUnitConfig.getVideoParameters();
    }

    /**
     * Sets BannerEventHandler for GAM prebid integration
     *
     * @param eventHandler instance of GamBannerEventHandler
     */
    public void setEventHandler(BannerEventHandler eventHandler) {
        this.eventHandler = eventHandler;
    }

    public void setAdPosition(AdPosition adPosition) {
        adUnitConfig.setAdPosition(adPosition);
    }

    public AdPosition getAdPosition() {
        return adUnitConfig.getAdPosition();
    }

    public void setPbAdSlot(String adSlot) {
        adUnitConfig.setPbAdSlot(adSlot);
    }

    @Nullable
    public String getPbAdSlot() {
        return adUnitConfig.getPbAdSlot();
    }

    /**
     * Sets whether an outstream video creative starts muted. Defaults to false.
     * <p>
     * Read when each video creative is loaded, so the value also applies to auto refreshed ads.
     * The user can still unmute the creative on screen; that does not change this setting.
     * A server side {@code ismuted} in the bid response ({@code ext.prebid.passthrough[].adconfiguration})
     * overrides this value, as it does for interstitials. Has no effect on HTML banners.
     */
    public void setIsMuted(boolean isMuted) {
        adUnitConfig.setIsMuted(isMuted);
    }

    /**
     * Sets whether an outstream video creative shows a mute/unmute button. Defaults to true.
     * <p>
     * Read when each video creative is loaded, so the value also applies to auto refreshed ads.
     * Has no effect on HTML banners.
     */
    public void setIsSoundButtonVisible(boolean isSoundButtonVisible) {
        adUnitConfig.setIsSoundButtonVisible(isSoundButtonVisible);
    }

    //endregion ==================== getters and setters

    private void reflectAttrs(AttributeSet attrs) {
        if (attrs == null) {
            LogUtil.debug(TAG, "reflectAttrs. No attributes provided.");
            return;
        }
        TypedArray typedArray = getContext()
            .getTheme()
            .obtainStyledAttributes(attrs, R.styleable.BannerView, 0, 0);
        try {
            configId = typedArray.getString(R.styleable.BannerView_configId);
            refreshIntervalSec = typedArray.getInt(R.styleable.BannerView_refreshIntervalSec, 0);
            int width = typedArray.getInt(R.styleable.BannerView_adWidth, -1);
            int height = typedArray.getInt(R.styleable.BannerView_adHeight, -1);
            if (width >= 0 && height >= 0) {
                adUnitConfig.addSize(new AdSize(width, height));
            }
        } finally {
            typedArray.recycle();
        }
    }

    private void init() {
        initPrebidRenderingSdk();
        initAdConfiguration();
        initBidLoader();
        screenStateReceiver.register(getContext());
    }

    private void initPrebidRenderingSdk() {
        String hostUrl = PrebidMobile.getPrebidServerHost().getHostUrl();
        if (!hostUrl.isEmpty()) {
            PrebidMobile.initializeSdk(getContext(), hostUrl, null);
        }
    }

    private void initBidLoader() {
        bidLoader = new BidLoader(adUnitConfig, bidRequesterListener);
        final VisibilityTrackerOption visibilityTrackerOption = new VisibilityTrackerOption(NativeEventTracker.EventType.IMPRESSION);
        final VisibilityChecker visibilityChecker = new VisibilityChecker(visibilityTrackerOption);

        bidLoader.setBidRefreshListener(() -> {
            if (adFailed) {
                adFailed = false;
                return true;
            }

            // A video creative must not be torn down mid playback. The tick is skipped and the
            // timer rescheduled, so refreshing resumes once playback finishes.
            if (isVideoPlaying()) {
                return false;
            }

            final boolean isWindowVisibleToUser = screenStateReceiver.isScreenOn();
            return visibilityChecker.isVisibleForRefresh(this) && isWindowVisibleToUser;
        });
    }

    private void initAdConfiguration() {
        adUnitConfig.setConfigId(configId);
        adUnitConfig.setAutoRefreshDelay(refreshIntervalSec);
        eventHandler.setBannerEventListener(bannerEventListener);
        adUnitConfig.setAdFormat(AdFormat.BANNER);
        adUnitConfig.addSizes(eventHandler.getAdSizeArray());
    }

    private void displayPrebidView() {
        if (indexOfChild(displayView) != -1) {
            displayView.destroy();
            displayView = null;
        }

        removeAllViews();

        // The previous creative is gone. The new one's size is published when it loads.
        final Bid winnerBid = getWinnerBid();
        creativeSize = null;
        pendingCreativeSize = winnerBid != null
                ? toCreativeSize(new AdSize(winnerBid.getWidth(), winnerBid.getHeight()))
                : UNKNOWN_CREATIVE_SIZE;

        displayView = new DisplayView(getContext(), displayViewListener, displayVideoListener, adUnitConfig, bidResponse);
        if (PrebidMobilePluginRegister.PREBID_MOBILE_RENDERER_NAME.equals(bidResponse.getPreferredPluginRendererName())) {
            final Pair<Integer, Integer> sizePair = bidResponse.getWinningBidWidthHeightPairDips(getContext());
            addView(displayView, sizePair.first, sizePair.second);
        } else {
            addView(displayView, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        }
    }

    private void displayAdServerView(View view) {
        // The ad server's own creative is not the Prebid bid, so it never expires.
        resetExpiration();
        // Destroy the previous Prebid creative so a detached creative cannot keep sending
        // callbacks, such as a late failure, after it left the screen.
        if (displayView != null) {
            displayView.destroy();
            displayView = null;
        }
        removeAllViews();

        if (view == null) {
            notifyErrorListener(new AdException(
                    AdException.INTERNAL_ERROR,
                    "Failed to displayAdServerView. Provided view is null"
            ));
            return;
        }

        Views.removeFromParent(view);
        addView(view);

        if (bannerViewListener != null) {
            bannerViewListener.onAdDisplayed(BannerView.this);
        }
    }

    /**
     * True while a Prebid video creative deployed by this view is playing.
     */
    @VisibleForTesting
    boolean isVideoPlaying() {
        return displayView != null && displayView.isVideoPlaying();
    }

    private void markPrimaryAdRequestFinished() {
        isPrimaryAdServerRequestInProgress = false;
    }

    private void notifyAdLoadedListener() {
        if (bannerViewListener != null) {
            bannerViewListener.onAdLoaded(BannerView.this);
        }
    }

    private void notifyErrorListener(AdException exception) {
        adFailed = true;
        LogUtil.debug(TAG, "Ad failed listener: " + exception);
        if (bannerViewListener != null) {
            bannerViewListener.onAdFailed(BannerView.this, exception);
        }
    }

    private void scheduleExpirationIfNeeded() {
        // The new bid replaces the previous ad, so a bid without exp must not inherit its timer.
        resetExpiration();

        Integer expirationTimeSeconds = bidResponse != null ? bidResponse.getExpirationTimeSeconds() : null;
        // BidResponse normalizes absent, zero, and negative exp values to null.
        if (expirationTimeSeconds == null) {
            return;
        }

        bidExpirationUptimeMillis = SystemClock.uptimeMillis() + expirationTimeSeconds * 1000L;
        expirationRunnable = this::expireAdIfNeeded;
        expirationHandler.postAtTime(expirationRunnable, bidExpirationUptimeMillis);
    }

    private void cancelExpiration() {
        if (expirationRunnable != null) {
            expirationHandler.removeCallbacks(expirationRunnable);
            expirationRunnable = null;
        }
        bidExpirationUptimeMillis = 0;
    }

    private void resetExpiration() {
        cancelExpiration();
        isBidAdLoaded = false;
        expired = false;
    }

    private boolean hasBidExpired() {
        return bidExpirationUptimeMillis > 0 && SystemClock.uptimeMillis() >= bidExpirationUptimeMillis;
    }

    private void expireAdIfNeeded() {
        // Only the current bid's loaded Prebid ad can expire. While its creative loads,
        // onAdLoaded() re-checks, so onAdExpired never precedes onAdLoaded.
        if (expired || !isBidAdLoaded || !hasBidExpired()) {
            return;
        }

        expired = true;
        // A non-refreshable banner keeps showing the expired creative; the app is only notified.
        boolean isRefreshable = adUnitConfig.getAutoRefreshDelay() > 0 && !isRefreshStopped;
        if (isRefreshable) {
            if (displayView != null) {
                displayView.destroy();
                displayView = null;
            }
            removeAllViews();
            clearCreativeSize();
        }

        if (bannerViewListener != null) {
            bannerViewListener.onAdExpired(BannerView.this);
        }

        if (isRefreshable) {
            loadAd();
        }
    }

    public BidResponse getBidResponse() {
        return bidResponse;
    }

    @Nullable
    final Bid getWinnerBid() {
        return bidResponse != null ? bidResponse.getWinningBid() : null;
    }

    /**
     * Size, in dp, of the creative currently displayed by this view, or null when nothing is
     * displayed. Read it in {@link BannerViewListener#onAdLoaded(BannerView)} to learn which of
     * several requested sizes won, e.g. 300x250 or 320x50.
     * <p>
     * The value always describes the creative on screen. It is published right before
     * {@code onAdLoaded} is called, so a refresh that is still waiting for bids or for the ad server
     * keeps reporting the previous creative. Once a new Prebid creative starts loading, the previous
     * one is removed and the value is null until the new one loads.
     * <ul>
     *     <li>Prebid win: the winning bid's {@code w} x {@code h}. This is the size the bid declares,
     *     not a measured one: the rendered creative is typically laid out to fill this view, not at
     *     the bid size, and MRAID {@code resize()} or {@code expand()} can change it after it
     *     loads.</li>
     *     <li>Ad server win: the size the ad server's event handler reports for its creative, e.g.
     *     the size GAM served.</li>
     *     <li>0 x 0 when a creative is displayed but its size is unknown: a bid without {@code w} or
     *     {@code h}, an ad server size with a non positive dimension such as GAM's fluid size, or an
     *     event handler that does not report a size. Do not size the slot from it in that case.</li>
     *     <li>null when nothing is displayed: before the first ad, while a new Prebid creative is
     *     loading, after a creative fails to render, after an expired ad is removed, and after
     *     {@link #destroy()}.</li>
     * </ul>
     */
    @Nullable
    public AdSize getCreativeSize() {
        return creativeSize;
    }

    /**
     * Maps a reported size to the one exposed by {@link #getCreativeSize()}: a missing size or one
     * with a non positive dimension becomes {@link #UNKNOWN_CREATIVE_SIZE}.
     */
    @NonNull
    private static AdSize toCreativeSize(@Nullable AdSize adSize) {
        if (adSize == null || adSize.getWidth() <= 0 || adSize.getHeight() <= 0) {
            return UNKNOWN_CREATIVE_SIZE;
        }
        return adSize;
    }

    private void clearCreativeSize() {
        creativeSize = null;
        pendingCreativeSize = null;
    }

    @Nullable
    public String getImpOrtbConfig() {
        return adUnitConfig.getImpOrtbConfig();
    }

    /**
     * Sets imp level OpenRTB config JSON string that will be merged with the original imp object in the bid request.
     * Expected format: {@code "{"new_field": "value"}"}.
     * @param ortbConfig JSON config string.
     */
    public void setImpOrtbConfig(@Nullable String ortbConfig) {
        adUnitConfig.setImpOrtbConfig(ortbConfig);
    }

    @Nullable
    public String getGlobalOrtbConfig() {
        return adUnitConfig.getGlobalOrtbConfig();
    }

    /**
     * Sets the global OpenRTB configuration string for the ad unit. It takes precedence over `Targeting.setGlobalOrtbConfig`.
     * Expected format: {@code "{"new_field": "value"}"}.
     * @param ortbConfig The global OpenRTB JSON configuration string to set. Can be `null` to clear the configuration.
     */
    public void setGlobalOrtbConfig(@Nullable String ortbConfig) {
        adUnitConfig.setGlobalOrtbConfig(ortbConfig);
    }

    //region ==================== HelperMethods for Unit Tests. Should be used only in tests
    @VisibleForTesting
    final void setBidResponse(BidResponse response) {
        bidResponse = response;
    }

    @VisibleForTesting
    final boolean isPrimaryAdServerRequestInProgress() {
        return isPrimaryAdServerRequestInProgress;
    }

    @VisibleForTesting
    final boolean isExpired() {
        return expired;
    }
    //endregion ==================== HelperMethods for Unit Tests
}
