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

import okhttp3.HttpUrl;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.hamcrest.MatcherAssert;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.rendering.loading.AdLoadListener;
import org.prebid.mobile.rendering.loading.VastParserExtractor;
import org.prebid.mobile.rendering.models.internal.VastExtractorResult;
import org.prebid.mobile.rendering.networking.BaseNetworkTask;
import org.prebid.mobile.rendering.networking.MyShadowAsyncTask;
import org.prebid.mobile.rendering.networking.modelcontrollers.AsyncVastLoader;
import org.prebid.mobile.rendering.networking.tracking.TrackingManager;
import org.prebid.mobile.rendering.parser.AdResponseParserBase;
import org.prebid.mobile.rendering.parser.AdResponseParserVast;
import org.prebid.mobile.rendering.utils.helpers.AppInfoManager;
import org.prebid.mobile.rendering.utils.helpers.Utils;
import org.prebid.mobile.rendering.video.VideoAdEvent;
import org.prebid.mobile.rendering.video.VideoCreativeModel;
import org.prebid.mobile.rendering.video.vast.VASTErrorCodes;
import org.prebid.mobile.rendering.video.vast.Verification;
import org.prebid.mobile.test.utils.ResourceUtils;
import org.prebid.mobile.test.utils.WhiteBox;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

import static org.hamcrest.CoreMatchers.containsString;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.*;
import static org.prebid.mobile.rendering.video.VideoAdEvent.Event.AD_IMPRESSION;
import static org.robolectric.annotation.LooperMode.Mode.LEGACY;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 21, shadows = {MyShadowAsyncTask.class})
@SuppressWarnings("unchecked")
@LooperMode(LEGACY)
public class CreativeModelsMakerVastTest {

    private AdUnitConfiguration adConfiguration;
    private AdLoadListener mockListener;

    @Before
    public void setUp() throws Exception {
        adConfiguration = new AdUnitConfiguration();
        adConfiguration.setRewarded(true);
        mockListener = mock(AdLoadListener.class);
    }

    @After
    public void tearDown() {
        WhiteBox.setStaticVariableTo(TrackingManager.class, "sInstance", null);
    }

    @Test
    public void testMakeModelsInline() throws Exception {
        String testFileName = "vast_inline_linear.xml";

        BaseNetworkTask.GetUrlResult adResponse = new BaseNetworkTask.GetUrlResult();
        adResponse.responseString = ResourceUtils.convertResourceToString(testFileName);

        CreativeModelsMakerVast creativeModelsMakerVast = new CreativeModelsMakerVast(null, mockListener);

        List<AdResponseParserBase> parsers = getVastParsers(adResponse);

        AdResponseParserVast rootParser = (AdResponseParserVast) parsers.get(0);
        AdResponseParserVast latestParser = (AdResponseParserVast) parsers.get(1);

        // Null ad configuration
        creativeModelsMakerVast.makeModels(null, rootParser, latestParser);
        verify(mockListener).onFailedToLoadAd(any(AdException.class), any());

        // Valid - Inline
        creativeModelsMakerVast.makeModels(adConfiguration, rootParser, latestParser);

        ArgumentCaptor<CreativeModelsMaker.Result> argumentCaptor = ArgumentCaptor.forClass(CreativeModelsMaker.Result.class);
        verify(mockListener).onCreativeModelReady(argumentCaptor.capture());

        CreativeModelsMaker.Result result = argumentCaptor.getValue();
        assertVastInline(result.creativeModels, false);
    }

    // To test wrappers, we use a mock server to handle the vast wrapper redirect
    @Test
    public void testMakeModelsWrapper() throws Exception {
        String testWrapperFileName = "test_ad_response_vast_wrapper_macro_ad_tag";
        String testInlineFileName = "vast_inline_linear.xml";

        AppInfoManager.setUserAgent("user-agent");

        // Set mock server response as inline vast
        String inlineVastString = ResourceUtils.convertResourceToString(testInlineFileName);
        MockWebServer mockWebServer = new MockWebServer();
        mockWebServer.enqueue(new MockResponse().setResponseCode(200)
                                                .setBody(inlineVastString));

        // Replace vast ad tag macro inside wrapper with mock server URL
        HttpUrl baseUrl = mockWebServer.url("/vast_wrapper");
        String urlString = baseUrl.url().toString();
        String responseString = ResourceUtils.convertResourceToString(testWrapperFileName);
        responseString = responseString.replace("%%VAST_AD_TAG%%", urlString);

        // Set wrapper ad response as parameter for makeModels()
        BaseNetworkTask.GetUrlResult adResponse = new BaseNetworkTask.GetUrlResult();
        adResponse.responseString = responseString;

        List<AdResponseParserBase> parsers = getVastParsers(adResponse);

        AdResponseParserVast rootParser = (AdResponseParserVast) parsers.get(0);
        AdResponseParserVast latestParser = (AdResponseParserVast) parsers.get(1);

        // Execute makeModels()
        CreativeModelsMakerVast creativeModelsMakerVast = new CreativeModelsMakerVast(null, mockListener);
        creativeModelsMakerVast.makeModels(adConfiguration, rootParser, latestParser);

        // Get result
        ArgumentCaptor<CreativeModelsMaker.Result> argumentCaptor = ArgumentCaptor.forClass(CreativeModelsMaker.Result.class);
        verify(mockListener).onCreativeModelReady(argumentCaptor.capture());

        CreativeModelsMaker.Result result = argumentCaptor.getValue();
        VideoCreativeModel model = (VideoCreativeModel) result.creativeModels.get(0);

        // Assert wrapper specific events
        HashMap<VideoAdEvent.Event, ArrayList<String>> videoEventUrls = model.getVideoEventUrls();
        assertEquals("http://myTrackingURL/wrapper/click",
                     videoEventUrls.get(VideoAdEvent.Event.AD_CLICK).get(0));
        videoEventUrls.get(VideoAdEvent.Event.AD_CLICK).remove(0);
        assertEquals("http://myTrackingURL/wrapper/impression",
                     videoEventUrls.get(VideoAdEvent.Event.AD_IMPRESSION).get(0));
        videoEventUrls.get(VideoAdEvent.Event.AD_IMPRESSION).remove(0);
        assertEquals("http://myTrackingURL/wrapper/creativeView",
                     videoEventUrls.get(VideoAdEvent.Event.AD_CREATIVEVIEW).get(0));
        videoEventUrls.get(VideoAdEvent.Event.AD_CREATIVEVIEW).remove(0);

        // Assert inline
        assertVastInline(result.creativeModels, true);

        mockWebServer.shutdown();
    }

    @Test
    public void testNonOptInCompanion() throws Exception {
        String testFileName = "vast_inline_linear.xml";

        BaseNetworkTask.GetUrlResult adResponse = new BaseNetworkTask.GetUrlResult();
        adResponse.responseString = ResourceUtils.convertResourceToString(testFileName);

        CreativeModelsMakerVast creativeModelsMakerVast = new CreativeModelsMakerVast(null, mockListener);

        List<AdResponseParserBase> parsers = getVastParsers(adResponse);

        AdResponseParserVast rootParser = (AdResponseParserVast) parsers.get(0);
        AdResponseParserVast latestParser = (AdResponseParserVast) parsers.get(1);

        // Valid - Inline, non-opt-in
        adConfiguration.setRewarded(false);
        creativeModelsMakerVast.makeModels(adConfiguration, rootParser, latestParser);

        ArgumentCaptor<CreativeModelsMaker.Result> argumentCaptor = ArgumentCaptor.forClass(CreativeModelsMaker.Result.class);
        verify(mockListener).onCreativeModelReady(argumentCaptor.capture());

        CreativeModelsMaker.Result result = argumentCaptor.getValue();

        // Expect only two video creative model, because contains companion ad
        assertEquals(2, result.creativeModels.size());
        assertTrue(result.creativeModels.get(0) instanceof VideoCreativeModel);
    }

    @Test
    public void testRightLimits() throws Exception {
        // Subject initialization
        String testFileName = "vast_inline_linear.xml";

        BaseNetworkTask.GetUrlResult adResponse = new BaseNetworkTask.GetUrlResult();
        adResponse.responseString = ResourceUtils.convertResourceToString(testFileName);

        CreativeModelsMakerVast creativeModelsMakerVast = new CreativeModelsMakerVast(null, mockListener);

        List<AdResponseParserBase> parsers = getVastParsers(adResponse);

        AdResponseParserVast rootParser = (AdResponseParserVast) parsers.get(0);
        AdResponseParserVast latestParser = (AdResponseParserVast) parsers.get(1);

        // Current video duration 96 sec
        adConfiguration.setMaxVideoDuration(100);

        // Run
        creativeModelsMakerVast.makeModels(adConfiguration, rootParser, latestParser);

        // Check
        verify(mockListener).onCreativeModelReady(any());
    }

    @Test
    public void testWrongLimits() throws Exception {
        // Subject initialization
        String testFileName = "vast_inline_linear.xml";

        BaseNetworkTask.GetUrlResult adResponse = new BaseNetworkTask.GetUrlResult();
        adResponse.responseString = ResourceUtils.convertResourceToString(testFileName);

        CreativeModelsMakerVast creativeModelsMakerVast = new CreativeModelsMakerVast(null, mockListener);

        List<AdResponseParserBase> parsers = getVastParsers(adResponse);

        AdResponseParserVast rootParser = (AdResponseParserVast) parsers.get(0);
        AdResponseParserVast latestParser = (AdResponseParserVast) parsers.get(1);

        // Current video duration 96 sec
        adConfiguration.setMaxVideoDuration(90);

        // Run
        creativeModelsMakerVast.makeModels(adConfiguration, rootParser, latestParser);

        // Check
        ArgumentCaptor<AdException> errorMessage = ArgumentCaptor.forClass(AdException.class);
        verify(mockListener).onFailedToLoadAd(errorMessage.capture(), any());

        MatcherAssert.assertThat(
                errorMessage.getValue().getMessage(),
                containsString("Video duration can't be more then ad unit max video duration")
        );
    }

    // An ad may have several Linear creatives. The video and everything that belongs to it come from
    // the first Linear with a media file the SDK can play.
    @Test
    public void testMakeModels_unsupportedLinearBeforeSupportedLinear() throws Exception {
        String xml = vast(inlineAd("1",
                linear("vpaid", "application/javascript", "00:00:10", 720, 1280),
                linear("mp4", "video/mp4", "00:00:15", 1280, 720)
        ));

        CreativeModelsMaker.Result result = makeModels(xml);

        assertEquals(1, result.creativeModels.size());
        VideoCreativeModel videoModel = (VideoCreativeModel) result.creativeModels.get(0);
        assertEquals("https://example.com/mp4.media", videoModel.getMediaUrl());
        assertEquals(1280, videoModel.getWidth());
        assertEquals(720, videoModel.getHeight());
        assertEquals("1280x720", adConfiguration.getInterstitialSize());
        assertEquals(15_000, videoModel.getMediaDuration());
        assertEquals(5_000, videoModel.getSkipOffset());
        assertEquals("https://example.com/mp4/clickThrough", videoModel.getVastClickthroughUrl());
        HashMap<VideoAdEvent.Event, ArrayList<String>> videoEventUrls = videoModel.getVideoEventUrls();
        assertEquals(Arrays.asList("https://example.com/mp4/start"), videoEventUrls.get(VideoAdEvent.Event.AD_START));
        assertEquals(Arrays.asList("https://example.com/mp4/click"), videoEventUrls.get(VideoAdEvent.Event.AD_CLICK));
    }

    @Test
    public void testMakeModels_supportedLinearBeforeUnsupportedLinear() throws Exception {
        String xml = vast(inlineAd("1",
                linear("mp4", "video/mp4", "00:00:15", 640, 480),
                linear("vpaid", "application/javascript", "00:00:10", 640, 480)
        ));

        CreativeModelsMaker.Result result = makeModels(xml);

        VideoCreativeModel videoModel = (VideoCreativeModel) result.creativeModels.get(0);
        assertEquals("https://example.com/mp4.media", videoModel.getMediaUrl());
        assertEquals(15_000, videoModel.getMediaDuration());
        assertEquals(Arrays.asList("https://example.com/mp4/start"), videoModel.getVideoEventUrls().get(VideoAdEvent.Event.AD_START));
    }

    // The media file used to be picked from all the Linear creatives and the duration from the first one.
    @Test
    public void testMakeModels_twoPlayableLinears() throws Exception {
        String xml = vast(inlineAd("1",
                linear("small", "video/mp4", "00:00:15", 640, 480),
                linear("big", "video/mp4", "00:00:30", 1280, 720)
        ));

        CreativeModelsMaker.Result result = makeModels(xml);

        VideoCreativeModel videoModel = (VideoCreativeModel) result.creativeModels.get(0);
        assertEquals("https://example.com/small.media", videoModel.getMediaUrl());
        assertEquals(15_000, videoModel.getMediaDuration());
        assertEquals(Arrays.asList("https://example.com/small/start"), videoModel.getVideoEventUrls().get(VideoAdEvent.Event.AD_START));
    }

    // The same across ads: the first ad has no playable Linear, the second one does.
    // Everything in the models has to come from the ad that gets rendered.
    @Test
    public void testMakeModels_unplayableAdBeforePlayableAd() throws Exception {
        String xml = vast(
                inlineAd("1",
                        linear("vpaid", "application/javascript", "00:00:10", 720, 1280),
                        companion("https://example.com/companion-1.png")
                ),
                inlineAd("2",
                        linear("mp4", "video/mp4", "00:00:15", 1280, 720),
                        companion("https://example.com/companion-2.png")
                )
        );

        CreativeModelsMaker.Result result = makeModels(xml);

        assertEquals(2, result.creativeModels.size());
        VideoCreativeModel videoModel = (VideoCreativeModel) result.creativeModels.get(0);
        assertEquals("https://example.com/mp4.media", videoModel.getMediaUrl());
        assertEquals(1280, videoModel.getWidth());
        assertEquals(720, videoModel.getHeight());
        assertEquals(15_000, videoModel.getMediaDuration());
        assertNotNull(videoModel.getAdVerifications());
        List<Verification> verifications = videoModel.getAdVerifications().getVerifications();
        assertEquals(1, verifications.size());
        assertEquals("vendor-2", verifications.get(0).getVendor());
        assertEquals("https://example.com/verification/2.js", verifications.get(0).getJsResource());
        HashMap<VideoAdEvent.Event, ArrayList<String>> videoEventUrls = videoModel.getVideoEventUrls();
        assertEquals(Arrays.asList("https://example.com/imp/2"), videoEventUrls.get(AD_IMPRESSION));
        assertEquals(Arrays.asList("https://example.com/error/2"), videoEventUrls.get(VideoAdEvent.Event.AD_ERROR));
        assertEquals(Arrays.asList("https://example.com/mp4/start"), videoEventUrls.get(VideoAdEvent.Event.AD_START));

        String endCardHtml = result.creativeModels.get(1).getHtml();
        assertTrue(endCardHtml.contains("https://example.com/companion-2.png"));
        assertFalse(endCardHtml.contains("https://example.com/companion-1.png"));
    }

    // The wrapper keeps contributing its own ad while the second ad of the wrapped response is rendered.
    @Test
    public void testMakeModels_wrapperThenPlayableSecondAd() throws Exception {
        String wrapperXml = vast(wrapperAd("w"));
        String wrappedXml = vast(
                inlineAd("1", linear("vpaid", "application/javascript", "00:00:10", 640, 480)),
                inlineAd("2", linear("mp4", "video/mp4", "00:00:15", 640, 480))
        );
        AdResponseParserVast rootParser = new AdResponseParserVast(wrapperXml);
        AdResponseParserVast latestParser = new AdResponseParserVast(wrappedXml);
        rootParser.setWrapper(latestParser);

        CreativeModelsMaker.Result result = makeModels(rootParser, latestParser);

        VideoCreativeModel videoModel = (VideoCreativeModel) result.creativeModels.get(0);
        assertEquals("https://example.com/mp4.media", videoModel.getMediaUrl());
        assertEquals(15_000, videoModel.getMediaDuration());
        HashMap<VideoAdEvent.Event, ArrayList<String>> videoEventUrls = videoModel.getVideoEventUrls();
        assertEquals(Arrays.asList("https://example.com/imp/w", "https://example.com/imp/2"), videoEventUrls.get(AD_IMPRESSION));
        assertEquals(Arrays.asList("https://example.com/w/start", "https://example.com/mp4/start"), videoEventUrls.get(VideoAdEvent.Event.AD_START));
        assertEquals(Arrays.asList("https://example.com/error/2", "https://example.com/error/w"), videoEventUrls.get(VideoAdEvent.Event.AD_ERROR));
    }

    // The followed Wrapper ad, not the first ad of the wrapper response, contributes its trackers.
    @Test
    public void testMakeModels_wrapperAdAfterInlineAd() throws Exception {
        String wrapperXml = vast(
                inlineAd("0", linear("other", "video/mp4", "00:00:10", 640, 480)),
                wrapperAd("w")
        );
        String wrappedXml = vast(inlineAd("1", linear("mp4", "video/mp4", "00:00:15", 640, 480)));
        AdResponseParserVast rootParser = new AdResponseParserVast(wrapperXml);
        AdResponseParserVast latestParser = new AdResponseParserVast(wrappedXml);
        rootParser.setWrapper(latestParser);

        CreativeModelsMaker.Result result = makeModels(rootParser, latestParser);

        VideoCreativeModel videoModel = (VideoCreativeModel) result.creativeModels.get(0);
        assertEquals("https://example.com/mp4.media", videoModel.getMediaUrl());
        HashMap<VideoAdEvent.Event, ArrayList<String>> videoEventUrls = videoModel.getVideoEventUrls();
        assertEquals(Arrays.asList("https://example.com/imp/w", "https://example.com/imp/1"), videoEventUrls.get(AD_IMPRESSION));
        assertEquals(Arrays.asList("https://example.com/w/start", "https://example.com/mp4/start"), videoEventUrls.get(VideoAdEvent.Event.AD_START));
        assertEquals(Arrays.asList("https://example.com/error/1", "https://example.com/error/w"), videoEventUrls.get(VideoAdEvent.Event.AD_ERROR));
    }

    @Test
    public void testMakeModels_wrapperAndInlineVerifications() throws Exception {
        AdResponseParserVast rootParser = new AdResponseParserVast(vast(wrapperAd("w")));
        AdResponseParserVast latestParser = new AdResponseParserVast(vast(
                inlineAd("1", linear("mp4", "video/mp4", "00:00:15", 640, 480))
        ));
        rootParser.setWrapper(latestParser);

        CreativeModelsMaker.Result result = makeModels(rootParser, latestParser);

        VideoCreativeModel videoModel = (VideoCreativeModel) result.creativeModels.get(0);
        assertEquals(Arrays.asList("vendor-w", "vendor-1"), getVerificationVendors(videoModel));
        assertEquals("https://example.com/verification/w.js",
                     videoModel.getAdVerifications().getVerifications().get(0).getJsResource());
    }

    // Only the followed Wrapper and the played InLine contribute, neither of them ad 0.
    @Test
    public void testMakeModels_verificationsOfFollowedWrapperAndPlayedAd() throws Exception {
        AdResponseParserVast rootParser = new AdResponseParserVast(vast(
                inlineAd("0", linear("other", "video/mp4", "00:00:10", 640, 480)),
                wrapperAd("w")
        ));
        AdResponseParserVast latestParser = new AdResponseParserVast(vast(
                inlineAd("1", linear("vpaid", "application/javascript", "00:00:10", 640, 480)),
                inlineAd("2", linear("mp4", "video/mp4", "00:00:15", 640, 480))
        ));
        rootParser.setWrapper(latestParser);

        CreativeModelsMaker.Result result = makeModels(rootParser, latestParser);

        VideoCreativeModel videoModel = (VideoCreativeModel) result.creativeModels.get(0);
        assertEquals("https://example.com/mp4.media", videoModel.getMediaUrl());
        assertEquals(Arrays.asList("vendor-w", "vendor-2"), getVerificationVendors(videoModel));
    }

    // VAST does not mandate the creative order, so the size has to come from the media file that is played.
    @Test
    public void testMakeModels_companionBeforeLinear() throws Exception {
        String xml = vast(inlineAd("1",
                companion("https://example.com/companion-1.png"),
                linear("mp4", "video/mp4", "00:00:15", 1280, 720)
        ));

        CreativeModelsMaker.Result result = makeModels(xml);

        VideoCreativeModel videoModel = (VideoCreativeModel) result.creativeModels.get(0);
        assertEquals("https://example.com/mp4.media", videoModel.getMediaUrl());
        assertEquals(1280, videoModel.getWidth());
        assertEquals(720, videoModel.getHeight());
    }

    // Without a playable Linear the load fails right away, and the Error URIs are requested with code 403.
    @Test
    public void testMakeModels_noSupportedMedia() throws Exception {
        TrackingManager mockTrackingManager = mock(TrackingManager.class);
        WhiteBox.setStaticVariableTo(TrackingManager.class, "sInstance", mockTrackingManager);
        String xml = vast(
                inlineAd("1", linear("vpaid", "application/javascript", "00:00:10", 640, 480)),
                inlineAd("2", linear("flv", "video/x-flv", "00:00:15", 640, 480))
        ).replace("https://example.com/error/1", "https://example.com/error/1?code=[ERRORCODE]");
        AdResponseParserVast parser = new AdResponseParserVast(xml);

        new CreativeModelsMakerVast(null, mockListener).makeModels(adConfiguration, parser, parser);

        ArgumentCaptor<AdException> exceptionCaptor = ArgumentCaptor.forClass(AdException.class);
        verify(mockListener).onFailedToLoadAd(exceptionCaptor.capture(), any());
        verify(mockListener, never()).onCreativeModelReady(any());
        MatcherAssert.assertThat(exceptionCaptor.getValue().getMessage(), containsString(VASTErrorCodes.NO_SUPPORTED_MEDIA_ERROR.toString()));
        verify(mockTrackingManager).fireEventTrackingURLs(Arrays.asList("https://example.com/error/1?code=403"));
    }

    // After a fallbackOnNoAd Wrapper led to no ad, the extractor ends the chain at the response that contains it
    // and the InLine ad next to it is played. The Wrapper ad's trackers are not used.
    @Test
    public void testMakeModels_fallbackResponse_playsInLineAd() throws Exception {
        String xml = vast(wrapperAd("w"), inlineAd("2", linear("mp4", "video/mp4", "00:00:15", 640, 480)));

        CreativeModelsMaker.Result result = makeModels(xml);

        VideoCreativeModel videoModel = (VideoCreativeModel) result.creativeModels.get(0);
        assertEquals("https://example.com/mp4.media", videoModel.getMediaUrl());
        assertEquals(15_000, videoModel.getMediaDuration());
        HashMap<VideoAdEvent.Event, ArrayList<String>> videoEventUrls = videoModel.getVideoEventUrls();
        assertEquals(Arrays.asList("https://example.com/imp/2"), videoEventUrls.get(AD_IMPRESSION));
        assertEquals(Arrays.asList("https://example.com/mp4/start"), videoEventUrls.get(VideoAdEvent.Event.AD_START));
        assertEquals(Arrays.asList("https://example.com/error/2"), videoEventUrls.get(VideoAdEvent.Event.AD_ERROR));
    }

    // The same without a playable Linear: 403 goes to the InLine ad, not to the Wrapper ad before it.
    @Test
    public void testMakeModels_fallbackResponseWithoutSupportedMedia_reportsInLineAd() throws Exception {
        TrackingManager mockTrackingManager = mock(TrackingManager.class);
        WhiteBox.setStaticVariableTo(TrackingManager.class, "sInstance", mockTrackingManager);
        AdResponseParserVast parser = new AdResponseParserVast(
                vast(wrapperAd("w"), inlineAd("2", linear("vpaid", "application/javascript", "00:00:10", 640, 480))));

        new CreativeModelsMakerVast(null, mockListener).makeModels(adConfiguration, parser, parser);

        verify(mockListener).onFailedToLoadAd(any(AdException.class), any());
        verify(mockTrackingManager).fireEventTrackingURLs(Arrays.asList("https://example.com/error/2"));
    }

    @Test
    public void testMakeModels_linearWithoutDuration() throws Exception {
        String xml = vast(inlineAd("1", linear("mp4", "video/mp4", null, 640, 480)));
        AdResponseParserVast parser = new AdResponseParserVast(xml);

        new CreativeModelsMakerVast(null, mockListener).makeModels(adConfiguration, parser, parser);

        ArgumentCaptor<AdException> exceptionCaptor = ArgumentCaptor.forClass(AdException.class);
        verify(mockListener).onFailedToLoadAd(exceptionCaptor.capture(), any());
        verify(mockListener, never()).onCreativeModelReady(any());
        MatcherAssert.assertThat(exceptionCaptor.getValue().getMessage(), containsString("the Linear creative has no Duration"));
    }

    // An empty <Duration> still loads, as on master: the duration is unknown (-1).
    @Test
    public void testMakeModels_linearWithEmptyDuration() throws Exception {
        for (String emptyDuration : Arrays.asList("<Duration></Duration>", "<Duration/>", "<Duration>  </Duration>")) {
            String xml = vast(inlineAd("1", linear("mp4", "video/mp4", "00:00:15", 640, 480)))
                    .replace("<Duration>00:00:15</Duration>", emptyDuration);
            reset(mockListener);

            CreativeModelsMaker.Result result = makeModels(xml);

            VideoCreativeModel videoModel = (VideoCreativeModel) result.creativeModels.get(0);
            assertEquals(emptyDuration, "https://example.com/mp4.media", videoModel.getMediaUrl());
            assertEquals(emptyDuration, -1, videoModel.getMediaDuration());
        }
    }

    // Linear tracking events

    @Test
    public void testMakeModels_skipOffset() throws Exception {
        assertEquals(5_000, makeVideoModel(trackedLinear("00:00:05", "00:00:20", null, "")).getSkipOffset());
        assertEquals(5_500, makeVideoModel(trackedLinear("00:00:05.500", "00:00:20", null, "")).getSkipOffset());
        // A percentage of the duration failed to parse, which made the ad skippable at once.
        assertEquals(5_000, makeVideoModel(trackedLinear("25%", "00:00:20", null, "")).getSkipOffset());
        assertEquals(-1, makeVideoModel(trackedLinear("abc%", "00:00:20", null, "")).getSkipOffset());
        assertEquals(-1, makeVideoModel(trackedLinear(null, "00:00:20", null, "")).getSkipOffset());
    }

    @Test
    public void testMakeModels_durationWithMilliseconds() throws Exception {
        assertEquals(15_500, makeVideoModel(trackedLinear(null, "00:00:15.500", null, "")).getMediaDuration());
    }

    @Test
    public void testMakeModels_skipAndCloseLinearTrackers() throws Exception {
        VideoCreativeModel videoModel = makeVideoModel(trackedLinear(null, "00:00:20", null,
                tracking("skip", null, "https://example.com/skip")
                + tracking("close", null, "https://example.com/close")
                + tracking("closeLinear", null, "https://example.com/closeLinear")));

        HashMap<VideoAdEvent.Event, ArrayList<String>> videoEventUrls = videoModel.getVideoEventUrls();
        assertEquals(Arrays.asList("https://example.com/skip"), videoEventUrls.get(VideoAdEvent.Event.AD_SKIP));
        // VAST 3.0 lists close for Linear creatives next to closeLinear, so both are requested.
        assertEquals(
                Arrays.asList("https://example.com/closeLinear", "https://example.com/close"),
                videoEventUrls.get(VideoAdEvent.Event.AD_CLOSELINEAR)
        );
    }

    @Test
    public void testMakeModels_urlUnderCloseAndCloseLinearIsRequestedOnce() throws Exception {
        VideoCreativeModel videoModel = makeVideoModel(trackedLinear(null, "00:00:20", null,
                tracking("close", null, "https://example.com/close")
                + tracking("closeLinear", null, "https://example.com/close")));

        assertEquals(
                Arrays.asList("https://example.com/close"),
                videoModel.getVideoEventUrls().get(VideoAdEvent.Event.AD_CLOSELINEAR)
        );
    }

    // The URLs of the Wrapper, then those of the InLine ad it led to.
    @Test
    public void testMakeModels_skipAndCloseLinearTrackersOfWrapperAndInlineAd() throws Exception {
        String wrapperXml = vast(wrapperAdWithLinear("w",
                tracking("skip", null, "https://example.com/skip/wrapper")
                + tracking("closeLinear", null, "https://example.com/closeLinear/wrapper"),
                null));
        String inlineXml = vast(inlineAd("1", trackedLinear(null, "00:00:20", null,
                tracking("skip", null, "https://example.com/skip/inline")
                + tracking("closeLinear", null, "https://example.com/closeLinear/inline"))));
        AdResponseParserVast rootParser = new AdResponseParserVast(wrapperXml);
        AdResponseParserVast latestParser = new AdResponseParserVast(inlineXml);
        rootParser.setWrapper(latestParser);

        VideoCreativeModel videoModel = (VideoCreativeModel) makeModels(rootParser, latestParser).creativeModels.get(0);

        HashMap<VideoAdEvent.Event, ArrayList<String>> videoEventUrls = videoModel.getVideoEventUrls();
        assertEquals(
                Arrays.asList("https://example.com/skip/wrapper", "https://example.com/skip/inline"),
                videoEventUrls.get(VideoAdEvent.Event.AD_SKIP)
        );
        assertEquals(
                Arrays.asList("https://example.com/closeLinear/wrapper", "https://example.com/closeLinear/inline"),
                videoEventUrls.get(VideoAdEvent.Event.AD_CLOSELINEAR)
        );
    }

    // VAST 4.3, section 3.14.3: a percentage of an unknown duration may be ignored. It was 0 ms.
    @Test
    public void testMakeModels_percentagesOfZeroDuration() throws Exception {
        VideoCreativeModel videoModel = makeVideoModel(trackedLinear("25%", "00:00:00", null,
                tracking("progress", "50%", "https://example.com/progress/half")
                + tracking("progress", "00:00:00", "https://example.com/progress/start")));

        assertEquals(-1, videoModel.getSkipOffset());
        assertEquals(1, videoModel.getProgressTrackers().size());
        assertEquals("https://example.com/progress/start", videoModel.getProgressTrackers().get(0).getUrl());
    }

    // VAST 2.0 has no closeLinear: it reports the close of a Linear creative as close.
    @Test
    public void testMakeModels_vast2CloseTracker() throws Exception {
        VideoCreativeModel videoModel = makeVideoModel(trackedLinear(null, "00:00:20", null,
                tracking("close", null, "https://example.com/close")));

        assertEquals(
                Arrays.asList("https://example.com/close"),
                videoModel.getVideoEventUrls().get(VideoAdEvent.Event.AD_CLOSELINEAR)
        );
    }

    // Offsets in milliseconds, ordered by offset. Trackers with the same offset keep the order of the wrapper chain,
    // from the Wrapper to the InLine ad. A tracker without an offset is left out.
    @Test
    public void testMakeModels_progressTrackersOfWrapperAndInlineAd() throws Exception {
        String wrapperXml = vast(wrapperAdWithLinear("w",
                tracking("progress", "25%", "https://example.com/progress/wrapper-25")
                + tracking("progress", "00:00:10.000", "https://example.com/progress/wrapper-10s"),
                null));
        String inlineXml = vast(inlineAd("1", trackedLinear(null, "00:00:20", null,
                tracking("progress", "100%", "https://example.com/progress/inline-100")
                + tracking("progress", "50%", "https://example.com/progress/inline-50")
                + tracking("progress", "00:00:05", "https://example.com/progress/inline-5s")
                + tracking("progress", null, "https://example.com/progress/inline-no-offset"))));
        AdResponseParserVast rootParser = new AdResponseParserVast(wrapperXml);
        AdResponseParserVast latestParser = new AdResponseParserVast(inlineXml);
        rootParser.setWrapper(latestParser);

        VideoCreativeModel videoModel = (VideoCreativeModel) makeModels(rootParser, latestParser).creativeModels.get(0);

        List<Long> offsets = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        for (VideoCreativeModel.ProgressTracker tracker : videoModel.getProgressTrackers()) {
            offsets.add(tracker.getOffsetMillis());
            urls.add(tracker.getUrl());
        }
        assertEquals(Arrays.asList(5_000L, 5_000L, 10_000L, 10_000L, 20_000L), offsets);
        assertEquals(Arrays.asList(
                "https://example.com/progress/wrapper-25",
                "https://example.com/progress/inline-5s",
                "https://example.com/progress/wrapper-10s",
                "https://example.com/progress/inline-50",
                "https://example.com/progress/inline-100"
        ), urls);
    }

    // ClickThrough

    // An InLine ad without a ClickThrough takes the one of the closest Wrapper (VAST 4.3, section 2.3.5.2).
    @Test
    public void testMakeModels_clickThroughOfClosestWrapper() throws Exception {
        AdResponseParserVast outerWrapper = new AdResponseParserVast(vast(wrapperAdWithLinear("outer", "", "https://example.com/click/outer")));
        AdResponseParserVast innerWrapper = new AdResponseParserVast(vast(wrapperAdWithLinear("inner", "", "https://example.com/click/inner")));
        AdResponseParserVast inline = new AdResponseParserVast(vast(inlineAd("1", trackedLinear(null, "00:00:20", null, ""))));
        outerWrapper.setWrapper(innerWrapper);
        innerWrapper.setWrapper(inline);

        VideoCreativeModel videoModel = (VideoCreativeModel) makeModels(outerWrapper, inline).creativeModels.get(0);

        assertEquals("https://example.com/click/inner", videoModel.getVastClickthroughUrl());
    }

    @Test
    public void testMakeModels_inlineClickThroughWinsOverWrapper() throws Exception {
        AdResponseParserVast wrapper = new AdResponseParserVast(vast(wrapperAdWithLinear("w", "", "https://example.com/click/wrapper")));
        AdResponseParserVast inline = new AdResponseParserVast(vast(inlineAd("1",
                trackedLinear(null, "00:00:20", "https://example.com/click/inline", ""))));
        wrapper.setWrapper(inline);

        VideoCreativeModel videoModel = (VideoCreativeModel) makeModels(wrapper, inline).creativeModels.get(0);

        assertEquals("https://example.com/click/inline", videoModel.getVastClickthroughUrl());
    }

    private VideoCreativeModel makeVideoModel(String linear) throws Exception {
        reset(mockListener);
        return (VideoCreativeModel) makeModels(vast(inlineAd("1", linear))).creativeModels.get(0);
    }

    private CreativeModelsMaker.Result makeModels(String inlineXml) throws Exception {
        AdResponseParserVast parser = new AdResponseParserVast(inlineXml);
        return makeModels(parser, parser);
    }

    private CreativeModelsMaker.Result makeModels(AdResponseParserVast rootParser, AdResponseParserVast latestParser) {
        new CreativeModelsMakerVast(null, mockListener).makeModels(adConfiguration, rootParser, latestParser);

        ArgumentCaptor<CreativeModelsMaker.Result> argumentCaptor = ArgumentCaptor.forClass(CreativeModelsMaker.Result.class);
        verify(mockListener).onCreativeModelReady(argumentCaptor.capture());
        return argumentCaptor.getValue();
    }

    private static List<String> getVerificationVendors(VideoCreativeModel videoModel) {
        assertNotNull(videoModel.getAdVerifications());
        List<String> vendors = new ArrayList<>();
        for (Verification verification : videoModel.getAdVerifications().getVerifications()) {
            vendors.add(verification.getVendor());
        }
        return vendors;
    }

    private static String vast(String... ads) {
        return "<VAST version=\"3.0\">" + String.join("", ads) + "</VAST>";
    }

    private static String inlineAd(String id, String... creatives) {
        return "<Ad id=\"" + id + "\"><InLine><AdSystem>test</AdSystem><AdTitle>t</AdTitle>"
               + "<Error><![CDATA[https://example.com/error/" + id + "]]></Error>"
               + "<Impression><![CDATA[https://example.com/imp/" + id + "]]></Impression>"
               + "<AdVerifications><Verification vendor=\"vendor-" + id + "\">"
               + "<JavaScriptResource apiFramework=\"omid\"><![CDATA[https://example.com/verification/" + id + ".js]]></JavaScriptResource>"
               + "</Verification></AdVerifications>"
               + "<Creatives>" + String.join("", creatives) + "</Creatives>"
               + "</InLine></Ad>";
    }

    private static String wrapperAd(String id) {
        return "<Ad id=\"" + id + "\"><Wrapper><AdSystem>test</AdSystem>"
               + "<VASTAdTagURI><![CDATA[https://example.com/wrapped]]></VASTAdTagURI>"
               + "<Error><![CDATA[https://example.com/error/" + id + "]]></Error>"
               + "<Impression><![CDATA[https://example.com/imp/" + id + "]]></Impression>"
               + "<AdVerifications><Verification vendor=\"vendor-" + id + "\">"
               + "<JavaScriptResource apiFramework=\"omid\"><![CDATA[https://example.com/verification/" + id + ".js]]></JavaScriptResource>"
               + "</Verification></AdVerifications>"
               + "<Creatives><Creative><Linear><TrackingEvents>"
               + "<Tracking event=\"start\"><![CDATA[https://example.com/" + id + "/start]]></Tracking>"
               + "</TrackingEvents></Linear></Creative></Creatives>"
               + "</Wrapper></Ad>";
    }

    // Every URL of the creative starts with https://example.com/<name>, so the tests can tell where it came from.
    // A null duration leaves out the Duration element.
    private static String linear(String name, String mimeType, String duration, int width, int height) {
        String base = "https://example.com/" + name;
        return "<Creative><Linear skipoffset=\"00:00:05\">"
               + (duration != null ? "<Duration>" + duration + "</Duration>" : "")
               + "<TrackingEvents><Tracking event=\"start\"><![CDATA[" + base + "/start]]></Tracking></TrackingEvents>"
               + "<VideoClicks>"
               + "<ClickThrough><![CDATA[" + base + "/clickThrough]]></ClickThrough>"
               + "<ClickTracking><![CDATA[" + base + "/click]]></ClickTracking>"
               + "</VideoClicks>"
               + "<MediaFiles><MediaFile delivery=\"progressive\" type=\"" + mimeType + "\" width=\"" + width + "\" height=\"" + height + "\">"
               + "<![CDATA[" + base + ".media]]></MediaFile></MediaFiles>"
               + "</Linear></Creative>";
    }

    // A Linear creative with the given skipoffset, ClickThrough and trackers; a null skipoffset or ClickThrough
    // leaves it out.
    private static String trackedLinear(String skipOffset, String duration, String clickThrough, String trackingEvents) {
        return "<Creative><Linear" + (skipOffset != null ? " skipoffset=\"" + skipOffset + "\"" : "") + ">"
               + "<Duration>" + duration + "</Duration>"
               + "<TrackingEvents>" + trackingEvents + "</TrackingEvents>"
               + (clickThrough != null ? "<VideoClicks><ClickThrough><![CDATA[" + clickThrough + "]]></ClickThrough></VideoClicks>" : "")
               + "<MediaFiles><MediaFile delivery=\"progressive\" type=\"video/mp4\" width=\"640\" height=\"480\">"
               + "<![CDATA[https://example.com/video.media]]></MediaFile></MediaFiles>"
               + "</Linear></Creative>";
    }

    private static String tracking(String event, String offset, String url) {
        return "<Tracking event=\"" + event + "\"" + (offset != null ? " offset=\"" + offset + "\"" : "") + ">"
               + "<![CDATA[" + url + "]]></Tracking>";
    }

    // A Wrapper whose Linear creative adds trackers to, or a ClickThrough for, the ad it leads to.
    private static String wrapperAdWithLinear(String id, String trackingEvents, String clickThrough) {
        return "<Ad id=\"" + id + "\"><Wrapper><AdSystem>test</AdSystem>"
               + "<VASTAdTagURI><![CDATA[https://example.com/wrapped]]></VASTAdTagURI>"
               + "<Impression><![CDATA[https://example.com/imp/" + id + "]]></Impression>"
               + "<Creatives><Creative><Linear><TrackingEvents>" + trackingEvents + "</TrackingEvents>"
               + (clickThrough != null ? "<VideoClicks><ClickThrough><![CDATA[" + clickThrough + "]]></ClickThrough></VideoClicks>" : "")
               + "</Linear></Creative></Creatives>"
               + "</Wrapper></Ad>";
    }

    private static String companion(String imageUrl) {
        return "<Creative><CompanionAds><Companion width=\"300\" height=\"250\">"
               + "<StaticResource creativeType=\"image/png\"><![CDATA[" + imageUrl + "]]></StaticResource>"
               + "<CompanionClickThrough><![CDATA[https://example.com/companion/click]]></CompanionClickThrough>"
               + "</Companion></CompanionAds></Creative>";
    }

    private List<AdResponseParserBase> getVastParsers(BaseNetworkTask.GetUrlResult adResponse) throws NoSuchFieldException, IllegalAccessException {

        final VastParserExtractor.Listener mockListener = mock(VastParserExtractor.Listener.class);
        VastParserExtractor parserExtractor = new VastParserExtractor(mockListener);

        AsyncVastLoader asyncVastLoader = spy(new AsyncVastLoader());

        Field requesterVastField = VastParserExtractor.class.getDeclaredField("asyncVastLoader");
        requesterVastField.setAccessible(true);
        requesterVastField.set(parserExtractor, asyncVastLoader);

        parserExtractor.extract(adResponse.responseString);

        ArgumentCaptor<VastExtractorResult> varArgsCapture = ArgumentCaptor.forClass(VastExtractorResult.class);
        verify(mockListener).onResult(varArgsCapture.capture());

        final AdResponseParserBase[] vastResponseParserArray = varArgsCapture.getValue().getVastResponseParserArray();
        return Arrays.asList(vastResponseParserArray);
    }

    private void assertVastInline(List<CreativeModel> creativeModels, boolean isWrapper) {
        VideoCreativeModel videoModel = (VideoCreativeModel) creativeModels.get(0);

        assertEquals("http://i-cdn.prebid.com/5a7/5a731840-5ae7-4dca-ba66-6e959bb763e2/be2/be2cf3b2cf0648e0aa46c7c09afaf3f4.mp4",
                     videoModel.getMediaUrl());
        assertEquals(Utils.getMsFrom("00:01:36"), videoModel.getMediaDuration());
        assertEquals(
                "http://oxv4support-d3.prebidenterprise.com/v/1.0/rc?did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                videoModel.getVastClickthroughUrl()
        );
        assertEquals(adConfiguration, videoModel.getAdConfiguration());
        assertEquals(CreativeModelsMakerVast.VIDEO_CREATIVE_TAG, videoModel.getName());

        HashMap<VideoAdEvent.Event, ArrayList<String>> videoEventUrls = videoModel.getVideoEventUrls();
        // The InLine ad's Error URI, then the Wrapper's
        List<String> expectedErrorUrls = isWrapper
                                         ? Arrays.asList("http://myErrorURL/error", "http://myErrorURL/wrapper/error")
                                         : Arrays.asList("http://myErrorURL/error");
        assertEquals(expectedErrorUrls, videoEventUrls.get(VideoAdEvent.Event.AD_ERROR));
        assertEquals("http://myTrackingURL/click1",
                     videoEventUrls.get(VideoAdEvent.Event.AD_CLICK).get(0));
        assertEquals("http://myTrackingURL/click2",
                     videoEventUrls.get(VideoAdEvent.Event.AD_CLICK).get(1));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=unmute&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_UNMUTE).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=expand&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_EXPAND).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=creativeView&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_CREATIVEVIEW).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=close&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_CLOSE).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=acceptInvitation&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_ACCEPTINVITATION).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=complete&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_COMPLETE).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=mute&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_MUTE).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=pause&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_PAUSE).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=midpoint&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_MIDPOINT).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=start&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_START).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=resume&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_RESUME).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=thirdQuartile&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_THIRDQUARTILE).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=fullscreen&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_FULLSCREEN).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=collapse&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_COLLAPSE).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=firstQuartile&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_FIRSTQUARTILE).get(0));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/ri?did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(AD_IMPRESSION).get(0));
        assertEquals("http://myTrackingURL/anotherImpression",
                     videoEventUrls.get(AD_IMPRESSION).get(1));
        assertEquals("http://oxv4support-d3.prebidenterprise.com/v/1.0/rv?t=rewind&did.adid=2c544905-f613-46ac-95f4-7d81e8fc3505&ts=1fHU9MXxyaWQ9MmVkNDBjOGYtNjA4YS00ZDY5LWIyNzMtMDBjYWZiNjEyMWQ0fHJ0PTE0MzM4MDQ5Mjd8YXVpZD01MzcwNzQzNzN8YXVtPURNSUQuTElORUFSVklERU98c2lkPTUzNzA2NDIxMXxwdWI9NTM3MDcxNzg3fHBjPVVTRHxyYWlkPTVlOTk0N2E1LWM5YzItNDNjZi1hZTY3LTMzMjZjNWU2N2IwYnxhaWQ9NTM3MTI5MDI1fHQ9M3xhcz02NDB4MzYwfGxpZD01MzcxMDYzNzR8b2lkPTUzNzA4ODg4NnxwPTEwMDB8cHI9MTAwMHxhZHY9NTM3MDcxNzgyfGFjPVVTRHxwbT1QUklDSU5HLkNQTXxibT1CVVlJTkcuTk9OR1VBUkFOVEVFRHx1cj1XUTVDVHpydG51",
                     videoEventUrls.get(VideoAdEvent.Event.AD_REWIND).get(0));

        CreativeModel endCardModel = creativeModels.get(1);

        assertEquals("http://www.tremormedia.com", endCardModel.getClickUrl());

        HashMap<TrackingEvent.Events, ArrayList<String>> trackingURLs = endCardModel.trackingURLs;
        assertEquals("http://www.CompanionClickTracking.com",
                     trackingURLs.get(TrackingEvent.Events.CLICK).get(0));
        assertEquals("http://myTrackingURL/firstCompanionCreativeView",
                     trackingURLs.get(TrackingEvent.Events.IMPRESSION).get(0));
    }
}