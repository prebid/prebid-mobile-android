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

package org.prebid.mobile.rendering.models;

import androidx.annotation.NonNull;
import org.prebid.mobile.LogUtil;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.rendering.errors.VastParseError;
import org.prebid.mobile.rendering.loading.AdLoadListener;
import org.prebid.mobile.rendering.networking.tracking.TrackingManager;
import org.prebid.mobile.rendering.parser.AdResponseParserBase;
import org.prebid.mobile.rendering.parser.AdResponseParserVast;
import org.prebid.mobile.rendering.utils.helpers.Utils;
import org.prebid.mobile.rendering.video.OmEventTracker;
import org.prebid.mobile.rendering.video.VideoAdEvent;
import org.prebid.mobile.rendering.video.VideoCreativeModel;
import org.prebid.mobile.rendering.video.vast.*;
import org.prebid.mobile.rendering.video.vast.Tracking;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.prebid.mobile.rendering.parser.AdResponseParserVast.*;

public class CreativeModelsMakerVast extends CreativeModelsMaker {

    private static final String TAG = CreativeModelsMakerVast.class.getSimpleName();
    public static final String HTML_CREATIVE_TAG = "HTML";

    static final String VIDEO_CREATIVE_TAG = "Video";

    @NonNull private final AdLoadListener listener;

    private AdUnitConfiguration adConfiguration;

    private AdResponseParserVast rootVastParser;
    private AdResponseParserVast latestVastWrapperParser;

    private String adLoaderIdentifier;
    private String viewableUrl;

    public CreativeModelsMakerVast(
            String adLoaderIdentifier,
            @NonNull AdLoadListener listener
    ) {
        this.listener = listener;
        this.adLoaderIdentifier = adLoaderIdentifier;
    }

    @Override
    public void makeModels(AdUnitConfiguration adConfiguration, AdResponseParserBase... parsers) {
        if (adConfiguration == null) {
            notifyErrorListener("Successful ad response but has a null config to continue ");
            return;
        }

        this.adConfiguration = adConfiguration;

        if (parsers == null) {
            notifyErrorListener("Parsers results are null.");
            return;
        }

        if (parsers.length != 2) {
            notifyErrorListener("2 VAST result parsers are required");
            return;
        }

        rootVastParser = (AdResponseParserVast) parsers[0];
        latestVastWrapperParser = (AdResponseParserVast) parsers[1];

        if (rootVastParser == null || latestVastWrapperParser == null) {
            notifyErrorListener("One of parsers is null.");
            return;
        }

        makeModelsContinued();
    }

    public void setViewableUrl(String url) {
        this.viewableUrl = url;
    }

    private void makeModelsContinued() {
        try {
            // TODO: If we want to support a VAST Buffet, we'll need to put the following in a
            // TODO: loop and make a model for each Ad object in the Buffet
            // TODO: Until then, we'll only make one model

            // The ad to render: the first one in the last response with a Linear creative that can be played.
            final int adIndex = latestVastWrapperParser.getPlayableAdIndex();
            final ArrayList<String> videoErrorUrls = rootVastParser.getErrorUrls(rootVastParser, adIndex);

            TrackingManager trackingManager = TrackingManager.getInstance();
            OmEventTracker omEventTracker = new OmEventTracker();

            VideoCreativeModel videoModel = new VideoCreativeModel(trackingManager, omEventTracker, adConfiguration);

            // No Linear creative in the response has a media file the SDK can play.
            final MediaFile mediaFile = latestVastWrapperParser.getBestMediaFile(adIndex);
            if (mediaFile == null) {
                videoModel.getVideoEventUrls().put(VideoAdEvent.Event.AD_ERROR, videoErrorUrls);
                videoModel.trackVastError(VASTErrorCodes.NO_SUPPORTED_MEDIA_ERROR);
                notifyErrorListener(VASTErrorCodes.NO_SUPPORTED_MEDIA_ERROR.toString());
                return;
            }

            /***
             * We pre parse the impressions and trackings for faster reading at
             * video time. DO NOT REMOVE THESE LINES
             */
            rootVastParser.getAllTrackings(rootVastParser, adIndex);
            rootVastParser.getImpressions(rootVastParser, adIndex);
            rootVastParser.getClickTrackings(rootVastParser, adIndex);
            final String vastClickThroughUrl = rootVastParser.getClickThroughUrl(rootVastParser, adIndex);
            final String videoDuration = latestVastWrapperParser.getVideoDuration(latestVastWrapperParser, adIndex);
            final String skipOffset = latestVastWrapperParser.getSkipOffset(latestVastWrapperParser, adIndex);
            final AdVerifications adVerifications = rootVastParser.getAdVerification(latestVastWrapperParser, adIndex);

            // Only a missing <Duration> fails. An empty one loads as before, with the duration unknown (-1).
            if (videoDuration == null) {
                notifyErrorListener("Video failed: the Linear creative has no Duration");
                return;
            }
            final long videoDurationMillis = Utils.getMsFrom(videoDuration);
            checkVideoDuration(videoDurationMillis);

            Result result = new Result();
            result.loaderIdentifier = adLoaderIdentifier;

            videoModel.setName(VIDEO_CREATIVE_TAG);

            videoModel.setMediaUrl(mediaFile.getValue());
            videoModel.setMediaDuration(videoDurationMillis);
            videoModel.setSkipOffset(getSkipOffsetMillis(skipOffset, videoDurationMillis));
            videoModel.setAdVerifications(adVerifications);
            videoModel.setAuid(rootVastParser.getVast().getAds().get(0).getId());
            videoModel.setWidth(parseDimension(mediaFile.getWidth()));
            videoModel.setHeight(parseDimension(mediaFile.getHeight()));
            videoModel.setViewableUrl(viewableUrl);
            //put tracking urls into element.
            for (VideoAdEvent.Event videoEvent : VideoAdEvent.Event.values()) {
                videoModel.getVideoEventUrls().put(videoEvent, rootVastParser.getTrackingByType(videoEvent));
            }
            // VAST 3.0 and later report the close of a Linear creative as closeLinear. VAST 2.0 had only close, and
            // VAST 3.0 still lists it for Linear creatives, so a VAST 3.0 ad may have both. Both are requested,
            // a URL listed under both once.
            videoModel.getVideoEventUrls().put(
                    VideoAdEvent.Event.AD_CLOSELINEAR,
                    getCloseLinearUrls(
                            videoModel.getVideoEventUrls().get(VideoAdEvent.Event.AD_CLOSELINEAR),
                            videoModel.getVideoEventUrls().get(VideoAdEvent.Event.AD_CLOSE)
                    )
            );
            videoModel.setProgressTrackers(getProgressTrackers(rootVastParser.getTrackings(), videoDurationMillis));

            //put impression urls into element
            ArrayList<String> impUrls = new ArrayList<>();
            for (Impression impression : rootVastParser.getImpressions()) {
                impUrls.add(impression.getValue());
            }
            videoModel.getVideoEventUrls().put(VideoAdEvent.Event.AD_IMPRESSION, impUrls);

            //put click urls into element
            ArrayList<String> clickTrackingUrls = new ArrayList<>();
            for (ClickTracking clickTracking : rootVastParser.getClickTrackings()) {
                clickTrackingUrls.add(clickTracking.getValue());
            }
            videoModel.getVideoEventUrls().put(VideoAdEvent.Event.AD_CLICK, clickTrackingUrls);

            //put error urls into element: the InLine ad's, then those of the Wrappers that led to it
            videoModel.getVideoEventUrls().put(VideoAdEvent.Event.AD_ERROR, videoErrorUrls);

            //put click through url into element
            videoModel.setVastClickthroughUrl(vastClickThroughUrl);

            result.creativeModels = new ArrayList<>();
            result.creativeModels.add(videoModel);

            CreativeModel endCardModel = new CreativeModel(trackingManager, omEventTracker, adConfiguration);
            endCardModel.setName(HTML_CREATIVE_TAG);
            endCardModel.setHasEndCard(true);

            // Create CompanionAd object
            Companion companionAd = AdResponseParserVast.getCompanionAd(latestVastWrapperParser.getVast()
                                                                                               .getAds()
                                                                                               .get(adIndex)
                                                                                               .getInline());
            if (companionAd != null) {
                switch (AdResponseParserVast.getCompanionResourceFormat(companionAd)) {
                    case RESOURCE_FORMAT_HTML:
                        endCardModel.setHtml(companionAd.getHtmlResource().getValue());
                        break;
                    case RESOURCE_FORMAT_IFRAME:
                        endCardModel.setHtml(companionAd.getIFrameResource().getValue());
                        break;
                    case RESOURCE_FORMAT_STATIC:
                        endCardModel.setHtml(String.format("<div id=\"ad\" align=\"center\">\n"
                                                           + "<a href=\"%s\">\n"
                                                           + "<img src=\"%s\"></a>\n"
                                                           + "</div>",
                                                           companionAd.getCompanionClickThrough().getValue(),
                                                           companionAd.getStaticResource().getValue()));
                        break;
                }

                if (companionAd.getCompanionClickThrough() != null) {
                    endCardModel.setClickUrl(companionAd.getCompanionClickThrough().getValue());
                }

                if (companionAd.getCompanionClickTracking() != null) {
                    String clickTrackingUrl = companionAd.getCompanionClickTracking().getValue();
                    endCardModel.setClickTrackingUrl(clickTrackingUrl);

                    clickTrackingUrls = new ArrayList<>();
                    clickTrackingUrls.add(clickTrackingUrl);
                    endCardModel.registerTrackingEvent(TrackingEvent.Events.CLICK, clickTrackingUrls);
                }

                Tracking creativeViewTracking = AdResponseParserVast.findTracking(companionAd.getTrackingEvents());
                if (creativeViewTracking != null && Utils.isNotBlank(creativeViewTracking.getValue())) {
                    ArrayList<String> creativeViewTrackingUrls = new ArrayList<>();
                    creativeViewTrackingUrls.add(creativeViewTracking.getValue());
                    endCardModel.registerTrackingEvent(TrackingEvent.Events.IMPRESSION, creativeViewTrackingUrls);
                }

                endCardModel.setWidth(Integer.parseInt(companionAd.getWidth()));
                endCardModel.setHeight(Integer.parseInt(companionAd.getHeight()));


                AdUnitConfiguration endCardConfig = new AdUnitConfiguration();
                endCardConfig.setRewardManager(adConfiguration.getRewardManager());
                endCardConfig.setAdFormat(AdFormat.INTERSTITIAL);
                endCardConfig.setRewarded(adConfiguration.isRewarded());
                endCardConfig.getRewardManager().setRewardedExt(adConfiguration.getRewardManager().getRewardedExt());
                endCardConfig.setHasEndCard(true);
                endCardModel.setAdConfiguration(endCardConfig);


                endCardModel.setRequireImpressionUrl(false);
                result.creativeModels.add(endCardModel);

                // Flag that video creative has a corresponding end card
                videoModel.setHasEndCard(true);
                adConfiguration.setHasEndCard(true);
            }
            adConfiguration.setInterstitialSize(videoModel.getWidth() + "x" + videoModel.getHeight());
            listener.onCreativeModelReady(result);
        } catch (Exception e) {
            LogUtil.error(TAG, "Video failed with: " + e.getMessage());
            notifyErrorListener("Video failed: " + e.getMessage());
        }
    }

    private void notifyErrorListener(String msg) {
        listener.onFailedToLoadAd(new AdException(AdException.INTERNAL_ERROR, msg), adLoaderIdentifier);
    }

    static ArrayList<String> getCloseLinearUrls(List<String> closeLinearUrls, List<String> closeUrls) {
        ArrayList<String> urls = new ArrayList<>();
        if (closeLinearUrls != null) {
            urls.addAll(closeLinearUrls);
        }
        if (closeUrls != null) {
            for (String url : closeUrls) {
                if (!urls.contains(url)) {
                    urls.add(url);
                }
            }
        }
        return urls;
    }

    /**
     * @return the skip offset in milliseconds, which may be a percentage of the duration, or -1 when the ad has none
     * or it is not valid
     */
    static long getSkipOffsetMillis(String skipOffset, long videoDurationMillis) {
        VastTimeOffset offset = VastTimeOffset.parse(skipOffset);
        if (offset == null) {
            return -1;
        }
        return offset.toMillis(videoDurationMillis);
    }

    /**
     * @return the progress trackers that have a valid offset, ordered by offset. Trackers with the same offset keep
     * the order of the wrapper chain, from the outermost Wrapper to the InLine ad.
     */
    static List<VideoCreativeModel.ProgressTracker> getProgressTrackers(
            List<Tracking> trackings,
            long videoDurationMillis
    ) {
        ArrayList<VideoCreativeModel.ProgressTracker> progressTrackers = new ArrayList<>();
        if (trackings == null) {
            return progressTrackers;
        }
        for (Tracking tracking : trackings) {
            if (!"progress".equals(tracking.getEvent()) || Utils.isBlank(tracking.getValue())) {
                continue;
            }
            VastTimeOffset offset = VastTimeOffset.parse(tracking.getOffset());
            long offsetMillis = offset != null ? offset.toMillis(videoDurationMillis) : -1;
            if (offsetMillis < 0) {
                continue;
            }
            progressTrackers.add(new VideoCreativeModel.ProgressTracker(offsetMillis, tracking.getValue()));
        }
        // A stable sort, so trackers with the same offset keep their order.
        Collections.sort(progressTrackers, (first, second) -> Long.compare(first.getOffsetMillis(), second.getOffsetMillis()));
        return progressTrackers;
    }

    private void checkVideoDuration(long currentDuration) throws VastParseError {
        if (adConfiguration != null && adConfiguration.getMaxVideoDuration() != null) {
            long maxDuration = adConfiguration.getMaxVideoDuration() * 1000;
            if (currentDuration > maxDuration) {
                throw new VastParseError("Video duration can't be more then ad unit max video duration: " + maxDuration + " (current duration: " + currentDuration + ")");
            }
        }
    }

}
