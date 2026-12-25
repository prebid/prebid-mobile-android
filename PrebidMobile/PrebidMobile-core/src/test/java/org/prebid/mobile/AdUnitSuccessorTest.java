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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.data.AdUnitFormat;
import org.prebid.mobile.api.data.BidInfo;
import org.prebid.mobile.api.original.OnFetchDemandResult;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.reflection.AdUnitReflection;
import org.prebid.mobile.reflection.Reflection;
import org.prebid.mobile.reflection.sdk.PrebidMobileReflection;
import org.prebid.mobile.rendering.bidding.loader.BidLoader;
import org.prebid.mobile.rendering.models.AdPosition;
import org.prebid.mobile.rendering.networking.BaseNetworkTask;
import org.prebid.mobile.rendering.networking.ResponseHandler;
import org.prebid.mobile.rendering.sdk.PrebidContextHolder;
import org.prebid.mobile.rendering.utils.helpers.RefreshTimerTask;
import org.prebid.mobile.test.utils.ResourceUtils;
import org.prebid.mobile.test.utils.WhiteBox;
import org.prebid.mobile.testutils.BaseSetup;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = BaseSetup.testSDK)
public class AdUnitSuccessorTest {

    @Mock
    BidLoader mockBidLoader;

    String testConfigId = "123456";
    int width = 320;
    int height = 50;

    @Before
    public void setup() {
        MockitoAnnotations.openMocks(this);
    }

    @Test
    public void testAutoRefresh() {
        AdUnit adUnit = new BannerAdUnit(testConfigId, width, height);
        AdUnitReflection.setBidLoader(adUnit, mockBidLoader);

        adUnit.resumeAutoRefresh();
        verify(mockBidLoader).resumeRefresh();

        adUnit.stopAutoRefresh();
        verify(mockBidLoader).stopRefresh();
    }

    @Test
    public void testFetchDemandAgainStopsRefreshOfThePreviousLoader() {
        withFetchDemandPreconditions(() -> {
            AdUnit adUnit = new BannerAdUnit(testConfigId, width, height);
            adUnit.setAutoRefreshInterval(30);
            AdUnitReflection.setBidLoader(adUnit, mockBidLoader);
            when(mockBidLoader.isLoading()).thenReturn(true);

            adUnit.fetchDemand(bidInfo -> {});

            assertNotSame("fetchDemand() must replace the loader", mockBidLoader, AdUnitReflection.getBidLoader(adUnit));
            // Only the latest fetch may drive auto refresh. The previous loader keeps a response
            // that is still in flight, so it is not destroyed, but it must not refresh again.
            verify(mockBidLoader).stopRefresh();
            verify(mockBidLoader, never()).destroy();
        });
    }

    @Test
    public void testFetchDemandAgainDestroysThePreviousLoaderWithNothingInFlight() {
        withFetchDemandPreconditions(() -> {
            AdUnit adUnit = new BannerAdUnit(testConfigId, width, height);
            adUnit.setAutoRefreshInterval(30);
            AdUnitReflection.setBidLoader(adUnit, mockBidLoader);
            when(mockBidLoader.isLoading()).thenReturn(false);

            adUnit.fetchDemand(bidInfo -> {});

            // It has no response to deliver, so the ad unit doesn't keep it.
            verify(mockBidLoader).destroy();
        });
    }

    @Test
    public void testDestroyCancelsTheRequestOfAnEarlierFetchStillInFlight() {
        withFetchDemandPreconditions(() -> {
            AdUnit adUnit = new BannerAdUnit(testConfigId, width, height);
            OnFetchDemandResult firstListener = mock(OnFetchDemandResult.class);
            adUnit.fetchDemand(firstListener);
            BidLoader firstBidLoader = AdUnitReflection.getBidLoader(adUnit);
            startRequest(firstBidLoader);

            adUnit.fetchDemand(bidInfo -> {});
            adUnit.destroy();
            deliverResponse(firstBidLoader);

            // Only the result of the first load, which the uninitialized SDK ended at once
            verify(firstListener, times(1)).onComplete(any());
        });
    }

    @Test
    public void testResponseOfAnEarlierFetchStillInFlightGoesToItsOwnAdObject() {
        withFetchDemandPreconditions(() -> {
            AdUnit adUnit = new BannerAdUnit(testConfigId, width, height);
            HashMap<String, String> firstAdObject = new HashMap<>();
            HashMap<String, String> secondAdObject = new HashMap<>();
            OnCompleteListener firstListener = mock(OnCompleteListener.class);
            adUnit.fetchDemand(firstAdObject, firstListener);
            BidLoader firstBidLoader = AdUnitReflection.getBidLoader(adUnit);
            startRequest(firstBidLoader);

            adUnit.fetchDemand(secondAdObject, resultCode -> {});
            deliverResponse(firstBidLoader);

            verify(firstListener).onComplete(ResultCode.SUCCESS);
            assertEquals("value3", firstAdObject.get("hb_cache_id"));
            assertTrue("The earlier bid must not reach the newer ad object", secondAdObject.isEmpty());
        });
    }

    @Test
    public void testFetchDemandTwiceThenDestroyLeavesNoRefreshRunning() {
        withFetchDemandPreconditions(() -> {
            AdUnit adUnit = new BannerAdUnit(testConfigId, width, height);
            adUnit.setAutoRefreshInterval(30);
            OnFetchDemandResult firstListener = mock(OnFetchDemandResult.class);
            OnFetchDemandResult secondListener = mock(OnFetchDemandResult.class);

            // Real loaders: with the SDK uninitialized each load fails at once and, like any
            // finished load, schedules the next refresh, so the timers run without a network.
            adUnit.fetchDemand(firstListener);
            adUnit.fetchDemand(secondListener);
            adUnit.destroy();
            ShadowLooper.idleMainLooper(3 * 30, TimeUnit.SECONDS);

            // Each listener heard only its own fetch: no loader refreshed after destroy().
            verify(firstListener, times(1)).onComplete(any());
            verify(secondListener, times(1)).onComplete(any());
        });
    }

    @Test
    public void testStopAutoRefreshDuringRequestIsNotUndoneByTheResponse() {
        withFetchDemandPreconditions(() -> {
            AdUnit adUnit = new BannerAdUnit(testConfigId, width, height);
            adUnit.setAutoRefreshInterval(30);
            OnFetchDemandResult listener = mock(OnFetchDemandResult.class);
            adUnit.fetchDemand(listener);
            BidLoader bidLoader = AdUnitReflection.getBidLoader(adUnit);
            RefreshTimerTask mockTimerTask = mock(RefreshTimerTask.class);
            WhiteBox.setInternalState(bidLoader, "refreshTimerTask", mockTimerTask);
            startRequest(bidLoader);

            // The app stops refresh while the bid request is still in flight
            adUnit.stopAutoRefresh();
            deliverResponse(bidLoader);

            ArgumentCaptor<BidInfo> bidInfo = ArgumentCaptor.forClass(BidInfo.class);
            verify(listener, times(2)).onComplete(bidInfo.capture());
            assertEquals("The response still reaches the app", ResultCode.SUCCESS, bidInfo.getValue().getResultCode());
            verify(mockTimerTask, never()).scheduleRefreshTask(anyInt());
        });
    }

    // The uninitialized SDK ends each load at once. Puts a bid request in flight again, or the
    // loader drops a response delivered afterwards.
    private static void startRequest(BidLoader bidLoader) {
        WhiteBox.setInternalState(bidLoader, "currentlyLoading", new AtomicBoolean(true));
    }

    private static void deliverResponse(BidLoader bidLoader) {
        BaseNetworkTask.GetUrlResult result = new BaseNetworkTask.GetUrlResult();
        result.responseString = ResourceUtils.convertResourceToString("BidResponseTest/keywords_all_with_cache_id.json");
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        responseHandler.onResponse(result);
    }

    // Satisfies the checks at the start of fetchDemand(). The SDK stays uninitialized, so the
    // loader that fetchDemand() creates never sends a real request.
    private void withFetchDemandPreconditions(Runnable body) {
        Host previousHost = PrebidMobile.getPrebidServerHost();
        PrebidMobileReflection.setFlagsThatSdkIsNotInitialized();
        PrebidMobileReflection.setHost("https://prebid.test/openrtb2/auction");
        PrebidMobile.setPrebidServerAccountId("id");
        PrebidContextHolder.setContext(RuntimeEnvironment.getApplication());
        try {
            body.run();
        } finally {
            Reflection.setStaticVariableTo(PrebidMobile.class, "host", previousHost);
            PrebidMobile.setPrebidServerAccountId(null);
            PrebidContextHolder.clearContext();
        }
    }

    @Test
    public void testBannerAdUnitCreation() {
        BannerAdUnit adUnit = new BannerAdUnit(testConfigId, width, height);
        AdUnitConfiguration configuration = adUnit.getConfiguration();

        assertEquals(1, configuration.getSizes().size());
        assertEquals(testConfigId, configuration.getConfigId());
        assertEquals(EnumSet.of(AdFormat.BANNER), configuration.getAdFormats());

        assertEquals(0, adUnit.configuration.getAutoRefreshDelay());
        adUnit.setAutoRefreshInterval(30);
        assertEquals(30_000, adUnit.configuration.getAutoRefreshDelay());
    }

    @Test
    public void testBannerAdUnitAddSize() {
        BannerAdUnit adUnit = new BannerAdUnit(testConfigId, width, height);
        adUnit.addAdditionalSize(300, height);
        assertEquals(2, adUnit.getSizes().size());
        adUnit.addAdditionalSize(width, height);
        assertEquals(2, adUnit.getSizes().size());
    }

    @Test
    public void testGpidParameter() {
        BannerAdUnit adUnit = new BannerAdUnit(testConfigId, width, height);
        String expectedGpid = "/12345/home_screen#identifier";
        adUnit.setGpid(expectedGpid);

        AdUnitConfiguration configuration = adUnit.getConfiguration();
        assertEquals(expectedGpid, configuration.getGpid());
    }

    @Test
    public void adPosition_empty() {
        BannerAdUnit adUnit = new BannerAdUnit(testConfigId, width, height);

        AdUnitConfiguration configuration = adUnit.getConfiguration();
        assertEquals(AdPosition.UNDEFINED, configuration.getAdPosition());
        assertEquals(AdPosition.UNDEFINED.getValue(), configuration.getAdPositionValue());
    }

    @Test
    public void adPosition() {
        BannerAdUnit adUnit = new BannerAdUnit(testConfigId, width, height);
        adUnit.setAdPosition(AdPosition.SIDEBAR);

        AdUnitConfiguration configuration = adUnit.getConfiguration();
        assertEquals(AdPosition.SIDEBAR, configuration.getAdPosition());
        assertEquals(AdPosition.SIDEBAR.getValue(), configuration.getAdPositionValue());
    }



    @Test
    public void testBannerParametersCreation() {
        //given
        BannerAdUnit bannerAdUnit = new BannerAdUnit(testConfigId, width, height);

        BannerParameters parameters = new BannerParameters();
        parameters.setApi(Arrays.asList(Signals.Api.VPAID_1, Signals.Api.VPAID_2));

        bannerAdUnit.setBannerParameters(parameters);

        //when
        BannerParameters testedBannerParameters = bannerAdUnit.getBannerParameters();
        List<Signals.Api> api = testedBannerParameters.getApi();

        //then
        assertEquals(2, api.size());
        assertTrue(api.contains(new Signals.Api(1)) && api.contains(new Signals.Api(2)));
    }

    @Test
    public void testInterstitialAdUnitCreation() throws Exception {
        InterstitialAdUnit adUnit = new InterstitialAdUnit(testConfigId);
        AdUnitConfiguration configuration = adUnit.getConfiguration();
        assertEquals(testConfigId, configuration.getConfigId());
        assertEquals(EnumSet.of(AdFormat.INTERSTITIAL), configuration.getAdFormats());
    }


    @Test
    public void testAdvancedInterstitialAdUnitCreation() {
        InterstitialAdUnit adUnit = new InterstitialAdUnit(testConfigId, height, 70);
        AdUnitConfiguration configuration = (AdUnitConfiguration) adUnit.getConfiguration();

        assertEquals(EnumSet.of(AdFormat.INTERSTITIAL), configuration.getAdFormats());
        assertEquals(testConfigId, configuration.getConfigId());
        assertEquals(height, configuration.getMinSizePercentage().getWidth());
        assertEquals(70, configuration.getMinSizePercentage().getHeight());
    }

    @Test
    public void testVideoAdUnitCreation() {
        BannerAdUnit adUnit = new BannerAdUnit(testConfigId, width, height, EnumSet.of(AdUnitFormat.VIDEO));
        AdUnitConfiguration configuration = (AdUnitConfiguration) adUnit.getConfiguration();

        AdSize size = configuration.getSizes().iterator().next();
        assertEquals(width, size.getWidth());
        assertEquals(height, size.getHeight());
        assertEquals(testConfigId, configuration.getConfigId());
        assertEquals(EnumSet.of(AdFormat.VAST), configuration.getAdFormats());
    }

    @Test
    public void testVideoInterstitialAdUnitCreation() {
        InterstitialAdUnit adUnit = new InterstitialAdUnit(testConfigId, EnumSet.of(AdUnitFormat.VIDEO));
        AdUnitConfiguration configuration = (AdUnitConfiguration) adUnit.getConfiguration();

        assertEquals(testConfigId, configuration.getConfigId());
        assertEquals(EnumSet.of(AdFormat.INTERSTITIAL, AdFormat.VAST), configuration.getAdFormats());
        assertTrue(configuration.isFullScreen());
        assertFalse("Video only: no banner in the request", configuration.isDisplayRequested());
    }

    @Test
    public void testRewardedVideoAdUnitCreation() {
        RewardedVideoAdUnit adUnit = new RewardedVideoAdUnit(testConfigId);
        AdUnitConfiguration configuration = adUnit.getConfiguration();
        assertEquals(testConfigId, configuration.getConfigId());
        assertEquals(EnumSet.of(AdFormat.INTERSTITIAL, AdFormat.VAST), configuration.getAdFormats());
        assertTrue(configuration.isFullScreen());
        assertFalse("Video only: no banner in the request", configuration.isDisplayRequested());
    }

    @Test
    public void testVideoParametersCreation() {
        BannerAdUnit videoAdUnit = new BannerAdUnit(testConfigId, width, height, EnumSet.of(AdUnitFormat.VIDEO));
        setupAndCheckVideoParametersHelper(videoAdUnit);

        InterstitialAdUnit videoInterstitialAdUnit = new InterstitialAdUnit(testConfigId, EnumSet.of(AdUnitFormat.VIDEO));
        setupAndCheckVideoParametersHelper(videoInterstitialAdUnit);
    }

    @Test
    public void testRewardedVideoParametersCreation() {
        //given
        RewardedVideoAdUnit rewardedVideoAdUnit = new RewardedVideoAdUnit(testConfigId);
        setupAndCheckVideoParametersHelper(rewardedVideoAdUnit);
    }

    private void setupAndCheckVideoParametersHelper(VideoBaseAdUnit videoBaseAdUnit) {
        VideoParameters parameters = new VideoParameters(Arrays.asList("video/x-flv", "video/mp4"));

        parameters.setApi(Arrays.asList(Signals.Api.VPAID_1, Signals.Api.VPAID_2));
        parameters.setMaxBitrate(1500);
        parameters.setMinBitrate(300);
        parameters.setMaxDuration(30);
        parameters.setMinDuration(5);
        parameters.setPlaybackMethod(Arrays.asList(Signals.PlaybackMethod.AutoPlaySoundOn, Signals.PlaybackMethod.ClickToPlay));
        parameters.setProtocols(Arrays.asList(Signals.Protocols.VAST_2_0, Signals.Protocols.VAST_3_0));
        parameters.setStartDelay(Signals.StartDelay.PreRoll);
        parameters.setPlacement(Signals.Placement.InBanner);
        parameters.setPlcmt(Signals.Plcmt.Standalone);
        parameters.setLinearity(1);
        parameters.setBattr(Arrays.asList(Signals.CreativeAttribute.AudioButton, Signals.CreativeAttribute.TextOnly));
        parameters.setSkippable(true);

        videoBaseAdUnit.setVideoParameters(parameters);

        //when
        VideoParameters testedVideoParameters = videoBaseAdUnit.getVideoParameters();

        List<Signals.Api> api = testedVideoParameters.getApi();
        Integer maxBitrate = testedVideoParameters.getMaxBitrate();
        Integer minBitrate = testedVideoParameters.getMinBitrate();
        Integer maxDuration = testedVideoParameters.getMaxDuration();
        Integer minDuration = testedVideoParameters.getMinDuration();
        List<String> mimes = testedVideoParameters.getMimes();
        List<Signals.PlaybackMethod> playbackMethod = testedVideoParameters.getPlaybackMethod();
        List<Signals.Protocols> protocols = testedVideoParameters.getProtocols();
        Signals.StartDelay startDelay = testedVideoParameters.getStartDelay();
        Signals.Placement placement = testedVideoParameters.getPlacement();
        Integer linearity = testedVideoParameters.getLinearity();
        List<Signals.CreativeAttribute> battr = testedVideoParameters.getBattr();
        Boolean skippable = testedVideoParameters.getSkippable();

        //then
        assertEquals(2, api.size());
        assertTrue(api.contains(new Signals.Api(1)) && api.contains(new Signals.Api(2)));
        assertEquals(new Integer(1500), maxBitrate);
        assertEquals(new Integer(300), minBitrate);
        assertEquals(new Integer(30), maxDuration);
        assertEquals(new Integer(5), minDuration);
        assertEquals(2, mimes.size());
        assertTrue(mimes.contains("video/x-flv") && mimes.contains("video/mp4"));
        assertEquals(2, playbackMethod.size());
        assertTrue(playbackMethod.contains(new Signals.PlaybackMethod(1)) && playbackMethod.contains(new Signals.PlaybackMethod(3)));
        assertEquals(2, protocols.size());
        assertTrue(protocols.contains(new Signals.Protocols(2)) && protocols.contains(new Signals.Protocols(3)));
        assertEquals(new Signals.StartDelay(0), startDelay);
        assertEquals(new Signals.Placement(2), placement);
        assertEquals(new Signals.Plcmt(4), testedVideoParameters.getPlcmt());
        assertEquals(new Integer(1), linearity);
        assertTrue(battr.contains(new Signals.CreativeAttribute(12)) && battr.contains(new Signals.CreativeAttribute(15)));
        assertTrue(skippable);
    }

    private void setupAndCheckVideoParametersHelper(BannerBaseAdUnit videoBaseAdUnit) {

        VideoParameters parameters = new VideoParameters(Arrays.asList("video/x-flv", "video/mp4"));

        parameters.setApi(Arrays.asList(Signals.Api.VPAID_1, Signals.Api.VPAID_2));
        parameters.setMaxBitrate(1500);
        parameters.setMinBitrate(300);
        parameters.setMaxDuration(30);
        parameters.setMinDuration(5);
        parameters.setPlaybackMethod(Arrays.asList(Signals.PlaybackMethod.AutoPlaySoundOn, Signals.PlaybackMethod.ClickToPlay));
        parameters.setProtocols(Arrays.asList(Signals.Protocols.VAST_2_0, Signals.Protocols.VAST_3_0));
        parameters.setStartDelay(Signals.StartDelay.PreRoll);
        parameters.setPlacement(Signals.Placement.InBanner);
        parameters.setLinearity(1);
        parameters.setPlcmt(Signals.Plcmt.Standalone);

        videoBaseAdUnit.setVideoParameters(parameters);

        //when
        VideoParameters testedVideoParameters = videoBaseAdUnit.getVideoParameters();

        List<Signals.Api> api = testedVideoParameters.getApi();
        Integer maxBitrate = testedVideoParameters.getMaxBitrate();
        Integer minBitrate = testedVideoParameters.getMinBitrate();
        Integer maxDuration = testedVideoParameters.getMaxDuration();
        Integer minDuration = testedVideoParameters.getMinDuration();
        List<String> mimes = testedVideoParameters.getMimes();
        List<Signals.PlaybackMethod> playbackMethod = testedVideoParameters.getPlaybackMethod();
        List<Signals.Protocols> protocols = testedVideoParameters.getProtocols();
        Signals.StartDelay startDelay = testedVideoParameters.getStartDelay();
        Signals.Placement placement = testedVideoParameters.getPlacement();
        Integer linearity = testedVideoParameters.getLinearity();
        List<Signals.CreativeAttribute> battr = testedVideoParameters.getBattr();
        Boolean skippable = testedVideoParameters.getSkippable();

        //then
        assertEquals(2, api.size());
        assertTrue(api.contains(new Signals.Api(1)) && api.contains(new Signals.Api(2)));
        assertEquals(new Integer(1500), maxBitrate);
        assertEquals(new Integer(300), minBitrate);
        assertEquals(new Integer(30), maxDuration);
        assertEquals(new Integer(5), minDuration);
        assertEquals(2, mimes.size());
        assertTrue(mimes.contains("video/x-flv") && mimes.contains("video/mp4"));
        assertEquals(2, playbackMethod.size());
        assertTrue(playbackMethod.contains(new Signals.PlaybackMethod(1)) && playbackMethod.contains(new Signals.PlaybackMethod(3)));
        assertEquals(2, protocols.size());
        assertTrue(protocols.contains(new Signals.Protocols(2)) && protocols.contains(new Signals.Protocols(3)));
        assertEquals(new Signals.StartDelay(0), startDelay);
        assertEquals(new Signals.Placement(2), placement);
        assertEquals(new Integer(1), linearity);
        assertEquals(new Signals.Plcmt(4), testedVideoParameters.getPlcmt());
        assertNull(battr);
        assertNull(skippable);
    }
}
