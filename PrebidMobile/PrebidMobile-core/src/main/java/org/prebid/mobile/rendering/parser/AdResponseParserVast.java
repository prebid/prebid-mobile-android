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

package org.prebid.mobile.rendering.parser;

import android.text.TextUtils;
import android.util.Xml;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import org.prebid.mobile.LogUtil;
import org.prebid.mobile.rendering.errors.VastParseError;
import org.prebid.mobile.rendering.networking.parameters.BasicParameterBuilder;
import org.prebid.mobile.rendering.utils.helpers.Utils;
import org.prebid.mobile.rendering.video.VideoAdEvent;
import org.prebid.mobile.rendering.video.vast.Ad;
import org.prebid.mobile.rendering.video.vast.AdVerifications;
import org.prebid.mobile.rendering.video.vast.ClickTracking;
import org.prebid.mobile.rendering.video.vast.Companion;
import org.prebid.mobile.rendering.video.vast.Creative;
import org.prebid.mobile.rendering.video.vast.Extension;
import org.prebid.mobile.rendering.video.vast.Extensions;
import org.prebid.mobile.rendering.video.vast.Impression;
import org.prebid.mobile.rendering.video.vast.InLine;
import org.prebid.mobile.rendering.video.vast.Linear;
import org.prebid.mobile.rendering.video.vast.MediaFile;
import org.prebid.mobile.rendering.video.vast.VAST;
import org.prebid.mobile.rendering.video.vast.Verification;
import org.prebid.mobile.rendering.video.vast.Wrapper;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

public class AdResponseParserVast extends AdResponseParserBase {

    private static final String TAG = AdResponseParserVast.class.getSimpleName();

    public static final int RESOURCE_FORMAT_HTML = 1;
    public static final int RESOURCE_FORMAT_IFRAME = 2;
    public static final int RESOURCE_FORMAT_STATIC = 3;

    private boolean ready;

    private volatile AdResponseParserVast wrappedVASTXml;

    // Set by fallBackOnNoAd(): the ad played is then a stand-alone one, see getPlayableAdIndex().
    private boolean fellBackOnNoAd;

    private ArrayList<org.prebid.mobile.rendering.video.vast.Tracking> trackings;
    private ArrayList<ClickTracking> clickTrackings;
    private ArrayList<Impression> impressions;

    private VAST vast;

    public ArrayList<org.prebid.mobile.rendering.video.vast.Tracking> getTrackings() {
        return trackings;
    }

    public ArrayList<Impression> getImpressions() {

        return impressions;
    }

    public ArrayList<ClickTracking> getClickTrackings() {

        return clickTrackings;
    }

    public static class Tracking {

        public final static int EVENT_IMPRESSION = 0;
        public final static int EVENT_CREATIVEVIEW = 1;
        public final static int EVENT_START = 2;
        public final static int EVENT_FIRSTQUARTILE = 3;
        public final static int EVENT_MIDPOINT = 4;
        public final static int EVENT_THIRDQUARTILE = 5;
        public final static int EVENT_COMPLETE = 6;
        public final static int EVENT_MUTE = 7;
        public final static int EVENT_UNMUTE = 8;
        public final static int EVENT_PAUSE = 9;
        public final static int EVENT_REWIND = 10;
        public final static int EVENT_RESUME = 11;
        public final static int EVENT_FULLSCREEN = 12;
        public final static int EVENT_EXITFULLSCREEN = 13;
        public final static int EVENT_EXPAND = 14;
        public final static int EVENT_COLLAPSE = 15;
        public final static int EVENT_ACCEPTINVITATION = 16;//nonlinear
        public final static int EVENT_ACCEPTINVITATIONLINEAR = 17;
        public final static int EVENT_CLOSELINEAR = 18;
        public final static int EVENT_CLOSE = 19;
        public final static int EVENT_SKIP = 20;
        public final static int EVENT_PROGRESS = 21;

        public final static String[] EVENT_MAPPING = new String[]{
            "creativeView",
            "start",
            "firstQuartile",
            "midpoint",
            "thirdQuartile",
            "complete",
            "mute",
            "unmute",
            "pause",
            "rewind",
            "resume",
            "fullscreen",
            "exitFullscreen",
            "expand",
            "collapse",
            "acceptInvitation",
            "acceptInvitationLinear",
            "closeLinear",
            "close",
            "skip",
            "error",
            "impression",
            "click"};

        private int event;

        private String url;

        public Tracking(String event, String url) {
            this.event = findEvent(event);
            this.url = url;
        }

        private int findEvent(String event) {
            for (int i = 0; i < EVENT_MAPPING.length; i++) {
                if (EVENT_MAPPING[i].equals(event)) {
                    return i;
                }
            }
            return -1;
        }

        public int getEvent() {
            return event;
        }

        public String getUrl() {
            return url;
        }
    }

    public AdResponseParserVast(String data) throws VastParseError {
        trackings = new ArrayList<>();
        impressions = new ArrayList<>();
        clickTrackings = new ArrayList<>();
        ready = false;

        try {
            readVAST(data);
        } catch (Exception e) {
            throw new VastParseError(e.getLocalizedMessage());
        }
        ready = true;
    }

    public VAST getVast() {
        return vast;
    }

    private void readVAST(String data) throws XmlPullParserException, IOException {
        String bomFreeString = checkForBOM(data);
        if (bomFreeString != null) {
            data = bomFreeString;
        }
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(new StringReader(data));
        parser.nextTag();

        vast = new VAST(parser);
    }

    @Nullable
    private String checkForBOM(String data) {
        if (data == null || data.isEmpty()) {
            return null;
        }
        String result = null;
        int startIndex = data.indexOf("<");
        if (startIndex > 0) {
            result = data.substring(startIndex);
        }
        return result;
    }

    /**
     * Returns true if this response has no {@code <Ad>} element, a no-ad response (VAST 4.3, section 2.3.6.4).
     * Only this response is checked, not the responses it wraps.
     */
    public boolean hasNoAds() {
        return vast.getAds() == null || vast.getAds().isEmpty();
    }

    /**
     * Returns response-level no-ad Error URIs and the Error URIs of the wrappers actually followed:
     * every {@code <VAST>}-level {@code <Error>} of this response, then {@link #getWrappedNoAdsErrorUrls()}.
     */
    public List<String> getNoAdsErrorUrls() {
        List<String> urls = getNonBlankErrorUrls(vast.getErrors());
        urls.addAll(getWrappedNoAdsErrorUrls());
        return urls;
    }

    /**
     * Returns the no-ad Error URIs below this response: those of the Wrapper followed from it and
     * {@link #getNoAdsErrorUrls()} of every response it wraps. The {@code <VAST>}-level Errors of this response
     * are left out. When this response falls back on no ad (see {@link #canFallBackOnNoAd()}), they are the ones
     * that report the failed wrapper chain.
     */
    public List<String> getWrappedNoAdsErrorUrls() {
        List<String> urls = new ArrayList<>();
        if (wrappedVASTXml != null) {
            urls.addAll(getFollowedWrapperErrorUrls());
            urls.addAll(wrappedVASTXml.getNoAdsErrorUrls());
        }
        return urls;
    }

    /**
     * Returns the Error URIs of the Wrapper followed from this response and from every response it wraps, the last
     * one included even if it was not followed. They report the wrapper limit (VAST 4.3, section 2.3.5.1: "Error codes
     * should be sent for all wrappers in the chain"). {@code <VAST>}-level Errors are left out.
     */
    public List<String> getWrapperChainErrorUrls() {
        List<String> urls = getFollowedWrapperErrorUrls();
        if (wrappedVASTXml != null) {
            urls.addAll(wrappedVASTXml.getWrapperChainErrorUrls());
        }
        return urls;
    }

    /**
     * Returns true if the Wrapper followed from this response has {@code fallbackOnNoAd="true"} and this response
     * has a stand-alone InLine ad to play instead when that Wrapper leads to no ad. VAST 4.3, section 3.19: "If true,
     * the media player should select from any stand-alone ads available." An ad with a {@code sequence} is part of an
     * ad pod, not a stand-alone ad. The SDK follows one chain, so the ad it selects is a stand-alone InLine ad of this
     * response, see {@link #fallBackOnNoAd()}.
     */
    public boolean canFallBackOnNoAd() {
        Wrapper wrapper = getVastWrapper();
        return wrapper != null && isTrue(wrapper.getFallbackOnNoAd()) && getFirstInLineAdIndex(true) >= 0;
    }

    /**
     * Ends the wrapper chain at this response, because the Wrapper followed from it led to no ad, see
     * {@link #canFallBackOnNoAd()}. From then on, {@link #getPlayableAdIndex()} selects from the stand-alone ads of
     * this response only.
     */
    public void fallBackOnNoAd() {
        wrappedVASTXml = null;
        fellBackOnNoAd = true;
    }

    // xs:boolean, which allows "1" as well.
    private static boolean isTrue(@Nullable String value) {
        if (value == null) {
            return false;
        }
        String trimmed = value.trim();
        return "true".equalsIgnoreCase(trimmed) || "1".equals(trimmed);
    }

    private List<String> getFollowedWrapperErrorUrls() {
        Wrapper wrapper = getVastWrapper();
        return wrapper == null ? new ArrayList<>() : getNonBlankErrorUrls(wrapper.getErrors());
    }

    private static List<String> getNonBlankErrorUrls(List<org.prebid.mobile.rendering.video.vast.Error> errors) {
        List<String> urls = new ArrayList<>();
        for (org.prebid.mobile.rendering.video.vast.Error error : errors) {
            if (Utils.isNotBlank(error.getValue())) {
                urls.add(error.getValue());
            }
        }
        return urls;
    }

    public List<String> getImpressionTrackerUrl() {
        List<String> urls = new ArrayList<>();
        if (wrappedVASTXml != null && wrappedVASTXml.getImpressionTrackerUrl() != null) {
            urls.addAll(wrappedVASTXml.getImpressionTrackerUrl());
        }

        return urls;
    }

    public String getVastUrl() {
        Wrapper wrapper = getVastWrapper();
        return wrapper == null ? null : wrapper.getVastUrl().getValue();
    }

    // The Wrapper whose VASTAdTagURI is followed, see getFollowedWrapperAdIndex(), or null if there is none.
    @Nullable
    private Wrapper getVastWrapper() {
        int wrapperAdIndex = getFollowedWrapperAdIndex();
        return wrapperAdIndex < 0 ? null : vast.getAds().get(wrapperAdIndex).getWrapper();
    }

    // The Wrapper ad whose VASTAdTagURI is followed: the first one that has it, or -1 if there is none.
    private int getFollowedWrapperAdIndex() {
        ArrayList<Ad> ads = vast.getAds();
        if (ads != null) {
            for (int i = 0; i < ads.size(); i++) {
                Ad ad = ads.get(i);
                if (ad.getWrapper() != null && ad.getWrapper().getVastUrl() != null) {
                    return i;
                }
            }
        }
        return -1;
    }

    //Returns the URL of the best media file fit for the device, see getBestMediaFile()
    public String getMediaFileUrl(AdResponseParserVast parserVast, int index) {
        /**
         * Here we use a recursion pattern to traverse the nested VAST nodes "parserVast",
         * until we reach the last nested node, which should be InLine,
         * and then we get its media file URL.
         */
        if (wrappedVASTXml != null) {
            return wrappedVASTXml.getMediaFileUrl(wrappedVASTXml, index);
        }
        MediaFile mediaFile = findBestMediaFile(parserVast.vast, index);
        return mediaFile != null ? mediaFile.getValue() : null;
    }

    /**
     * Returns the media file to play: the supported one with the highest resolution in the first Linear creative
     * of the ad that has one, or null if there is none. The index selects the ad of the last response in
     * the wrapper chain, see getPlayableAdIndex(). Only one ad is rendered, so we still have to figure out
     * a solution for Ad pods.
     */
    @Nullable
    public MediaFile getBestMediaFile(int index) {
        if (wrappedVASTXml != null) {
            return wrappedVASTXml.getBestMediaFile(index);
        }
        return findBestMediaFile(vast, index);
    }

    @Nullable
    private static MediaFile findBestMediaFile(VAST vast, int index) {
        ArrayList<Ad> ads = vast.getAds();
        if (ads == null || index < 0 || index >= ads.size()) {
            return null;
        }
        Linear linear = findPlayableLinear(ads.get(index).getInline());
        if (linear == null) {
            return null;
        }

        // choose the one with the highest resolution amongst all
        MediaFile best = null;
        int bestResolution = 0;
        for (MediaFile current : getSupportedMediaFiles(linear)) {
            int currentResolution = parseDimension(current.getWidth()) * parseDimension(current.getHeight());
            if (best == null || currentResolution > bestResolution) {
                best = current;
                bestResolution = currentResolution;
            }
        }
        return best;
    }

    /**
     * Returns a MediaFile or Companion width or height in pixels, or 0 if it is missing or not a number.
     */
    public static int parseDimension(@Nullable String value) {
        if (Utils.isBlank(value)) {
            return 0;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            LogUtil.warning(TAG, "Invalid VAST dimension: " + value);
            return 0;
        }
    }

    /**
     * Returns the index of the first ad of this response with a Linear creative that has a media file
     * the SDK can play. If there is none, the index of the first InLine ad, so that the error is reported to it,
     * or 0 if there is no InLine ad either. A response that fell back on no ad (see {@link #fallBackOnNoAd()})
     * selects from its stand-alone ads only, and still has its Wrapper ad.
     */
    public int getPlayableAdIndex() {
        ArrayList<Ad> ads = vast.getAds();
        if (ads != null) {
            for (int i = 0; i < ads.size(); i++) {
                Ad ad = ads.get(i);
                if ((!fellBackOnNoAd || isStandAlone(ad)) && findPlayableLinear(ad.getInline()) != null) {
                    return i;
                }
            }
        }
        return Math.max(getFirstInLineAdIndex(fellBackOnNoAd), 0);
    }

    private int getFirstInLineAdIndex(boolean standAloneOnly) {
        ArrayList<Ad> ads = vast.getAds();
        if (ads != null) {
            for (int i = 0; i < ads.size(); i++) {
                Ad ad = ads.get(i);
                if (ad.getInline() != null && (!standAloneOnly || isStandAlone(ad))) {
                    return i;
                }
            }
        }
        return -1;
    }

    // An ad of an ad pod has a sequence number. A stand-alone ad has none, or 0, as the iOS SDK reads it.
    private static boolean isStandAlone(Ad ad) {
        String sequence = ad.getSequence();
        if (sequence == null || sequence.trim().isEmpty()) {
            return true;
        }
        try {
            return Integer.parseInt(sequence.trim()) == 0;
        } catch (NumberFormatException e) {
            return true;
        }
    }

    // An ad may have several Linear creatives, and the first one may have no media file the SDK can play.
    // The video, its size, duration, skip offset, trackers and clicks all come from the Linear that is played:
    // the first one with a supported media file. Without such a Linear, the ad fails to load
    // with NO_SUPPORTED_MEDIA_ERROR, see CreativeModelsMakerVast.
    @Nullable
    private static Linear findPlayableLinear(@Nullable InLine inline) {
        if (inline == null || inline.getCreatives() == null) {
            return null;
        }
        for (Creative creative : inline.getCreatives()) {
            Linear linear = creative.getLinear();
            if (linear != null && !getSupportedMediaFiles(linear).isEmpty()) {
                return linear;
            }
        }
        return null;
    }

    private static ArrayList<MediaFile> getSupportedMediaFiles(@NonNull Linear linear) {
        ArrayList<MediaFile> mediaFiles = new ArrayList<>();
        if (linear.getMediaFiles() != null) {
            for (MediaFile mediaFile : linear.getMediaFiles()) {
                if (supportedVideoFormat(mediaFile.getType())) {
                    mediaFiles.add(mediaFile);
                }
            }
        }
        return mediaFiles;
    }

    // The index passed to the helpers below selects the ad of the last response in the wrapper chain.
    // Wrapper responses contribute the Wrapper ad that was followed, see getVastUrl().
    private static int getAdIndex(AdResponseParserVast parserVast, int index) {
        if (parserVast.wrappedVASTXml == null) {
            return index;
        }
        return Math.max(parserVast.getFollowedWrapperAdIndex(), 0);
    }

    @VisibleForTesting
    static boolean supportedVideoFormat(String type) {

        if (!TextUtils.isEmpty(type)) {
            for (int i = 0; i < BasicParameterBuilder.SUPPORTED_VIDEO_MIME_TYPES.length; ++i) {
                if (type.equalsIgnoreCase(BasicParameterBuilder.SUPPORTED_VIDEO_MIME_TYPES[i])) {
                    return true;
                }
            }
        }
        return false;
    }

    public ArrayList<Impression> getImpressions(AdResponseParserVast parserVast, int index) {
        ArrayList<Impression> impressionEvents = getImpressionEvents(parserVast.vast, getAdIndex(parserVast, index));
        if (impressionEvents != null) {
            impressions.addAll(impressionEvents);
        }

        /**
         * Here we use a recursion pattern to traverse the nested VAST nodes "parserVast",
         */
        if (parserVast.wrappedVASTXml != null) {
            getImpressions(parserVast.wrappedVASTXml, index);
        }

        return impressions;
    }

    public ArrayList<org.prebid.mobile.rendering.video.vast.Tracking> getTrackingEvents(VAST vast, int index) {

        Ad ad = vast.getAds().get(index);
        if (ad.getInline() != null) {

            Linear linear = findPlayableLinear(ad.getInline());
            if (linear != null) {

                return linear.getTrackingEvents();
            }
        }
        else if (ad.getWrapper() != null && ad.getWrapper().getCreatives() != null) {

            for (Creative creative : ad.getWrapper().getCreatives()) {

                if (creative.getLinear() != null) {

                    return creative.getLinear().getTrackingEvents();
                }
                else if (creative.getNonLinearAds() != null) {

                    return creative.getNonLinearAds().getTrackingEvents();
                }
            }
        }
        return null;
    }

    protected ArrayList<Impression> getImpressionEvents(VAST vast, int index) {

        Ad ad = vast.getAds().get(index);
        if (ad.getInline() != null) {

            return ad.getInline().getImpressions();
        }
        else if (ad.getWrapper() != null) {

            return ad.getWrapper().getImpressions();
        }
        return null;
    }

    public ArrayList<org.prebid.mobile.rendering.video.vast.Tracking> getAllTrackings(AdResponseParserVast parserVast, int index) {

        ArrayList<org.prebid.mobile.rendering.video.vast.Tracking> trackingEvents = getTrackingEvents(parserVast.vast, getAdIndex(parserVast, index));
        if (trackingEvents != null) {
            trackings.addAll(trackingEvents);
        }

        /**
         * Here we use a recursion pattern to traverse the nested VAST nodes "parserVast",
         */
        if (parserVast.wrappedVASTXml != null) {
            getAllTrackings(parserVast.wrappedVASTXml, index);
        }

        return trackings;
    }

    public ArrayList<String> getTrackingByType(VideoAdEvent.Event event) {
        Iterator<org.prebid.mobile.rendering.video.vast.Tracking> iterator = trackings.iterator();

        ArrayList<String> urls = new ArrayList<>();

        while (iterator.hasNext()) {
            org.prebid.mobile.rendering.video.vast.Tracking t = iterator.next();
            // Uncomment for debugging only; Else, too many log entries
            // PbLog.debug(TAG, "iterating: " + t.event);
            if (t.getEvent().equals(Tracking.EVENT_MAPPING[event.ordinal()])) {
                // PbLog.debug(TAG, "iterating match: " + t.event);
                urls.add(t.getValue());
            }
        }

        return urls;
    }

    public String getSkipOffset(AdResponseParserVast parserVast, int index) {

        if (wrappedVASTXml != null) {
            return wrappedVASTXml.getSkipOffset(parserVast, index);
        } else {

            Ad ad = parserVast.vast.getAds().get(index);

            Linear linear = ad != null ? findPlayableLinear(ad.getInline()) : null;
            if (linear != null) {

                return linear.getSkipOffset();
            }
        }
        return null;
    }

    public String getVideoDuration(AdResponseParserVast parserVast, int index) {

        if (wrappedVASTXml != null) {
            return wrappedVASTXml.getVideoDuration(parserVast, index);
        } else {

            Ad ad = parserVast.vast.getAds().get(index);

            Linear linear = ad != null ? findPlayableLinear(ad.getInline()) : null;
            if (linear != null && linear.getDuration() != null) {

                return linear.getDuration().getValue();
            }
        }
        return null;
    }

    /**
     * Collects the verifications of the given VAST and of every VAST it wraps, so that scripts
     * added by intermediaries in Wrapper ads are measured together with those of the InLine ad.
     *
     * @return null if no ad in the chain has verifications
     */
    public AdVerifications getAdVerification(AdResponseParserVast parserVast, int index) {
        ArrayList<Verification> merged = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (AdResponseParserVast parser = parserVast; parser != null; parser = parser.wrappedVASTXml) {
            AdVerifications adVerifications = getOwnAdVerifications(parser, getAdIndex(parser, index));
            if (adVerifications == null || adVerifications.getVerifications() == null) {
                continue;
            }
            for (Verification verification : adVerifications.getVerifications()) {
                // The same script is often repeated along the chain; running it twice would double count.
                if (seen.add(getVerificationKey(verification))) {
                    merged.add(verification);
                }
            }
        }

        return merged.isEmpty() ? null : new AdVerifications(merged);
    }

    // Matches what OM SDK gets: without a vendor or parameters, the script is loaded by its URL only.
    private static String getVerificationKey(Verification verification) {
        String url = verification.getJsResource();
        String vendor = verification.getVendor();
        String params = verification.getVerificationParameters();
        if (TextUtils.isEmpty(vendor) || TextUtils.isEmpty(params)) {
            return url;
        }
        return url + '|' + vendor + '|' + params;
    }

    private static AdVerifications getOwnAdVerifications(AdResponseParserVast parserVast, int index) {
        ArrayList<Ad> ads = parserVast.vast != null ? parserVast.vast.getAds() : null;
        if (ads == null || index >= ads.size() || ads.get(index) == null) {
            return null;
        }
        Ad ad = ads.get(index);

        AdVerifications adVerifications;
        Extensions extensions;
        if (ad.getInline() != null) {
            adVerifications = ad.getInline().getAdVerifications();
            extensions = ad.getInline().getExtensions();
        }
        else if (ad.getWrapper() != null) {
            adVerifications = ad.getWrapper().getAdVerifications();
            extensions = ad.getWrapper().getExtensions();
        }
        else {
            return null;
        }

        // VAST 4.1+ node; when present, an Extension usually only repeats it for older players.
        // An empty node does not count, so that it does not hide an Extension with scripts.
        if (hasVerifications(adVerifications)) {
            return adVerifications;
        }

        if (extensions == null || extensions.getExtensions() == null) {
            return null;
        }
        for (Extension extension : extensions.getExtensions()) {
            if (hasVerifications(extension.getAdVerifications())) {
                return extension.getAdVerifications();
            }
        }

        return null;
    }

    private static boolean hasVerifications(AdVerifications adVerifications) {
        return adVerifications != null
               && adVerifications.getVerifications() != null
               && !adVerifications.getVerifications().isEmpty();
    }

    /**
     * Returns the {@code <Error>} URIs of the InLine ad, followed by those of the Wrappers that led to it,
     * from the closest Wrapper to the root one.
     */
    public ArrayList<String> getErrorUrls(AdResponseParserVast parserVast, int index) {
        ArrayList<String> errorUrls = new ArrayList<>();

        /**
         * Here we use a recursion pattern to traverse the nested VAST nodes "parserVast",
         * so that the URIs of the deeper responses come first.
         */
        if (parserVast.wrappedVASTXml != null) {
            errorUrls.addAll(getErrorUrls(parserVast.wrappedVASTXml, index));
        }

        Ad ad = parserVast.vast.getAds().get(getAdIndex(parserVast, index));
        ArrayList<org.prebid.mobile.rendering.video.vast.Error> errors = null;
        if (ad.getInline() != null) {
            errors = ad.getInline().getErrors();
        }
        else if (ad.getWrapper() != null) {
            errors = ad.getWrapper().getErrors();
        }

        if (errors != null) {
            for (org.prebid.mobile.rendering.video.vast.Error error : errors) {
                if (Utils.isNotBlank(error.getValue())) {
                    errorUrls.add(error.getValue());
                }
            }
        }

        return errorUrls;
    }

    public String getClickThroughUrl(AdResponseParserVast parserVast, int index) {

        if (wrappedVASTXml != null) {
            // An InLine ad without a ClickThrough takes the one of the closest Wrapper that has one
            // (VAST 4.3, section 2.3.5.2). The responses closer to the InLine ad are asked first.
            String clickThroughUrl = wrappedVASTXml.getClickThroughUrl(wrappedVASTXml, index);
            if (Utils.isNotBlank(clickThroughUrl)) {
                return clickThroughUrl;
            }
            String wrapperClickThroughUrl = findWrapperClickThroughUrl(parserVast.vast, getAdIndex(parserVast, index));
            return wrapperClickThroughUrl != null ? wrapperClickThroughUrl : clickThroughUrl;
        } else {

            Ad ad = parserVast.vast.getAds().get(index);

            Linear linear = findPlayableLinear(ad.getInline());
            if (linear != null && linear.getVideoClicks() != null && linear.getVideoClicks().getClickThrough() != null) {

                return linear.getVideoClicks().getClickThrough().getValue();
            }
        }
        return null;
    }

    @Nullable
    private static String findWrapperClickThroughUrl(VAST vast, int index) {
        if (vast == null || vast.getAds() == null || index >= vast.getAds().size()) {
            return null;
        }
        Wrapper wrapper = vast.getAds().get(index).getWrapper();
        if (wrapper == null || wrapper.getCreatives() == null) {
            return null;
        }
        for (Creative creative : wrapper.getCreatives()) {
            Linear linear = creative.getLinear();
            if (linear != null && linear.getVideoClicks() != null && linear.getVideoClicks().getClickThrough() != null) {
                String clickThroughUrl = linear.getVideoClicks().getClickThrough().getValue();
                if (Utils.isNotBlank(clickThroughUrl)) {
                    return clickThroughUrl;
                }
            }
        }
        return null;
    }

    private ArrayList<ClickTracking> findClickTrackings(VAST vast, int index) {

        Ad ad = vast.getAds().get(index);

        if (ad.getInline() != null) {

            Linear linear = findPlayableLinear(ad.getInline());
            if (linear != null && linear.getVideoClicks() != null) {

                return linear.getVideoClicks().getClickTrackings();
            }
        }
        else if (ad.getWrapper() != null && ad.getWrapper().getCreatives() != null) {

            for (Creative creative : ad.getWrapper().getCreatives()) {

                if (creative.getLinear() != null && creative.getLinear().getVideoClicks() != null && creative.getLinear().getVideoClicks().getClickTrackings() != null) {

                    return creative.getLinear().getVideoClicks().getClickTrackings();
                }
            }
        }

        return null;
    }

    public ArrayList<ClickTracking> getClickTrackings(AdResponseParserVast parserVast, int index) {
        ArrayList<ClickTracking> clickTrackingsList = findClickTrackings(parserVast.vast, getAdIndex(parserVast, index));
        if (clickTrackingsList != null) {
            clickTrackings.addAll(clickTrackingsList);
        }

        /**
         * Here we use a recursion pattern to traverse the nested VAST nodes "parserVast",
         */
        if (parserVast.wrappedVASTXml != null) {
            getClickTrackings(parserVast.wrappedVASTXml, index);
        }

        return clickTrackings;
    }

    public List<String> getClickTrackingUrl() {

        List<String> urls = new ArrayList<>();
        if (wrappedVASTXml != null && wrappedVASTXml.getClickTrackingUrl() != null) {
            urls.addAll(wrappedVASTXml.getClickTrackingUrl());
        }

        return urls;
    }

    /**
     * Returns best companion inside InLine
     */
    public static Companion getCompanionAd(@NonNull
                                                   InLine inline) {

        if (inline.getCreatives() == null) {
            return null;
        }

        Companion bestCompanion = null;
        for (Creative creative : inline.getCreatives()) {
            ArrayList<Companion> companionAds = creative.getCompanionAds();

            // Not a companion ad list or empty list
            if (companionAds == null || companionAds.size() == 0) {
                continue;
            }

            for (int i = 0; i < companionAds.size(); i++) {
                try {
                    Companion currentCompanion = companionAds.get(i);
                    if (compareCompanions(currentCompanion, bestCompanion) == 1) {
                        bestCompanion = currentCompanion;
                    }
                }
                catch (IllegalArgumentException e) {
                    LogUtil.error(TAG, e.getMessage());
                }
            }
        }

        return bestCompanion;
    }

    /**
     * Determine which is the better companion
     * If 'companionA' equals 'companionB', return 0
     * If 'companionA' is better, return 1
     * If 'companionB' is better, return 2
     *
     * Ranking rules
     * 1st: HTML > IFRAME > STATIC
     * 2nd: Size
     */
    private static int compareCompanions(Companion companionA, Companion companionB)
    throws IllegalArgumentException {
        if (companionA == null && companionB == null) {
            throw new IllegalArgumentException("No companions to compare") ;
        }
        else if (companionA == null) {
            return 2;
        }
        else if (companionB == null) {
            return 1;
        }

        Integer resourceFormatA = getCompanionResourceFormat(companionA);
        Integer resourceFormatB = getCompanionResourceFormat(companionB);
        if (resourceFormatA == null && resourceFormatB == null) {
            throw new IllegalArgumentException("No companion resources to compare") ;
        }
        else if (resourceFormatA == null) {
            return 2;
        }
        else if (resourceFormatB == null) {
            return 1;
        }
        else if (resourceFormatA < resourceFormatB) {
            return 1;
        }
        else if (resourceFormatA > resourceFormatB) {
            return 2;
        }

        // If resource formats are equal, compare size
        int resolutionA = getResolution(companionA.getWidth(), companionA.getHeight());
        int resolutionB = getResolution(companionB.getWidth(), companionB.getHeight());
        if (resolutionA < resolutionB)  {
            return 2;
        }
        else if (resolutionA > resolutionB) {
            return 1;
        }

        // Companions are equal
        return 0;
    }

    /**
     * Returns product of width and height
     */
    private static int getResolution(String width, String height) {
        int numWidth = Utils.isBlank(width) ? 0 : Integer.parseInt(width);
        int numHeight = Utils.isBlank(height) ? 0 : Integer.parseInt(height);

        return numWidth * numHeight;
    }

    /**
     * Returns companion ad's resource format
     */
    public static Integer getCompanionResourceFormat(Companion companion) {
        if (companion == null) {
            return null;
        }

        if (companion.getHtmlResource() != null) {
            return RESOURCE_FORMAT_HTML;
        }
        else if (companion.getIFrameResource() != null) {
            return RESOURCE_FORMAT_IFRAME;
        }
        else if (companion.getStaticResource() != null) {
            return RESOURCE_FORMAT_STATIC;
        }

        return null;
    }

    /**
     * Searches through ArrayList of Tracking for a specific event
     */
    public static org.prebid.mobile.rendering.video.vast.Tracking findTracking(ArrayList<org.prebid.mobile.rendering.video.vast.Tracking> trackingEvents) {
        if (trackingEvents != null) {
            for (org.prebid.mobile.rendering.video.vast.Tracking tracking : trackingEvents) {
                if (tracking.getEvent().equals("creativeView")) {
                    return tracking;
                }
            }
        }

        return null;
    }

    public synchronized boolean isReady() {

        return ready && (wrappedVASTXml == null || wrappedVASTXml.isReady());
    }


    public void setWrapper(AdResponseParserVast vastXml) {
        wrappedVASTXml = vastXml;
    }

    /**
     * @return null if no wrapped XML is present, a reference to a wrapped VASTXmlParse if it is
     */
    public AdResponseParserVast getWrappedVASTXml() {
        return wrappedVASTXml;
    }
}
