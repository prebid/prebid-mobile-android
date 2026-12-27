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

package org.prebid.mobile.rendering.session.manager;

import android.content.Context;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.webkit.WebView;

import androidx.annotation.Nullable;
import androidx.annotation.RestrictTo;

import com.iab.omid.library.prebidorg.Omid;
import com.iab.omid.library.prebidorg.ScriptInjector;
import com.iab.omid.library.prebidorg.adsession.AdEvents;
import com.iab.omid.library.prebidorg.adsession.AdSession;
import com.iab.omid.library.prebidorg.adsession.AdSessionConfiguration;
import com.iab.omid.library.prebidorg.adsession.AdSessionContext;
import com.iab.omid.library.prebidorg.adsession.CreativeType;
import com.iab.omid.library.prebidorg.adsession.FriendlyObstructionPurpose;
import com.iab.omid.library.prebidorg.adsession.ImpressionType;
import com.iab.omid.library.prebidorg.adsession.Owner;
import com.iab.omid.library.prebidorg.adsession.Partner;
import com.iab.omid.library.prebidorg.adsession.VerificationScriptResource;
import com.iab.omid.library.prebidorg.adsession.media.InteractionType;
import com.iab.omid.library.prebidorg.adsession.media.MediaEvents;
import com.iab.omid.library.prebidorg.adsession.media.Position;
import com.iab.omid.library.prebidorg.adsession.media.VastProperties;

import org.prebid.mobile.LogUtil;
import org.prebid.mobile.TargetingParams;
import org.prebid.mobile.core.BuildConfig;
import org.prebid.mobile.rendering.models.TrackingEvent;
import org.prebid.mobile.rendering.models.internal.InternalFriendlyObstruction;
import org.prebid.mobile.rendering.models.internal.InternalPlayerState;
import org.prebid.mobile.rendering.sdk.JSLibraryManager;
import org.prebid.mobile.rendering.video.VideoAdEvent;
import org.prebid.mobile.rendering.video.vast.AdVerifications;
import org.prebid.mobile.rendering.video.vast.Verification;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * OmAdSessionManager is an implementation of Open Measurement used to track
 * web, native video and native display ad events.
 */
public class OmAdSessionManager {

    private static final String TAG = OmAdSessionManager.class.getSimpleName();

    public static final String PARTNER_NAME = "Prebid";
    public static final String PARTNER_VERSION = BuildConfig.VERSION;

    private MediaEvents mediaEvents;
    private AdEvents adEvents;
    private JSLibraryManager jsLibraryManager;

    private Partner partner;
    private AdSession adSession;
    // Set when an ad carries no verification scripts: measurement is skipped on purpose.
    private boolean measurementSkipped;

    private OmAdSessionManager(JSLibraryManager instance) {
        jsLibraryManager = instance;
        initPartner();
    }

    /**
     * First step to begin with when working with this class.
     * NOTE: The {@link #OmAdSessionManager} instance won't be created if OMSDK activation fails.
     */
    public static boolean activateOmSdk(Context applicationContext) {
        try {
            Omid.activate(applicationContext);
            return Omid.isActive();
        }
        catch (Throwable e) {
            LogUtil.error(TAG, "Did you add omsdk-android.aar? Failed to init openMeasurementSDK: " + Log.getStackTraceString(e));
        }
        return false;
    }

    /**
     * @return SessionManager instance or null, if OMSDK is not active.
     */
    @Nullable
    public static OmAdSessionManager createNewInstance(JSLibraryManager jsLibraryManager) {
        if (!isActive()) {
            LogUtil.error(TAG, "Failed to initialize OmAdSessionManager. Did you activate OMSDK?");
            return null;
        }

        return new OmAdSessionManager(jsLibraryManager);
    }

    public String injectValidationScriptIntoHtml(String html) {
        return ScriptInjector.injectScriptContentIntoHtml(jsLibraryManager.getOMSDKScript(), html);
    }

    public void initWebAdSessionManager(WebView adView, String contentUrl) {
        measurementSkipped = false;
        AdSessionConfiguration adSessionConfiguration = createAdSessionConfiguration(CreativeType.HTML_DISPLAY,
                                                                                     ImpressionType.ONE_PIXEL,
                                                                                     Owner.NATIVE,
                                                                                     null);
        AdSessionContext adSessionContext = createAdSessionContext(adView, contentUrl);
        initAdSession(adSessionConfiguration, adSessionContext);
        initAdEvents();
    }

    /**
     * Initializes Native Video AdSession from AdVerifications.
     *
     * @param adVerifications VAST AdVerification node
     */
    public void initVideoAdSession(AdVerifications adVerifications, String contentUrl) {
        // Checked after the unusable scripts are dropped: a session without any script measures nothing.
        List<VerificationScriptResource> verificationScriptResources = createVerificationScriptResources(adVerifications);
        if (verificationScriptResources == null || verificationScriptResources.isEmpty()) {
            LogUtil.debug(TAG, "No usable AdVerifications in VAST. Skipping Open Measurement session.");
            measurementSkipped = true;
            return;
        }
        measurementSkipped = false;

        Owner owner = Owner.NATIVE;
        AdSessionConfiguration adSessionConfiguration = createAdSessionConfiguration(CreativeType.VIDEO,
                                                                                     ImpressionType.ONE_PIXEL,
                                                                                     owner,
                                                                                     owner);
        AdSessionContext adSessionContext = createAdSessionContext(verificationScriptResources, contentUrl);
        initAdSession(adSessionConfiguration, adSessionContext);
        initAdEvents();
        initMediaAdEvents();
    }

    /**
     * Initializes a native display AdSession: for an ad that the app draws with its own views.
     * <p>
     * The impression type is {@link ImpressionType#VIEWABLE}, so {@link #registerImpression()} must be called
     * once at least 50% of the ad has been visible for one second, which is what OM SDK defines as viewable
     * for display ads. There is no media, so there is no media events owner.
     * <p>
     * Not part of the public API contract.
     *
     * @param adVerifications verification scripts of the ad.
     * @return true if there is a session to start. False if the ad has no usable script or the session can't
     * be created. Call {@link #stopAdSession()} then too, because the session may exist without its events.
     */
    @RestrictTo(RestrictTo.Scope.LIBRARY)
    public boolean initNativeDisplayAdSession(@Nullable AdVerifications adVerifications, @Nullable String contentUrl) {
        List<VerificationScriptResource> verificationScriptResources = createVerificationScriptResources(adVerifications);
        if (verificationScriptResources == null || verificationScriptResources.isEmpty()) {
            LogUtil.debug(TAG, "No usable verification scripts in the native ad. Skipping Open Measurement session.");
            measurementSkipped = true;
            return false;
        }
        measurementSkipped = false;

        AdSessionConfiguration adSessionConfiguration = createAdSessionConfiguration(CreativeType.NATIVE_DISPLAY,
                                                                                     ImpressionType.VIEWABLE,
                                                                                     Owner.NATIVE,
                                                                                     Owner.NONE);
        AdSessionContext adSessionContext = createAdSessionContext(verificationScriptResources, contentUrl);
        initAdSession(adSessionConfiguration, adSessionContext);
        initAdEvents();
        return adSession != null && adEvents != null;
    }

    /**
     * Registers the display ad load event.
     */
    public void displayAdLoaded() {
        if (adEvents == null) {
            logNoSession("Failed to register displayAdLoaded. AdEvent is null");
            return;
        }
        adEvents.loaded();
    }

    /**
     * Registers the video ad load event.
     *
     * @param isAutoPlay indicates if ad starts after load.
     */
    public void nonSkippableStandaloneVideoAdLoaded(final boolean isAutoPlay) {
        if (adEvents == null) {
            logNoSession("Failed to register videoAdLoaded. adEvent is null");
            return;
        }
        try {
            VastProperties vastProperties = VastProperties
                .createVastPropertiesForNonSkippableMedia(isAutoPlay, Position.STANDALONE);
            adEvents.loaded(vastProperties);
        }
        catch (Exception e) {
            LogUtil.error(TAG, "Failed to register videoAdLoaded. Reason: " + Log.getStackTraceString(e));
        }
    }

    /**
     * Registers video ad started event.
     *
     * @param duration          native video ad duration in seconds. OM SDK rejects a duration that is not
     *                          positive, so the event isn't sent for one.
     * @param videoPlayerVolume native video player volume.
     */
    public void videoAdStarted(final float duration, final float videoPlayerVolume) {
        if (mediaEvents == null) {
            logNoSession("Failed to register videoAdStarted. videoAdEvent is null");
            return;
        }
        if (duration <= 0) {
            LogUtil.error(TAG, "Failed to register videoAdStarted: the media duration must be positive, got " + duration);
            return;
        }
        try {
            mediaEvents.start(duration, videoPlayerVolume);
        }
        catch (IllegalArgumentException | IllegalStateException e) {
            LogUtil.error(TAG, "Failed to register videoAdStarted: " + Log.getStackTraceString(e));
        }
    }

    /**
     * Signals the impression event occurring. Generally accepted to be on ad render.
     */
    public void registerImpression() {
        if (adEvents == null) {
            logNoSession("Failed to registerImpression: AdEvent is null");
            return;
        }
        try {
            adEvents.impressionOccurred();
        }
        catch (IllegalArgumentException | IllegalStateException e) {
            LogUtil.error(TAG, "Failed to registerImpression: " + Log.getStackTraceString(e));
        }
    }

    /**
     * Registers volume change event.
     *
     * @param volume changed volume.
     */
    public void trackVolumeChange(float volume) {
        if (mediaEvents == null) {
            logNoSession("Failed to trackVolumeChange. videoAdEvent is null");
            return;
        }
        mediaEvents.volumeChange(volume);
    }

    /**
     * <pre>
     * Registers ad video events.
     *
     * Playback:
     *                      {@link VideoAdEvent.Event#AD_FIRSTQUARTILE},
     *                      {@link VideoAdEvent.Event#AD_MIDPOINT},
     *                      {@link VideoAdEvent.Event#AD_THIRDQUARTILE},
     *                      {@link VideoAdEvent.Event#AD_COMPLETE};
     * Visibility:
     *                      {@link VideoAdEvent.Event#AD_PAUSE},
     *                      {@link VideoAdEvent.Event#AD_RESUME},
     * player state change:
     *                      {@link VideoAdEvent.Event#AD_FULLSCREEN},
     *                      {@link VideoAdEvent.Event#AD_EXITFULLSCREEN},
     * impression:
     *                      {@link VideoAdEvent.Event#AD_IMPRESSION}
     * adUserInteraction:
     *                      {@link VideoAdEvent.Event#AD_CLICK}
     *
     * @param adEvent events which are handled.
     * <pre/>
     */
    public void trackAdVideoEvent(VideoAdEvent.Event adEvent) {
        if (mediaEvents == null) {
            logNoSession("Failed to trackAdVideoEvent. videoAdEvent is null");
            return;
        }
        switch (adEvent) {
            case AD_PAUSE:
                mediaEvents.pause();
                break;
            case AD_RESUME:
                mediaEvents.resume();
                break;
            case AD_SKIP:
                mediaEvents.skipped();
                break;
            case AD_COMPLETE:
                mediaEvents.complete();
                break;
            case AD_FIRSTQUARTILE:
                mediaEvents.firstQuartile();
                break;
            case AD_MIDPOINT:
                mediaEvents.midpoint();
                break;
            case AD_THIRDQUARTILE:
                mediaEvents.thirdQuartile();
                break;
            case AD_FULLSCREEN:
                trackPlayerStateChangeEvent(InternalPlayerState.FULLSCREEN);
                break;
            case AD_EXITFULLSCREEN:
                trackPlayerStateChangeEvent(InternalPlayerState.NORMAL);
                break;
            case AD_IMPRESSION:
                registerImpression();
                break;
            case AD_CLICK:
                trackAdUserInteractionEvent(InteractionType.CLICK);
                break;
        }
    }

    /**
     * <pre>
     * Registers display events.
     * Supported events:
     *                      {@link TrackingEvent.Events#IMPRESSION}
     *                      {@link TrackingEvent.Events#LOADED}
     *
     * @param adEvent events which are handled.
     * <pre/>
     */
    public void trackDisplayAdEvent(TrackingEvent.Events adEvent) {
        switch (adEvent) {
            case IMPRESSION:
                registerImpression();
                break;
            case LOADED:
                displayAdLoaded();
                break;
        }
    }

    /**
     * Registers video player state change events.
     *
     * @param playerState current video player state.
     */
    public void trackPlayerStateChangeEvent(InternalPlayerState playerState) {
        if (mediaEvents == null) {
            logNoSession("Failed to track PlayerStateChangeEvent. videoAdEvent is null");
            return;
        }
        mediaEvents.playerStateChange(OmModelMapper.mapToPlayerState(playerState));
    }

    /**
     * Prepares the AdSessions for tracking. This does not trigger an impression.
     */
    public void startAdSession() {
        if (adSession == null) {
            logNoSession("Failed to startAdSession. adSession is null");
            return;
        }
        adSession.start();
    }

    /**
     * Stop the AdSessions when the impression has completed and the ad will be destroyed
     */
    public void stopAdSession() {
        if (adSession == null) {
            logNoSession("Failed to stopAdSession. adSession is null");
            return;
        }
        adSession.finish();
        adSession = null;
        mediaEvents = null;
    }

    /**
     * Registers a view on which to track viewability.
     *
     * @param adView View on which to track viewability.
     */
    public void registerAdView(View adView) {
        if (adSession == null) {
            logNoSession("Failed to registerAdView. adSession is null");
            return;
        }
        try {
            adSession.registerAdView(adView);
        }
        catch (IllegalArgumentException e) {
            LogUtil.error(TAG, "Failed to registerAdView. " + Log.getStackTraceString(e));
        }
    }

    /**
     * Registers any native view elements which are considered to be a part of the ad
     * (e.g. close button).
     */
    public void addObstruction(InternalFriendlyObstruction friendlyObstruction) {
        if (adSession == null) {
            logNoSession("Failed to addObstruction: adSession is null");
            return;
        }
        try {
            FriendlyObstructionPurpose friendlyObstructionPurpose = OmModelMapper.mapToFriendlyObstructionPurpose(
                    friendlyObstruction.getPurpose());

            if (friendlyObstruction.getView() != null) {
                adSession.addFriendlyObstruction(
                        friendlyObstruction.getView(),
                        friendlyObstructionPurpose,
                        friendlyObstruction.getDetailedDescription()
                );
            }
        } catch (IllegalArgumentException e) {
            LogUtil.error(TAG, "Failed to addObstruction. Reason: " + Log.getStackTraceString(e));
        }
    }

    private void trackAdUserInteractionEvent(InteractionType type) {
        if (mediaEvents == null) {
            logNoSession("Failed to register adUserInteractionEvent with type: " + type);
            return;
        }

        mediaEvents.adUserInteraction(type);
    }

    @Nullable
    private AdSessionConfiguration createAdSessionConfiguration(CreativeType creativeType, ImpressionType impressionType,
                                                                Owner impressionOwner, Owner mediaEventsOwner) {
        try {
            return AdSessionConfiguration.createAdSessionConfiguration(creativeType,
                                                                       impressionType,
                                                                       impressionOwner,
                                                                       mediaEventsOwner,
                                                                       false);
        }
        catch (IllegalArgumentException e) {
            LogUtil.error(TAG, "Failure createAdSessionConfiguration: " + Log.getStackTraceString(e));
            return null;
        }
    }

    private void logNoSession(String message) {
        if (measurementSkipped) {
            LogUtil.debug(TAG, message + ". Open Measurement was skipped for this ad.");
        }
        else {
            LogUtil.error(TAG, message);
        }
    }

    private static boolean isActive() {
        try {
            return Omid.isActive();
        }
        catch (Throwable ignore) {
            LogUtil.error(TAG, "Failed to check OpenMeasurement status. Did you include omsdk-android? " + Log.getStackTraceString(ignore));
        }
        return false;
    }

    /**
     * Creates a Partner instance to identify the integration with the OMSDK.
     */
    private void initPartner() {
        try {
            String userDefinedPartnerName = TargetingParams.getOmidPartnerName();
            String userDefinedPartnerVersion = TargetingParams.getOmidPartnerVersion();
            String usedPartnerName = PARTNER_NAME;
            String usedPartnerVersion = PARTNER_VERSION;

            if (userDefinedPartnerName != null && !userDefinedPartnerName.isEmpty()) {
                usedPartnerName = userDefinedPartnerName;
            }
            if (userDefinedPartnerVersion != null && !userDefinedPartnerVersion.isEmpty()) {
                usedPartnerVersion = userDefinedPartnerVersion;
            }

            partner = Partner.createPartner(usedPartnerName, usedPartnerVersion);
        } catch (IllegalArgumentException e) {
            LogUtil.error(TAG, "Failed to initPartner. Reason: " + Log.getStackTraceString(e));
        }
    }

    /**
     * Initializes adSession. This does not trigger AdSession start.
     *
     * @param adSessionConfiguration concrete configuration (native/web) for AdSessions.
     * @param adSessionContext       concrete context (native/web) for AdSessions.
     */
    private void initAdSession(AdSessionConfiguration adSessionConfiguration, AdSessionContext adSessionContext) {
        if (adSession != null) {
            LogUtil.debug(TAG, "initAdSession: adSession is already created");
            return;
        }

        if (adSessionConfiguration == null || adSessionContext == null) {
            LogUtil.error(TAG, "Failure initAdSession. adSessionConfiguration OR adSessionContext is null");
            return;
        }

        adSession = AdSession.createAdSession(adSessionConfiguration, adSessionContext);
    }

    /**
     * Creates MediaEvents instance.
     */
    private void initMediaAdEvents() {
        try {
            mediaEvents = MediaEvents.createMediaEvents(adSession);
        }
        catch (IllegalArgumentException e) {
            LogUtil.error(TAG, "Failure initMediaAdEvents: " + Log.getStackTraceString(e));
        }
    }

    /**
     * Creates AdEvents instance.
     */
    private void initAdEvents() {
        try {
            adEvents = AdEvents.createAdEvents(adSession);
        }
        catch (IllegalArgumentException e) {
            LogUtil.error(TAG, "Failure initAdEvents: " + Log.getStackTraceString(e));
        }
    }

    @Nullable
    private AdSessionContext createAdSessionContext(WebView adView, String contentUrl) {
        try {
            String customReferenceData = "";
            return AdSessionContext.createHtmlAdSessionContext(partner, adView, contentUrl, customReferenceData);
        }
        catch (IllegalArgumentException e) {
            LogUtil.error(TAG, "Failure createAdSessionContext: " + Log.getStackTraceString(e));
            return null;
        }
    }

    @Nullable
    private AdSessionContext createAdSessionContext(List<VerificationScriptResource> verifications, String contentUrl) {
        try {
            return AdSessionContext.createNativeAdSessionContext(partner,
                    jsLibraryManager.getOMSDKScript(),
                    verifications,
                    contentUrl,
                    null
            );
        }
        catch (IllegalArgumentException e) {
            LogUtil.error(TAG, "Failure createAdSessionContext: " + Log.getStackTraceString(e));
            return null;
        }
    }

    private List<VerificationScriptResource> createVerificationScriptResources(AdVerifications adVerifications) {
        if (adVerifications == null || adVerifications.getVerifications() == null) {
            return null;
        }
        List<VerificationScriptResource> verificationScriptResources = new ArrayList<>();
        List<Verification> verificationList = adVerifications.getVerifications();

        for (Verification verification : verificationList) {
            // One unusable entry must not disable measurement for the other vendors of the ad.
            try {
                final URL url = new URL(verification.getJsResource());
                final String vendorKey = verification.getVendor();
                final String params = verification.getVerificationParameters();

                // VerificationParameters is optional in VAST, but OM SDK rejects an empty vendor or parameters.
                if (TextUtils.isEmpty(vendorKey) || TextUtils.isEmpty(params)) {
                    verificationScriptResources.add(
                        VerificationScriptResource.createVerificationScriptResourceWithoutParameters(url));
                }
                else {
                    verificationScriptResources.add(
                        VerificationScriptResource.createVerificationScriptResourceWithParameters(vendorKey, url, params));
                }
                // Not the whole URL: it may have private values, such as a token or the price.
                LogUtil.debug(TAG, "Using jsResource: " + vendorKey + ", " + url.getProtocol() + "://" + url.getHost());
            }
            catch (MalformedURLException | IllegalArgumentException e) {
                // The message of MalformedURLException has the URL.
                String reason = e instanceof MalformedURLException ? "malformed URL" : e.getMessage();
                LogUtil.error(TAG, "Skipping OM verification script: " + verification.getVendor() + ", " + reason);
            }
        }

        return verificationScriptResources;
    }

}
