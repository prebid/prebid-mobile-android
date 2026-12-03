package org.prebid.mobile.rendering.bidding.display;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.prebid.mobile.LogUtil;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.api.rendering.PrebidDestroyable;
import org.prebid.mobile.api.rendering.PrebidDisplayView;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.rendering.bidding.data.bid.BidResponse;
import org.prebid.mobile.rendering.bidding.listeners.DisplayVideoListener;
import org.prebid.mobile.rendering.bidding.listeners.DisplayViewListener;
import org.prebid.mobile.rendering.networking.WinNotifier;

/**
 * Mediation banner container that lets adapters render through the preferred plugin renderer.
 * <p>
 * Renders from a copy of the ad unit's configuration carried by the bid response, with the
 * server side passthrough applied on top, so the publisher's settings reach the renderer.
 */
public class MediationBannerView extends FrameLayout implements PrebidDestroyable {

    private static final String TAG = MediationBannerView.class.getSimpleName();

    @Nullable
    private View adView;
    @Nullable
    private AdUnitConfiguration adUnitConfiguration;
    @Nullable
    private DisplayViewListener displayViewListener;
    @Nullable
    private DisplayVideoListener displayVideoListener;

    /**
     * @param adUnitConfiguration used only when {@code bidResponse} carries no ad unit
     *                            configuration. A response from a {@code MediationBannerAdUnit}
     *                            always does, and the view renders from a copy of that one.
     */
    public MediationBannerView(
            @NonNull Context context,
            @NonNull DisplayViewListener displayViewListener,
            @NonNull AdUnitConfiguration adUnitConfiguration,
            @NonNull BidResponse bidResponse
    ) {
        this(context, displayViewListener, null, adUnitConfiguration, bidResponse);
    }

    /**
     * @param adUnitConfiguration used only when {@code bidResponse} carries no ad unit
     *                            configuration. A response from a {@code MediationBannerAdUnit}
     *                            always does, and the view renders from a copy of that one.
     */
    public MediationBannerView(
            @NonNull Context context,
            @NonNull DisplayViewListener displayViewListener,
            @Nullable DisplayVideoListener displayVideoListener,
            @NonNull AdUnitConfiguration adUnitConfiguration,
            @NonNull BidResponse bidResponse
    ) {
        super(context);

        this.adUnitConfiguration = PluginRendererFactory.mediationRenderingConfiguration(bidResponse, adUnitConfiguration);
        this.displayViewListener = displayViewListener;
        this.displayVideoListener = displayVideoListener;

        createBannerAdView(context, bidResponse);
    }

    private void createBannerAdView(
            @NonNull Context context,
            @NonNull BidResponse bidResponse
    ) {
        if (adUnitConfiguration != null
                && PluginRendererFactory.preferredRendererSendsWinNotice(bidResponse, adUnitConfiguration)) {
            addBannerAdView(context, bidResponse);
            return;
        }

        WinNotifier winNotifier = new WinNotifier();
        winNotifier.notifyWin(bidResponse, () -> addBannerAdView(context, bidResponse));
    }

    private void addBannerAdView(
            @NonNull Context context,
            @NonNull BidResponse bidResponse
    ) {
        if (adUnitConfiguration == null || displayViewListener == null) {
            return;
        }

        adView = PluginRendererFactory.createBannerAdView(
                context,
                displayViewListener,
                displayVideoListener,
                adUnitConfiguration,
                bidResponse
        );

        if (adView == null) {
            displayViewListener.onAdFailed(new AdException(
                    AdException.INTERNAL_ERROR,
                    "Renderer returned null banner view"
            ));
            return;
        }

        addView(adView);
    }

    /**
     * True while the rendered creative is a video that is currently playing. A creative that does
     * not report playback, such as an HTML creative or a third party plugin renderer, reports false.
     */
    public boolean isVideoPlaying() {
        return adView instanceof PrebidDisplayView && ((PrebidDisplayView) adView).isVideoPlaying();
    }

    @Override
    public void destroy() {
        LogUtil.debug(TAG, "Destroying mediation banner view");
        if (adView instanceof PrebidDestroyable) {
            ((PrebidDestroyable) adView).destroy();
        }
        removeAllViews();
        adView = null;
        adUnitConfiguration = null;
        displayViewListener = null;
        displayVideoListener = null;
    }
}
