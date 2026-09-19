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

package org.prebid.mobile.api.mediation;

import android.content.Context;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import org.prebid.mobile.AdSize;
import org.prebid.mobile.LogUtil;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.data.AdUnitFormat;
import org.prebid.mobile.api.mediation.listeners.OnFetchCompleteListener;
import org.prebid.mobile.api.original.OnFetchDemandResult;
import org.prebid.mobile.rendering.bidding.display.MediationBannerView;
import org.prebid.mobile.rendering.bidding.display.PrebidMediationDelegate;
import org.prebid.mobile.rendering.models.AdPosition;
import org.prebid.mobile.rendering.utils.broadcast.ScreenStateReceiver;
import org.prebid.mobile.rendering.views.webview.mraid.Views;

import java.util.EnumSet;

/**
 * Mediation banner ad unit for Rendering API with AdMob or AppLovin MAX.
 */
public class MediationBannerAdUnit extends MediationBaseAdUnit {

    private static final String TAG = MediationBannerAdUnit.class.getSimpleName();

    private final ScreenStateReceiver screenStateReceiver = new ScreenStateReceiver();

    private boolean adFailed;

    /**
     * Default constructor.
     *
     * @param context           {@link Context}
     * @param configId          config id
     * @param size              ad size
     * @param mediationDelegate mediation delegate ({@code AdMobBannerMediationUtils} or {@code MaxMediationBannerUtils}.
     */
    public MediationBannerAdUnit(
        Context context,
        String configId,
        AdSize size,
        PrebidMediationDelegate mediationDelegate
    ) {
        super(context, configId, size, mediationDelegate);
        screenStateReceiver.register(context);
    }

    @Override
    protected final void initAdConfig(
        String configId,
        AdSize adSize
    ) {
        adUnitConfig.addSize(adSize);
        adUnitConfig.setConfigId(configId);
        adUnitConfig.setAdFormat(AdFormat.BANNER);
    }

    /**
     * Destroy ad unit.
     */
    @Override
    public void destroy() {
        super.destroy();
        screenStateReceiver.unregister();
    }

    @Override
    protected void initBidLoader() {
        super.initBidLoader();

        bidLoader.setBidRefreshListener(() -> {
            if (adFailed) {
                adFailed = false;
                LogUtil.debug(TAG, "Ad failed, can perform refresh.");
                return true;
            }

            // A video creative must not be torn down mid playback. The tick is skipped and the
            // timer rescheduled, so refreshing resumes once playback finishes.
            if (isVideoPlaying()) {
                LogUtil.debug(TAG, "Video is playing, skipping the refresh.");
                return false;
            }

            boolean isViewVisible = mediationDelegate.canPerformRefresh();
            boolean canRefresh = screenStateReceiver.isScreenOn() && isViewVisible;
            LogUtil.debug(TAG, "Can perform refresh: " + canRefresh);
            return canRefresh;
        });
    }

    /**
     * True while a Prebid video creative rendered inside the mediated ad view is playing.
     * <p>
     * The adapters hand the {@link MediationBannerView} they render to the mediation SDK, which
     * embeds it in the ad view {@link PrebidMediationDelegate#getAdView()} returns. Reading the
     * state off that view on every refresh tick means the gate follows whatever is actually on
     * screen: it clears when the video finishes or when the mediation SDK replaces the creative,
     * and it reports false when another demand partner won, without the ad unit having to learn
     * the auction's outcome.
     */
    @VisibleForTesting
    boolean isVideoPlaying() {
        final View adView = mediationDelegate.getAdView();
        final MediationBannerView prebidView = Views.findFirstDescendantOfType(adView, MediationBannerView.class);
        return prebidView != null && prebidView.isVideoPlaying();
    }

    /**
     * Loads ad and applies mediation delegate.
     *
     * @param listener callback when operation is completed (success or fail)
     */
    @Override
    public final void fetchDemand(
            @NonNull OnFetchCompleteListener listener
    ) {
        super.fetchDemand(listener);
    }

    /**
     * Loads ad and applies mediation delegate. Like {@link #fetchDemand(OnFetchCompleteListener)},
     * but returns the full {@link org.prebid.mobile.api.data.BidInfo} (including the price,
     * currency, creative id and ad id of the winning bid) instead of only the result.
     * <p>
     * The result code is an {@link org.prebid.mobile.ResultCode}, not the
     * {@link org.prebid.mobile.api.data.FetchDemandResult} that {@code fetchDemand} reports
     * (for example, {@code PREBID_SERVER_ERROR} instead of {@code SERVER_ERROR}).
     * <p>
     * With auto refresh, the listener is called again on every refresh.
     *
     * @param listener callback when operation is completed (success or fail)
     */
    @Override
    public final void fetchDemandBidInfo(@NonNull OnFetchDemandResult listener) {
        super.fetchDemandBidInfo(listener);
    }

    public final void addAdditionalSizes(AdSize... sizes) {
        adUnitConfig.addSizes(sizes);
    }

    /**
     * Sets the ad unit formats requested on a single impression.
     * <p>
     * Defaults to {@link AdUnitFormat#BANNER}. Pass {@link AdUnitFormat#VIDEO} for an outstream
     * video banner, or both values to let display and video demand compete on the same impression.
     * <p>
     * A null or empty set is ignored and the current value is kept.
     * <p>
     * Auto refresh skips a tick while a Prebid video creative is playing inside the mediated ad
     * view, so a video is never torn down mid playback. That gate needs
     * {@link PrebidMediationDelegate#getAdView()}; a custom delegate that does not implement it
     * has to call {@link #stopRefresh()} and {@link #resumeRefresh()} around playback instead.
     */
    public void setAdUnitFormats(@Nullable EnumSet<AdUnitFormat> adUnitFormats) {
        if (adUnitFormats == null || adUnitFormats.isEmpty()) {
            LogUtil.warning(TAG, "Ad unit formats must contain at least one item. The current value is kept.");
            return;
        }

        adUnitConfig.setAdUnitFormats(adUnitFormats, false);
    }

    @NonNull
    public EnumSet<AdUnitFormat> getAdUnitFormats() {
        return adUnitConfig.getAdUnitFormats();
    }

    public final void setRefreshInterval(int seconds) {
        adUnitConfig.setAutoRefreshDelay(seconds);
    }

    public void setAdPosition(AdPosition adPosition) {
        adUnitConfig.setAdPosition(adPosition);
    }

    public AdPosition getAdPosition() {
        return adUnitConfig.getAdPosition();
    }

    /**
     * Sets whether an outstream video creative starts muted. Defaults to false.
     * <p>
     * Handed to the Prebid banner adapter with every winning bid, so the value also applies to
     * auto refreshed ads. The user can still unmute the creative on screen; that does not change
     * this setting. A server side {@code ismuted} in the bid response
     * ({@code ext.prebid.passthrough[].adconfiguration}) overrides this value, as it does for
     * interstitials. Has no effect on HTML banners or on ads the mediated SDK renders itself.
     */
    public void setIsMuted(boolean isMuted) {
        adUnitConfig.setIsMuted(isMuted);
    }

    /**
     * Sets whether an outstream video creative shows a mute/unmute button. Defaults to true.
     * <p>
     * Handed to the Prebid banner adapter with every winning bid, so the value also applies to
     * auto refreshed ads. Has no effect on HTML banners or on ads the mediated SDK renders itself.
     */
    public void setIsSoundButtonVisible(boolean isSoundButtonVisible) {
        adUnitConfig.setIsSoundButtonVisible(isSoundButtonVisible);
    }

    /**
     * Resumes auto refresh if it was stopped.
     */
    public void resumeRefresh() {
        if (bidLoader != null) {
            bidLoader.setupRefreshTimer();
        }
    }

    /**
     * Stops automatic refreshing. Use this for better performance when the view is off‑screen or covered by another view.
     * To start refreshing again, call {@link #resumeRefresh()}.
     */
    public void stopRefresh() {
        if (bidLoader != null) {
            bidLoader.cancelRefresh();
        }
    }

    public void onAdFailed() {
        adFailed = true;
    }

}
