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

package org.prebid.mobile.rendering.networking.parameters;

import static org.prebid.mobile.PrebidMobile.SDK_VERSION;

import android.content.res.Resources;
import android.text.TextUtils;
import android.util.Pair;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;
import org.prebid.mobile.AdSize;
import org.prebid.mobile.BannerParameters;
import org.prebid.mobile.DataObject;
import org.prebid.mobile.LogUtil;
import org.prebid.mobile.PrebidMobile;
import org.prebid.mobile.Signals;
import org.prebid.mobile.TargetingParams;
import org.prebid.mobile.Util;
import org.prebid.mobile.VideoParameters;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.eid.ExtendedId;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.rendering.bidding.data.bid.Prebid;
import org.prebid.mobile.rendering.models.PlacementType;
import org.prebid.mobile.rendering.models.openrtb.BidRequest;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.Ext;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.Imp;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.User;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.devices.Geo;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.imps.Banner;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.imps.Video;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.source.Source;
import org.prebid.mobile.rendering.session.manager.OmAdSessionManager;
import org.prebid.mobile.rendering.utils.helpers.Utils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class BasicParameterBuilder extends ParameterBuilder {

    private static final String TAG = "BasicParameterBuilder";

    public static final String[] SUPPORTED_VIDEO_MIME_TYPES = new String[]{
            "video/mp4",
            "video/3gpp",
            "video/webm",
            "video/mkv"};

    static final String DISPLAY_MANAGER_VALUE = "prebid-mobile";
    static final String KEY_OM_PARTNER_NAME = "omidpn";
    static final String KEY_OM_PARTNER_VERSION = "omidpv";
    static final String KEY_DEEPLINK_PLUS = "dlp";

    // 2 - VAST 2.0
    // 5 - VAST 2.0 Wrapper
    static final int[] SUPPORTED_VIDEO_PROTOCOLS = new int[]{2, 5};

    // 1 - On Video Completion or when Terminated by User
    static final int VIDEO_INTERSTITIAL_PLAYBACK_END = 1;
    //term to say cached locally as per Mopub & dfp - approved by product
    static final int VIDEO_DELIVERY_DOWNLOAD = 3;
    static final int VIDEO_LINEARITY_LINEAR = 1;
    static final int API_OPEN_MEASUREMENT = 7;

    /**
     * 1 - VPAID 1.0
     * 2 - VPAID 2.0
     * 3 - MRAID-1
     * 4 - ORMMA
     * 5 - MRAID-2
     * 6 - MRAID-3
     */
    private static final List<Integer> SUPPORTED_MRAID_VERSIONS = Arrays.asList(3, 5, 6);

    private final AdUnitConfiguration adConfiguration;
    private final boolean browserActivityAvailable;
    private final Resources resources;

    public BasicParameterBuilder(
            AdUnitConfiguration adConfiguration,
            Resources resources,
            boolean browserActivityAvailable
    ) {
        this.adConfiguration = adConfiguration;
        this.browserActivityAvailable = browserActivityAvailable;
        this.resources = resources;
    }

    @Override
    public void appendBuilderParameters(AdRequestInput adRequestInput) {
        final String uuid = UUID.randomUUID().toString();

        configureBidRequest(adRequestInput.getBidRequest(), uuid);
        configureSource(adRequestInput.getBidRequest().getSource(), uuid);
        appendUserTargetingParameters(adRequestInput);

        ArrayList<Imp> impsArrayList = adRequestInput.getBidRequest().getImp();
        if (impsArrayList != null) {
            Imp newImp = new Imp();
            configureImpObject(newImp, uuid);
            impsArrayList.add(newImp);
        }
    }

    private void configureImpObject(Imp imp, String uuid) {
        if (adConfiguration != null) {
            setDisplayManager(imp);
            setCommonImpValues(imp, uuid);
            if (adConfiguration.getNativeConfiguration() != null) {
                setNativeImpValues(imp);
            }
            if (adConfiguration.isDisplayRequested()) {
                setBannerImpValues(imp);
            }
            if (adConfiguration.isAdType(AdFormat.VAST)) {
                setVideoImpValues(imp);
            }
        }
    }

    private void configureBidRequest(BidRequest bidRequest, String uuid) {
        bidRequest.setId(uuid);
        bidRequest.setImpOrtbConfig(adConfiguration.getImpOrtbConfig());
        bidRequest.setGlobalOrtbConfig(adConfiguration.getGlobalOrtbConfig());
        boolean isVideo = adConfiguration.isAdType(AdFormat.VAST);
        String storedRequestId = PrebidMobile.getPrebidServerAccountId();
        String settingsId = PrebidMobile.getAuctionSettingsId();
        if (settingsId != null) {
            if (TextUtils.isEmpty(settingsId)) {
                LogUtil.warning("Auction settings Id is invalid. Prebid Server Account Id will be used.");
            } else {
                storedRequestId = settingsId;
            }
        }
        bidRequest.getExt().put("prebid", Prebid.getJsonObjectForBidRequest(storedRequestId, isVideo, adConfiguration));
    }

    private void configureSource(Source source, String uuid) {
        source.setTid(uuid);

        boolean isNotOriginalApi = !adConfiguration.isOriginalAdUnit();

        String userDefinedPartnerName = TargetingParams.getOmidPartnerName();
        if (userDefinedPartnerName != null && !userDefinedPartnerName.isEmpty()) {
            source.getExt().put(KEY_OM_PARTNER_NAME, userDefinedPartnerName);
        } else if (isNotOriginalApi) {
            source.getExt().put(KEY_OM_PARTNER_NAME, OmAdSessionManager.PARTNER_NAME);
        }

        String userDefinedPartnerVersion = TargetingParams.getOmidPartnerVersion();
        if (userDefinedPartnerVersion != null && !userDefinedPartnerVersion.isEmpty()) {
            source.getExt().put(KEY_OM_PARTNER_VERSION, userDefinedPartnerVersion);
        } else if (isNotOriginalApi) {
            source.getExt().put(KEY_OM_PARTNER_VERSION, OmAdSessionManager.PARTNER_VERSION);
        }
    }

    private void appendUserTargetingParameters(AdRequestInput adRequestInput) {
        final BidRequest bidRequest = adRequestInput.getBidRequest();
        final User user = bidRequest.getUser();

        user.keywords = TargetingParams.getUserKeywords();
        // A copy, so request-only keys such as "eids" never end up in the publisher's shared Ext.
        final Ext publisherUserExt = TargetingParams.getUserExt();
        user.ext = new Ext();
        if (publisherUserExt != null) {
            user.ext.put(publisherUserExt.getJsonObject());
        }

        List<ExtendedId> extendedIds = TargetingParams.getExtendedIds();
        if (extendedIds != null && extendedIds.size() > 0) {
            JSONArray idsJson = new JSONArray();
            for (ExtendedId id : extendedIds) {
                if (id != null) {
                    JSONObject idJson = getEidJson(id);
                    if (idJson != null) {
                        idsJson.put(idJson);
                    }
                }
            }
            // No "eids": [] when every ID was dropped.
            if (idsJson.length() > 0) {
                user.getExt().put("eids", appendToPublisherEids(user.getExt().getMap().get("eids"), idsJson));
            }
        }

        final Pair<Float, Float> userLatLng = TargetingParams.getUserLatLng();
        if (userLatLng != null) {
            final Geo userGeo = user.getGeo();
            Integer precision = TargetingParams.getLocationDecimalPrecision();
            userGeo.lat = Util.applyLocationPrecision(userLatLng.first, precision);
            userGeo.lon = Util.applyLocationPrecision(userLatLng.second, precision);
        }
    }

    /**
     * Returns the {@code "eids"} the publisher set through {@link TargetingParams#setUserExt}, if it
     * is an array, followed by the SDK's IDs. It is a new array, so the publisher's isn't changed.
     */
    @NonNull
    private static JSONArray appendToPublisherEids(@Nullable Object publisherEids, @NonNull JSONArray idsJson) {
        JSONArray eids = new JSONArray();
        if (publisherEids instanceof JSONArray) {
            JSONArray publisherArray = (JSONArray) publisherEids;
            for (int i = 0; i < publisherArray.length(); i++) {
                eids.put(publisherArray.opt(i));
            }
        }
        for (int i = 0; i < idsJson.length(); i++) {
            eids.put(idsJson.opt(i));
        }
        return eids;
    }

    /**
     * Returns the JSON of the EID, or {@code null} if it is empty or can't be built. A provider's EID
     * can be vendor code, so an exception from it skips that EID instead of failing the request.
     */
    @Nullable
    private static JSONObject getEidJson(@NonNull ExtendedId id) {
        JSONObject json;
        try {
            json = id.getJson();
        } catch (Exception exception) {
            // Also catches checked exceptions, which Kotlin code can throw without declaring them.
            // By class only: the exception's message can contain the ID value.
            LogUtil.warning(TAG, "Skipping an extended ID: its getJson() threw " + exception.getClass().getName());
            return null;
        }
        if (json == null || json.length() == 0) {
            return null;
        }
        return json;
    }

    private void setVideoImpValues(Imp imp) {
        Video video = new Video();

        if (adConfiguration.isAdPositionValid()) {
            video.pos = adConfiguration.getAdPositionValue();
        }

        if (!adConfiguration.isOriginalAdUnit()) {
            setRenderingApiVideoDefaults(video);
        }

        // Applied on top of the rendering API defaults, so a publisher's VideoParameters win
        // over them, the way PBMPrebidParameterBuilder does it on iOS.
        applyVideoParameters(video);

        if (video.placement == null && adConfiguration.isPlacementTypeValid()) {
            video.placement = adConfiguration.getPlacementTypeValue();
        }

        setVideoDimensions(video);
        video.delivery = new int[]{VIDEO_DELIVERY_DOWNLOAD};

        imp.video = video;
    }

    /**
     * Values the rendering API is able to play back itself. They are defaults: anything the
     * publisher set through {@link VideoParameters} overrides them.
     */
    private void setRenderingApiVideoDefaults(@NonNull Video video) {
        //Common values for all video reqs
        video.mimes = SUPPORTED_VIDEO_MIME_TYPES;
        video.protocols = SUPPORTED_VIDEO_PROTOCOLS;
        video.linearity = VIDEO_LINEARITY_LINEAR;

        //Interstitial video specific values
        if (adConfiguration.isFullScreen()) {
            video.playbackend = VIDEO_INTERSTITIAL_PLAYBACK_END;//On Video Completion or when Terminated by User
        } else {
            //Non-interstitial: could be 2 or 3, depending on playback end event
            //2 - On Leaving Viewport or when Terminated by User
            //3 - On Leaving Viewport Continues as a Floating/Slider Unit until Video Completion or when Terminated by User
            video.playbackend = 2;
        }

        if (adConfiguration.isFullScreen()) {
            video.plcmt = Signals.Plcmt.Interstitial.getValue();
        }
        if (!adConfiguration.isPlacementTypeValid()) {
            video.placement = PlacementType.INTERSTITIAL.getValue();
        } else {
            video.placement = adConfiguration.getPlacementTypeValue();
        }
    }

    /**
     * Copies whatever the publisher set on {@link VideoParameters} onto the video imp. A field
     * that was not set leaves the imp untouched, so this can run over the rendering API defaults.
     */
    private void applyVideoParameters(@NonNull Video video) {
        VideoParameters videoParameters = adConfiguration.getVideoParameters();
        if (videoParameters == null) {
            return;
        }

        if (videoParameters.getMinDuration() != null) {
            video.minduration = videoParameters.getMinDuration();
        }
        if (videoParameters.getMaxDuration() != null) {
            video.maxduration = videoParameters.getMaxDuration();
        }

        if (videoParameters.getMinBitrate() != null) {
            video.minbitrate = videoParameters.getMinBitrate();
        }
        if (videoParameters.getMaxBitrate() != null) {
            video.maxbitrate = videoParameters.getMaxBitrate();
        }

        if (videoParameters.getLinearity() != null) {
            video.linearity = videoParameters.getLinearity();
        }

        if (videoParameters.getPlacement() != null) {
            video.placement = videoParameters.getPlacement().getValue();
        }
        if (videoParameters.getPlcmt() != null) {
            video.plcmt = videoParameters.getPlcmt().getValue();
        }

        if (videoParameters.getStartDelay() != null) {
            video.startDelay = videoParameters.getStartDelay().getValue();
        }

        List<Signals.PlaybackMethod> playbackObjects = videoParameters.getPlaybackMethod();
        if (playbackObjects != null) {
            int size = playbackObjects.size();
            int[] playbackMethods = new int[size];

            for (int i = 0; i < size; i++) {
                playbackMethods[i] = playbackObjects.get(i).getValue();
            }

            video.playbackmethod = playbackMethods;
        }

        List<Signals.Api> apiObjects = videoParameters.getApi();
        if (apiObjects != null && apiObjects.size() > 0) {
            int size = apiObjects.size();
            int[] apiArray = new int[size];
            for (int i = 0; i < size; i++) {
                apiArray[i] = apiObjects.get(i).getValue();
            }
            video.api = apiArray;
        }

        List<String> mimesObjects = videoParameters.getMimes();
        if (mimesObjects != null && mimesObjects.size() > 0) {
            int size = mimesObjects.size();
            String[] mimesArray = new String[size];
            for (int i = 0; i < size; i++) {
                mimesArray[i] = mimesObjects.get(i);
            }
            video.mimes = mimesArray;
        }

        List<Signals.Protocols> protocolsObjects = videoParameters.getProtocols();
        if (protocolsObjects != null && protocolsObjects.size() > 0) {
            int size = protocolsObjects.size();
            int[] protocolsArray = new int[size];
            for (int i = 0; i < size; i++) {
                protocolsArray[i] = protocolsObjects.get(i).getValue();
            }
            video.protocols = protocolsArray;
        }

        List<Signals.CreativeAttribute> battrObjects = videoParameters.getBattr();
        if (battrObjects != null && battrObjects.size() > 0) {
            int size = battrObjects.size();
            int[] battrsArray = new int[size];
            for (int i = 0; i < size; i++) {
                battrsArray[i] = battrObjects.get(i).getValue();
            }
            video.battr = battrsArray;
        }

        Boolean skippable = videoParameters.getSkippable();
        if (skippable != null) {
            video.skippable = skippable ? 1 : 0;
        }
    }

    private void setVideoDimensions(@NonNull Video video) {
        VideoParameters videoParams = adConfiguration.getVideoParameters();
        @Nullable AdSize adSize = null;
        if (videoParams != null && videoParams.getAdSize() != null) {
            adSize = videoParams.getAdSize();
        } else if (!adConfiguration.getSizes().isEmpty()) {
            for (AdSize size : adConfiguration.getSizes()) {
                adSize = size;
                break;
            }
        }

        if (adSize != null) {
            video.w = adSize.getWidth();
            video.h = adSize.getHeight();
        }
    }

    private void setBannerImpValues(Imp imp) {
        Banner banner = new Banner();
        if (adConfiguration.isOriginalAdUnit()) {
            BannerParameters parameters = adConfiguration.getBannerParameters();
            if (parameters != null && parameters.getApi() != null && parameters.getApi().size() > 0) {
                List<Signals.Api> apiObjects = parameters.getApi();
                int[] api = new int[apiObjects.size()];
                for (int i = 0; i < apiObjects.size(); i++) {
                    api[i] = apiObjects.get(i).getValue();
                }
                banner.api = api;
            }
        } else {
            banner.api = getApiFrameworks();
        }

        BannerParameters bannerParameters = adConfiguration.getBannerParameters();
        if (bannerParameters != null && bannerParameters.getAdSizes() != null && !bannerParameters.getAdSizes().isEmpty()) {
            for (AdSize size : bannerParameters.getAdSizes()) {
                banner.addFormat(size.getWidth(), size.getHeight());
            }
        } else if (adConfiguration.isAdType(AdFormat.BANNER)) {
            for (AdSize size : adConfiguration.getSizes()) {
                banner.addFormat(size.getWidth(), size.getHeight());
            }
        }

        if (adConfiguration.isAdPositionValid()) {
            banner.pos = adConfiguration.getAdPositionValue();
        }

        // Prebid Server doesn't require sizes for an instl=1 banner. Any other banner needs them: without sizes
        // Prebid Server rejects the whole request ("banner has no sizes"), the other formats included, unless the
        // stored imp has them.
        if (!banner.hasFormats() && !adConfiguration.isFullScreen() && !adConfiguration.isMissingBannerSizesLogged()) {
            adConfiguration.setMissingBannerSizesLogged(true);
            LogUtil.warning(TAG, "The banner has no sizes. Set them with BannerParameters.setAdSizes() or on the ad "
                    + "unit, or Prebid Server rejects the request unless its stored imp has them.");
        }

        imp.banner = banner;
    }

    private void setNativeImpValues(Imp imp) {
        if (adConfiguration.getNativeConfiguration() != null) {
            imp.getNative().setRequestFrom(adConfiguration.getNativeConfiguration());
            // PrebidNativeAd runs the OM verification scripts of the ad.
            imp.getNative().api = new int[]{API_OPEN_MEASUREMENT};
        }
    }

    private void setCommonImpValues(Imp imp, String uuid) {
        imp.id = uuid;
        //Send 1 for interstitial/interstitial video and 0 for banners
        imp.instl = adConfiguration.isFullScreen() ? 1 : 0;
        // 0 == embedded, 1 == native
        imp.clickBrowser = browserActivityAvailable ? 0 : 1;
        //set secure=1 for https or secure=0 for http
        if (!adConfiguration.isAdType(AdFormat.VAST)) {
            imp.secure = 1;
        }
        if (adConfiguration.isRewarded()) {
            imp.rewarded = 1;
        }
        imp.getExt().put("prebid", Prebid.getJsonObjectForImp(adConfiguration));

        String gpid = adConfiguration.getGpid();
        if (gpid != null) {
            imp.getExt().put("gpid", gpid);
        }

        final Map<String, Set<String>> extDataDictionary = new HashMap<>();
        JSONObject data = Utils.toJson(extDataDictionary);
        String adSlot = adConfiguration.getPbAdSlot();
        if (adSlot != null) {
            Utils.addValue(data, "pbadslot", adSlot);
        }
        if (data.length() > 0) {
            imp.getExt().put("data", data);
        }
    }

    private void setDisplayManager(Imp imp) {
        imp.displaymanager = adConfiguration.isOriginalAdUnit() ? null : DISPLAY_MANAGER_VALUE;
        imp.displaymanagerver = adConfiguration.isOriginalAdUnit() ? null : SDK_VERSION;
    }

    private int[] getApiFrameworks() {
        List<Integer> supportedApiFrameworks = new ArrayList<>();

        supportedApiFrameworks.addAll(SUPPORTED_MRAID_VERSIONS);

        // Add OM support
        supportedApiFrameworks.add(API_OPEN_MEASUREMENT);

        // If list of supported frameworks is not empty, set api field
        if (!supportedApiFrameworks.isEmpty()) {
            // Remove duplicates
            supportedApiFrameworks = new ArrayList<>(new HashSet<>(supportedApiFrameworks));

            // Create api array
            int[] result = new int[supportedApiFrameworks.size()];
            for (int i = 0; i < supportedApiFrameworks.size(); i++) {
                result[i] = supportedApiFrameworks.get(i);
            }

            return result;
        }
        else {
            return null;
        }
    }
}
