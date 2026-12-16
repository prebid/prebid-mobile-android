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
import android.content.res.Configuration;
import android.util.Log;
import android.view.View;
import androidx.annotation.RestrictTo;
import androidx.core.view.ViewCompat;
import org.prebid.mobile.LogUtil;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.core.R;
import org.prebid.mobile.rendering.bidding.data.bid.BidResponse;
import org.prebid.mobile.rendering.bidding.interfaces.InterstitialViewListener;
import org.prebid.mobile.rendering.interstitial.ControlInsetsRefresher;
import org.prebid.mobile.rendering.interstitial.DialogEventListener;
import org.prebid.mobile.rendering.models.AdDetails;
import org.prebid.mobile.rendering.models.internal.InternalFriendlyObstruction;
import org.prebid.mobile.rendering.utils.constants.IntentActions;
import org.prebid.mobile.rendering.utils.helpers.InsetsUtils;
import org.prebid.mobile.rendering.video.VideoAdEvent;
import org.prebid.mobile.rendering.video.VideoCreativeView;
import org.prebid.mobile.rendering.views.AdViewManager;
import org.prebid.mobile.rendering.views.AdViewManagerListener;
import org.prebid.mobile.rendering.views.base.BaseAdView;
import org.prebid.mobile.rendering.views.interstitial.InterstitialVideo;

import java.util.Arrays;
import java.util.List;

/**
 * Internal view for {@link InterstitialAdUnit}.
 */
public class InterstitialView extends BaseAdView implements ControlInsetsRefresher {

    private static final String TAG = InterstitialView.class.getSimpleName();

    private InterstitialViewListener listener;
    protected InterstitialVideo interstitialVideo;

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        // Insets aren't guaranteed to be redelivered by the time this callback fires, so defer
        // to the next frame to give the window a chance to resolve them for the new configuration.
        post(this::refreshControlInsets);
    }

    /**
     * Re-applies cutout/navigation-bar insets to the interstitial controls (close, skip, sound,
     * countdown timer, learn-more button) on top of their original margins, so calling this
     * repeatedly (e.g. on every rotation) never accumulates margins.
     * <p>
     * Internal SDK use only: invoked automatically on configuration changes and when the
     * interstitial dialog is shown. Not part of the public API contract.
     */
    @Override
    @RestrictTo(RestrictTo.Scope.LIBRARY)
    public void refreshControlInsets() {
        List<View> views = Arrays.asList(
            findViewById(R.id.iv_close_interstitial),
            findViewById(R.id.iv_skip),
            findViewById(R.id.iv_sound_interstitial),
            findViewById(R.id.rl_count_down),
            findViewById(R.id.tv_learn_more)
        );

        for (View view : views) {
            InsetsUtils.addCutoutAndNavigationInsets(view);
        }
    }

    //region ========== Listener Area
    private final AdViewManagerListener onAdViewManagerListener = new AdViewManagerListener() {
        @Override
        public void adLoaded(final AdDetails adDetails) {
            listener.onAdLoaded(InterstitialView.this, adDetails);
        }

        @Override
        public void viewReadyForImmediateDisplay(View view) {
            if (view instanceof VideoCreativeView) {
                ((VideoCreativeView) view).enableVideoPlayerClick();
            }

            if (adViewManager.isNotShowingEndCard()) {

                listener.onAdDisplayed(InterstitialView.this);
            }

            removeAllViews();

            addView(view);
        }

        @Override
        public void failedToLoad(AdException error) {
            notifyErrorListeners(error);
        }

        @Override
        public void adCompleted() {
            listener.onAdCompleted(InterstitialView.this);

            if (interstitialVideo != null && interstitialVideo.shouldShowCloseButtonOnComplete()) {
                interstitialVideo.changeCloseViewVisibility(View.VISIBLE);
            }
        }

        @Override
        public void creativeClicked(String url) {
            listener.onAdClicked(InterstitialView.this);
        }

        @Override
        public void creativeInterstitialClosed() {
            handleActionClose();
        }
    };
    //endregion ========== Listener Area

    public InterstitialView(Context context) throws AdException {
        super(context);
        init();
    }

    public void setPubBackGroundOpacity(float opacity) {
        interstitialManager.getInterstitialDisplayProperties().setPubBackGroundOpacity(opacity);
    }

    public void loadAd(
        AdUnitConfiguration adUnitConfiguration,
        BidResponse bidResponse
    ) {
        adViewManager.loadBidTransaction(adUnitConfiguration, bidResponse);
    }

    public void setInterstitialViewListener(InterstitialViewListener listener) {
        this.listener = listener;
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (interstitialVideo != null) {
            if (!hasWindowFocus) {
                interstitialVideo.pauseVideo();
            } else {
                interstitialVideo.resumeVideo();
            }
        }
    }

    @Override
    public void destroy() {
        // Because user can click back, even before the adview is created.
        // so, activity's destroy() calling adview's destry should not crash
        super.destroy();

        if (interstitialVideo != null) {
            interstitialVideo.hide();
            interstitialVideo.cancel();
            interstitialVideo.removeViews();
        }
    }

    public void showAsInterstitialFromRoot() {
        try {
            interstitialManager.configureInterstitialProperties(adViewManager.getAdConfiguration());
            interstitialManager.displayAdViewInInterstitial(getContext(), InterstitialView.this);
        } catch (final Exception e) {
            LogUtil.error(TAG, "Interstitial failed to show:" + Log.getStackTraceString(e));
            notifyErrorListeners(new AdException(AdException.INTERNAL_ERROR, e.getMessage()));
        }
    }

    public void showVideoAsInterstitial() {
        try {
            final AdUnitConfiguration adConfiguration = adViewManager.getAdConfiguration();
            interstitialManager.configureInterstitialProperties(adConfiguration);
            interstitialVideo = new InterstitialVideo(
                getContext(),
                InterstitialView.this,
                interstitialManager,
                adConfiguration
            );
            interstitialVideo.setHasEndCard(adViewManager.hasNextCreative());
            interstitialVideo.setDialogListener(this::handleDialogEvent);
            interstitialVideo.show();
        } catch (final Exception e) {
            LogUtil.error(TAG, "Video interstitial failed to show:" + Log.getStackTraceString(e));

            notifyErrorListeners(new AdException(AdException.INTERNAL_ERROR, e.getMessage()));
        }
    }

    public void closeInterstitialVideo() {
        if (interstitialVideo != null) {
            if (interstitialVideo.isShowing()) {
                interstitialVideo.close();
            }
            interstitialVideo = null;
        }
    }

    @Override
    protected void init() throws AdException {
        try {
            super.init();
            setAdViewManagerValues();
            registerEventBroadcast();

            // Canonical, self-correcting source of truth for insets: re-applies control
            // insets whenever the window redelivers them, independently of onConfigurationChanged.
            ViewCompat.setOnApplyWindowInsetsListener(this, (view, windowInsets) -> {
                refreshControlInsets();
                return windowInsets;
            });
        } catch (Exception e) {
            throw new AdException(AdException.INIT_ERROR, "AdView initialization failed: " + Log.getStackTraceString(e));
        }
    }

    @Override
    protected void notifyErrorListeners(final AdException adException) {
        if (listener != null) {
            listener.onAdFailed(InterstitialView.this, adException);
        }
    }

    @Override
    protected void handleBroadcastAction(String action) {
        if (IntentActions.ACTION_BROWSER_CLOSE.equals(action)) {
            listener.onAdClickThroughClosed(InterstitialView.this);
        }
    }

    protected void setAdViewManagerValues() throws AdException {
        adViewManager = new AdViewManager(getContext(), onAdViewManagerListener, this, interstitialManager);
        AdUnitConfiguration adConfiguration = adViewManager.getAdConfiguration();
        adConfiguration.setAutoRefreshDelay(0);
    }

    protected InternalFriendlyObstruction[] formInterstitialObstructionsArray() {
        InternalFriendlyObstruction[] obstructionArray = new InternalFriendlyObstruction[6];

        View closeInterstitial = findViewById(R.id.iv_close_interstitial);
        View skipInterstitial = findViewById(R.id.iv_skip);
        View soundInterstitial = findViewById(R.id.iv_sound_interstitial);
        View countDownTimer = findViewById(R.id.rl_count_down);
        View actionButton = findViewById(R.id.tv_learn_more);

        obstructionArray[0] = new InternalFriendlyObstruction(closeInterstitial, InternalFriendlyObstruction.Purpose.CLOSE_AD, null);
        obstructionArray[1] = new InternalFriendlyObstruction(skipInterstitial, InternalFriendlyObstruction.Purpose.CLOSE_AD, null);
        // soundInterstitial is null for interstitials without a sound button (e.g. non-video);
        // InternalFriendlyObstruction/OmAdSessionManager safely skip obstructions with a null view.
        obstructionArray[2] = new InternalFriendlyObstruction(soundInterstitial, InternalFriendlyObstruction.Purpose.OTHER, "Sound button");
        obstructionArray[3] = new InternalFriendlyObstruction(countDownTimer, InternalFriendlyObstruction.Purpose.OTHER, "CountDownTimer");
        obstructionArray[4] = new InternalFriendlyObstruction(actionButton, InternalFriendlyObstruction.Purpose.OTHER, "Action button");

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            // Use this view's own root rather than closeInterstitial's: closeInterstitial can be
            // null if addCloseView() failed to add it (e.g. a cleared context reference), and
            // this view reports the same root regardless.
            View dialogRoot = getRootView();
            View navigationBar = dialogRoot.findViewById(android.R.id.navigationBarBackground);
            obstructionArray[5] = new InternalFriendlyObstruction(navigationBar, InternalFriendlyObstruction.Purpose.OTHER, "Bottom navigation bar");
        } else {
            obstructionArray[5] = null;
        }

        return obstructionArray;
    }

    private void handleDialogEvent(DialogEventListener.EventType eventType) {
        if (eventType == DialogEventListener.EventType.SHOWN) {
            adViewManager.addObstructions((formInterstitialObstructionsArray()));
        } else if (eventType == DialogEventListener.EventType.CLOSED) {
            handleActionClose();
        } else if (eventType == DialogEventListener.EventType.MUTE) {
            // The dialog sends MUTE and UNMUTE on the user's taps on the sound button,
            // which VAST tracks as mute and unmute events
            adViewManager.mute();
            adViewManager.trackVideoEvent(VideoAdEvent.Event.AD_MUTE);
        } else if (eventType == DialogEventListener.EventType.UNMUTE) {
            adViewManager.unmute();
            adViewManager.trackVideoEvent(VideoAdEvent.Event.AD_UNMUTE);
        } else if (eventType == DialogEventListener.EventType.SKIP) {
            adViewManager.trackVideoEvent(VideoAdEvent.Event.AD_SKIP);
        }
    }

    private void handleActionClose() {
        // The video of an ad with an end card closes when it ends or is skipped, and the end card is shown. The ad
        // stays open, and its close is the close of the end card, which tracks closeLinear.
        if (adViewManager.isInterstitialClosed()) {
            return;
        }

        adViewManager.resetTransactionState();

        listener.onAdClosed(InterstitialView.this);
    }

}
