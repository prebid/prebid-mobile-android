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

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.Pair;
import android.view.View;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.prebid.mobile.AdSize;
import org.prebid.mobile.VideoParameters;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.data.AdUnitFormat;
import org.prebid.mobile.api.data.VideoPlacementType;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.api.rendering.listeners.BannerVideoListener;
import org.prebid.mobile.api.rendering.listeners.BannerViewListener;
import org.prebid.mobile.api.rendering.pluginrenderer.PrebidMobilePluginRegister;
import org.prebid.mobile.api.rendering.pluginrenderer.PrebidMobilePluginRenderer;
import org.prebid.mobile.configuration.AdUnitConfiguration;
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
import org.prebid.mobile.rendering.utils.broadcast.ScreenStateReceiver;
import org.prebid.mobile.test.utils.WhiteBox;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19)
public class BannerViewTest {

    private static final String AD_UNIT_ID = "12345678";
    private static final AdSize AD_SIZE = new AdSize(320, 50);

    private BannerView bannerView;

    private Context mockContext;
    @Mock
    private BidLoader mockBidLoader;
    @Mock
    private BannerEventHandler mockEventHandler;
    @Mock
    private BannerViewListener mockBannerListener;
    @Mock
    private BannerVideoListener mockBannerVideoListener;
    @Mock
    private DisplayView mockDisplayView;
    @Mock
    private ScreenStateReceiver mockScreenStateReceiver;

    private PrebidMobilePluginRenderer fakeRenderer;
    private PrebidMobilePluginRenderer previousDefaultRenderer;

    @Before
    public void setup() throws Exception {
        MockitoAnnotations.initMocks(this);
        mockContext = Robolectric.buildActivity(Activity.class).create().get();

        when(mockEventHandler.getAdSizeArray()).thenReturn(new AdSize[]{AD_SIZE});
        bannerView = new BannerView(mockContext, AD_UNIT_ID, mockEventHandler);
        WhiteBox.field(BannerView.class, "bidLoader").set(bannerView, mockBidLoader);
        WhiteBox.field(BannerView.class, "displayView").set(bannerView, mockDisplayView);
        WhiteBox.field(BannerView.class, "screenStateReceiver").set(bannerView, mockScreenStateReceiver);
        bannerView.setBannerListener(mockBannerListener);
        bannerView.setBannerVideoListener(mockBannerVideoListener);

        assertEquals(AdPosition.UNDEFINED.getValue(), bannerView.getAdPosition().getValue());
    }

    @After
    public void tearDown() {
        if (fakeRenderer == null) {
            return;
        }
        PrebidMobilePluginRegister register = PrebidMobilePluginRegister.getInstance();
        register.unregisterPlugin(fakeRenderer);
        if (previousDefaultRenderer != null) {
            register.registerPlugin(previousDefaultRenderer);
        }
    }

    @Test
    public void createPrebidBannerViewWithAttributes_InstanceCreated() {
        AttributeSet attributes = Robolectric.buildAttributeSet().build();
        BannerView bannerView = new BannerView(mockContext, attributes);

        assertNotNull(bannerView);
    }

    @Test
    public void createPrebidBannerViewNoEventHandler_InstanceCreatedAndBidLoaderIsNotNullAndStandaloneEventHandlerProvided()
        throws IllegalAccessException {
        BannerView bannerView = new BannerView(mockContext, AD_UNIT_ID, AD_SIZE);

        Object eventHandler = WhiteBox.field(BannerView.class, "eventHandler").get(bannerView);
        BidLoader bidLoader = ((BidLoader) WhiteBox.field(BannerView.class, "bidLoader").get(bannerView));

        assertNotNull(bannerView);
        assertTrue(eventHandler instanceof StandaloneBannerEventHandler);
        assertNotNull(bidLoader);
    }

    @Test
    public void loadAdWithNullBidLoader_NoExceptionIsThrown() throws IllegalAccessException {
        WhiteBox.field(BannerView.class, "bidLoader").set(bannerView, null);

        bannerView.loadAd();
    }

    @Test
    public void loadAdWithPrimaryAdServerRequestInProgress_DoNothing() {
        changePrimaryAdServerRequestStatus(true);
        bannerView.loadAd();

        verifyNoInteractions(mockBidLoader);
    }

    @Test
    public void loadAdAfterStopRefreshWithPrimaryAdServerRequestInProgress_ResumeRefreshOnceWithoutLoading() {
        changePrimaryAdServerRequestStatus(true);
        bannerView.stopRefresh();

        bannerView.loadAd();
        bannerView.loadAd();

        verify(mockBidLoader, times(1)).resumeRefresh();
        verify(mockBidLoader, never()).load();
    }

    @Test
    public void loadAd_bidResponseIsReset() {
        bannerView.loadAd();

        assertNull(bannerView.getBidResponse());
    }

    @Test
    public void loadAdWithValidBidLoaderAndPrimaryAdRequestNotInProgress_ExecuteBidLoad() {
        bannerView.loadAd();

        verify(mockBidLoader, times(1)).load();
    }

    @Test
    public void destroy_DestroyEventHandlerAndBidLoader() {
        bannerView.destroy();

        verify(mockEventHandler).destroy();
        verify(mockBidLoader).destroy();
        verify(mockScreenStateReceiver).unregister();
    }

    @Test
    public void setAutoRefreshDelayInSec_EqualsGetAutoRefreshDelayInMs() {
        final int interval = 30;
        bannerView.setAutoRefreshDelay(interval);

        assertEquals(interval * 1000, bannerView.getAutoRefreshDelayInMs());
    }

    @Test
    public void setRefreshIntervalInSecSmallerThanZero_ExpectDefaultRefresh() {
        final int interval = -1;
        bannerView.setAutoRefreshDelay(interval);

        assertEquals(0, bannerView.getAutoRefreshDelayInMs());
    }

    @Test
    public void addAdditionalSizes_GetterAndAdUnitConfigContainSetValueAndInitialSize() {
        final AdSize adSize = new AdSize(10, 20);
        final Set<AdSize> expectedSet = new HashSet<>();
        expectedSet.add(AD_SIZE); // from eventHandler
        expectedSet.add(adSize);

        bannerView.addAdditionalSizes(adSize);

        assertEquals(expectedSet, bannerView.getAdditionalSizes());
    }

    @Test
    public void setVideoPlacementType_AdUnitIdentifierTypeIsVASTAndVideoPlacementIsUpdated()
        throws IllegalAccessException {
        final VideoPlacementType videoPlacement = VideoPlacementType.IN_BANNER;
        AdUnitConfiguration mockAdConfiguration = mock(AdUnitConfiguration.class);
        WhiteBox.field(BannerView.class, "adUnitConfig").set(bannerView, mockAdConfiguration);

        bannerView.setVideoPlacementType(videoPlacement);

        verify(mockAdConfiguration, times(1)).setPlacementType(eq(VideoPlacementType.mapToPlacementType(videoPlacement)));
        verify(mockAdConfiguration, times(1)).setAdFormat(eq(AdFormat.VAST));
    }

    @Test
    public void setVideoPlacementType_afterExplicitAdUnitFormats_keepsConfiguredFormats() {
        bannerView.setAdUnitFormats(EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO));

        bannerView.setVideoPlacementType(VideoPlacementType.IN_BANNER);

        assertEquals(EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO), bannerView.getAdUnitFormats());
        assertEquals(VideoPlacementType.IN_BANNER, bannerView.getVideoPlacementType());
    }

    @Test
    public void setAdUnitFormats_afterVideoPlacementType_keepsConfiguredFormats() {
        bannerView.setVideoPlacementType(VideoPlacementType.IN_BANNER);

        bannerView.setAdUnitFormats(EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO));

        assertEquals(EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO), bannerView.getAdUnitFormats());
        assertEquals(VideoPlacementType.IN_BANNER, bannerView.getVideoPlacementType());
    }

    @Test
    public void adUnitFormatsDefaultToBanner() {
        assertEquals(EnumSet.of(AdUnitFormat.BANNER), bannerView.getAdUnitFormats());
    }

    @Test
    public void setAdUnitFormats_video_requestsVideoOnly() throws IllegalAccessException {
        bannerView.setAdUnitFormats(EnumSet.of(AdUnitFormat.VIDEO));

        assertEquals(EnumSet.of(AdUnitFormat.VIDEO), bannerView.getAdUnitFormats());
        assertEquals(EnumSet.of(AdFormat.VAST), getAdUnitConfig().getAdFormats());
    }

    @Test
    public void setAdUnitFormats_multiformat_requestsBannerAndVideo() throws IllegalAccessException {
        bannerView.setAdUnitFormats(EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO));

        assertEquals(EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO), bannerView.getAdUnitFormats());
        assertEquals(EnumSet.of(AdFormat.BANNER, AdFormat.VAST), getAdUnitConfig().getAdFormats());
    }

    @Test
    public void setAdUnitFormats_nullOrEmpty_keepsCurrentValue() throws IllegalAccessException {
        bannerView.setAdUnitFormats(EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO));

        bannerView.setAdUnitFormats(null);
        assertEquals(EnumSet.of(AdFormat.BANNER, AdFormat.VAST), getAdUnitConfig().getAdFormats());

        bannerView.setAdUnitFormats(EnumSet.noneOf(AdUnitFormat.class));
        assertEquals(EnumSet.of(AdFormat.BANNER, AdFormat.VAST), getAdUnitConfig().getAdFormats());
    }

    @Test
    public void setVideoParameters_reachesAdUnitConfig() throws IllegalAccessException {
        bannerView.setAdUnitFormats(EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO));
        VideoParameters videoParameters = new VideoParameters(Collections.singletonList("video/mp4"));
        videoParameters.setMaxDuration(30);

        bannerView.setVideoParameters(videoParameters);

        assertSame(videoParameters, bannerView.getVideoParameters());
        assertSame(videoParameters, getAdUnitConfig().getVideoParameters());
        assertEquals(EnumSet.of(AdFormat.BANNER, AdFormat.VAST), getAdUnitConfig().getAdFormats());
    }

    @Test
    public void setVideoParameters_null_clearsValue() throws IllegalAccessException {
        bannerView.setVideoParameters(new VideoParameters(Collections.singletonList("video/mp4")));

        bannerView.setVideoParameters(null);

        assertNull(bannerView.getVideoParameters());
        assertNull(getAdUnitConfig().getVideoParameters());
    }

    @Test
    public void getVideoParameters_default_isNull() {
        assertNull(bannerView.getVideoParameters());
    }

    @Test
    public void setIsMuted_updatesAdUnitConfig() throws IllegalAccessException {
        assertFalse("Outstream video plays with sound unless the publisher asks otherwise",
                getAdUnitConfig().isMuted());

        bannerView.setIsMuted(true);
        assertTrue(getAdUnitConfig().isMuted());

        bannerView.setIsMuted(false);
        assertFalse(getAdUnitConfig().isMuted());
    }

    @Test
    public void setIsSoundButtonVisible_updatesAdUnitConfig() throws IllegalAccessException {
        assertTrue("Banner video keeps its volume control unless the publisher hides it",
                getAdUnitConfig().isSoundButtonVisible(true));

        bannerView.setIsSoundButtonVisible(false);
        assertFalse(getAdUnitConfig().isSoundButtonVisible(true));

        bannerView.setIsSoundButtonVisible(true);
        assertTrue(getAdUnitConfig().isSoundButtonVisible());
    }

    @Test
    public void setAdUnitFormats_multiformat_autoRefreshStaysAvailable() {
        bannerView.setAdUnitFormats(EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO));

        bannerView.setAutoRefreshDelay(30);

        assertEquals(30_000, bannerView.getAutoRefreshDelayInMs());
    }

    //region ================= Auto refresh vs. video creatives
    @Test
    public void canPerformRefreshWhileVideoIsPlaying_SkipTheTick() throws Exception {
        when(mockDisplayView.isVideoPlaying()).thenReturn(true);

        assertFalse(getBidRefreshListener().canPerformRefresh());
    }

    @Test
    public void canPerformRefreshAfterVideoFinished_AllowTheTick() throws Exception {
        when(mockDisplayView.isVideoPlaying()).thenReturn(false);
        when(mockScreenStateReceiver.isScreenOn()).thenReturn(true);

        // The visibility checker is the only remaining gate, so the video no longer blocks refresh.
        getBidRefreshListener().canPerformRefresh();

        verify(mockDisplayView, times(1)).isVideoPlaying();
    }

    @Test
    public void canPerformRefreshAfterAdFailed_AllowTheTickEvenIfVideoReportsPlaying() throws Exception {
        when(mockDisplayView.isVideoPlaying()).thenReturn(true);
        WhiteBox.field(BannerView.class, "adFailed").set(bannerView, true);

        assertTrue(getBidRefreshListener().canPerformRefresh());
    }

    @Test
    public void isVideoPlayingWithoutDisplayView_False() throws IllegalAccessException {
        WhiteBox.field(BannerView.class, "displayView").set(bannerView, null);

        assertFalse(bannerView.isVideoPlaying());
    }

    private BidLoader.BidRefreshListener getBidRefreshListener() throws Exception {
        // initBidLoader() builds a BidLoader and registers the refresh gate on it.
        WhiteBox.method(BannerView.class, "initBidLoader").invoke(bannerView);

        final BidLoader bidLoader = (BidLoader) WhiteBox.field(BannerView.class, "bidLoader").get(bannerView);
        return (BidLoader.BidRefreshListener) WhiteBox
                .field(BidLoader.class, "bidRefreshListener")
                .get(bidLoader);
    }

    private AdUnitConfiguration getAdUnitConfig() throws IllegalAccessException {
        return (AdUnitConfiguration) WhiteBox.field(BannerView.class, "adUnitConfig").get(bannerView);
    }
    //endregion ================= Auto refresh vs. video creatives

    @Test
    public void setAdVideoPlacement_EqualsGetVideoPlacement() {
        bannerView.setVideoPlacementType(null);
        assertNull(bannerView.getVideoPlacementType());

        bannerView.setVideoPlacementType(VideoPlacementType.IN_ARTICLE);
        assertEquals(VideoPlacementType.IN_ARTICLE, bannerView.getVideoPlacementType());

        bannerView.setVideoPlacementType(VideoPlacementType.IN_BANNER);
        assertEquals(VideoPlacementType.IN_BANNER, bannerView.getVideoPlacementType());

        bannerView.setVideoPlacementType(VideoPlacementType.IN_FEED);
        assertEquals(VideoPlacementType.IN_FEED, bannerView.getVideoPlacementType());
    }

    //region ======================= BidRequestListener tests
    @Test
    public void onFetchComplete_AssignWinningBidMarkPrimaryServerRequestInProgressRequestAdWithBid() {
        final BidResponse mockBidResponse = mock(BidResponse.class);
        final Bid mockBid = mock(Bid.class);

        when(mockBidResponse.getWinningBid()).thenReturn(mockBid);

        BidRequesterListener listener = RenderingTestUtils.getBidRequesterListener(bannerView);
        listener.onFetchCompleted(mockBidResponse);

        Bid winningBid = bannerView.getWinnerBid();
        BidResponse actualResponse = bannerView.getBidResponse();

        assertEquals(winningBid, mockBid);
        assertEquals(mockBidResponse, actualResponse);
        verify(mockEventHandler, times(1)).requestAdWithBid(eq(mockBid));
        assertTrue(bannerView.isPrimaryAdServerRequestInProgress());
    }

    @Test
    public void onError_NullifyWinnerBidAndRequestAdWitNullBid() {
        final BidResponse mockBidResponse = mock(BidResponse.class);
        final Bid mockBid = mock(Bid.class);

        when(mockBidResponse.getWinningBid()).thenReturn(mockBid);
        bannerView.setBidResponse(mockBidResponse);

        BidRequesterListener listener = RenderingTestUtils.getBidRequesterListener(bannerView);
        listener.onError(any());

        assertNull(bannerView.getWinnerBid());
        assertNull(bannerView.getBidResponse());
        verify(mockEventHandler, times(1)).requestAdWithBid(eq(null));
    }
    //endregion ======================= BidRequestListener tests

    //region ================= BannerEventListener tests
    @Test
    public void onPrebidSdkWinAndWinnerBidIsNull_AdRequestStatusIsFinishedNotifyErrorListener() {
        changePrimaryAdServerRequestStatus(true);
        final BannerEventListener bannerEventListener = RenderingTestUtils.getBannerEventListener(bannerView);
        bannerView.setBidResponse(null);

        bannerEventListener.onPrebidSdkWin();

        verify(mockBannerListener, times(1)).onAdFailed(eq(bannerView), any(AdException.class));
        assertFalse(bannerView.isPrimaryAdServerRequestInProgress());
    }

    @Test
    public void onPrebidSdkWin_AdRequestStatusIsFinishedDisplayAdView() {
        changePrimaryAdServerRequestStatus(true);
        final BannerEventListener bannerEventListener = RenderingTestUtils.getBannerEventListener(bannerView);
        final BidResponse mockBidResponse = mock(BidResponse.class);
        final Bid mockBid = mock(Bid.class);

        when(mockBidResponse.getWinningBid()).thenReturn(mockBid);
        when(mockBidResponse.getWinningBidWidthHeightPairDips(any())).thenReturn(Pair.create(0, 0));

        bannerView.setBidResponse(mockBidResponse);

        bannerEventListener.onPrebidSdkWin();

        assertFalse(bannerView.isPrimaryAdServerRequestInProgress());
    }

    @Test
    public void onAdServerWin_AdRequestStatusIsFinishedDisplayAdViewAndNotifyAdReceivedListener() {
        changePrimaryAdServerRequestStatus(true);

        final View mockView = mock(View.class);
        final BannerEventListener bannerEventListener = RenderingTestUtils.getBannerEventListener(bannerView);

        bannerEventListener.onAdServerWin(mockView, null);

        assertFalse(bannerView.isPrimaryAdServerRequestInProgress());
        verify(mockBannerListener, times(1)).onAdLoaded(bannerView);
        // verify(spyBannerView).displayAdServerView(mockView);
    }

    @Test
    public void onFailedAndNoWinnerBid_AdRequestStatusIsFinishedNotifyErrorListener() {
        changePrimaryAdServerRequestStatus(true);
        bannerView.setBidResponse(null);

        final AdException exception = new AdException(AdException.INTERNAL_ERROR, "GAM error");
        final BannerEventListener bannerEventListener = RenderingTestUtils.getBannerEventListener(bannerView);

        bannerEventListener.onAdFailed(exception);

        verify(mockBannerListener, times(1)).onAdFailed(bannerView, new AdException(AdException.NO_BIDS, "GAM status: \"SDK internal error: GAM error\". Prebid status: \"SDK internal error: Unknown exception\""));
    }

    @Test
    public void onFailedAndWithWinnerBid_AdRequestStatusIsFinishedNotifyPrebidSdkWin() {
        changePrimaryAdServerRequestStatus(true);

        final BidResponse mockBidResponse = mock(BidResponse.class);
        final Bid mockBid = mock(Bid.class);
        final BannerEventListener spyEventListener = spy(RenderingTestUtils.getBannerEventListener(bannerView));
        when(mockBidResponse.getWinningBid()).thenReturn(mockBid);
        when(mockBidResponse.getWinningBidWidthHeightPairDips(any())).thenReturn(Pair.create(0, 0));

        bannerView.setBidResponse(mockBidResponse);
        spyEventListener.onAdFailed(new AdException(AdException.INTERNAL_ERROR, "Test"));

        assertFalse(bannerView.isPrimaryAdServerRequestInProgress());
        verify(spyEventListener, times(1)).onPrebidSdkWin();
    }

    @Test
    public void onAdOpened_NotifyAdClickedListener() {
        final BannerEventListener bannerEventListener = RenderingTestUtils.getBannerEventListener(bannerView);
        bannerEventListener.onAdClicked();

        verify(mockBannerListener, times(1)).onAdClicked(bannerView);
    }

    @Test
    public void onAdClosed_NotifyAdClosedListener() {
        final BannerEventListener bannerEventListener = RenderingTestUtils.getBannerEventListener(bannerView);
        bannerEventListener.onAdClosed();

        verify(mockBannerListener, times(1)).onAdClosed(bannerView);
    }
    //endregion ================= BannerEventListener test

    private void changePrimaryAdServerRequestStatus(boolean isLoading) {
        try {
            WhiteBox.field(BannerView.class, "isPrimaryAdServerRequestInProgress").set(bannerView, isLoading);
        } catch (IllegalAccessException e) {
            e.printStackTrace();
        }
    }

    /**
     * Fakes an auction won by a bid of the given size. The bid names no preferred renderer, as
     * real bids usually do not, so it takes the same display path as in production.
     */
    private void receiveBid(int width, int height, Integer expirationTimeSeconds) {
        Bid mockBid = mock(Bid.class);
        when(mockBid.getWidth()).thenReturn(width);
        when(mockBid.getHeight()).thenReturn(height);
        when(mockBid.getAdm()).thenReturn("adm");

        BidResponse mockBidResponse = mock(BidResponse.class);
        when(mockBidResponse.getWinningBid()).thenReturn(mockBid);
        when(mockBidResponse.getExpirationTimeSeconds()).thenReturn(expirationTimeSeconds);
        RenderingTestUtils.getBidRequesterListener(bannerView).onFetchCompleted(mockBidResponse);
        // The primary ad server has answered, so a new load is allowed again.
        changePrimaryAdServerRequestStatus(false);
    }

    @Test
    public void whenLoadAd_CallBidLoaderLoad() {
        bannerView.loadAd();
        verify(mockBidLoader).load();
    }

    @Test
    public void whenDisplayViewOnAdLoaded_CallBannerListenerOnAdLoaded()
        throws IllegalAccessException {
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();
        verify(mockBannerListener).onAdLoaded(bannerView);
    }

    @Test
    public void whenLoadedBannerExpiresWithoutRefresh_KeepAdAndNotifyExpiredOnly()
        throws IllegalAccessException {
        bannerView.addView(new View(mockContext));
        receiveBid(320, 50, 1);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertTrue(bannerView.isExpired());
        assertEquals(1, bannerView.getChildCount());
        verify(mockBannerListener).onAdExpired(bannerView);
        verify(mockBannerListener, never()).onAdFailed(eq(bannerView), any(AdException.class));
        verify(mockDisplayView, never()).destroy();
        verify(mockBidLoader, never()).load();
    }

    @Test
    public void whenLoadedBannerExpiresWithAutoRefresh_RemoveAdThenNotifyThenLoadAgain()
        throws IllegalAccessException {
        bannerView.setAutoRefreshDelay(30);
        receiveBid(320, 50, 1);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        InOrder inOrder = inOrder(mockDisplayView, mockBannerListener, mockBidLoader);
        inOrder.verify(mockDisplayView).destroy();
        inOrder.verify(mockBannerListener).onAdExpired(bannerView);
        inOrder.verify(mockBidLoader).load();
        verify(mockBannerListener, never()).onAdFailed(eq(bannerView), any(AdException.class));
    }

    @Test
    public void whenRefreshStoppedBannerExpires_KeepAdAndDoNotLoadAgain()
        throws IllegalAccessException {
        bannerView.setAutoRefreshDelay(30);
        bannerView.stopRefresh();
        receiveBid(320, 50, 1);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        verify(mockBannerListener).onAdExpired(bannerView);
        verify(mockDisplayView, never()).destroy();
        verify(mockBidLoader, never()).load();
    }

    @Test
    public void whenLoadAdAfterStopRefresh_ExpiredBannerLoadsAgain()
        throws IllegalAccessException {
        bannerView.setAutoRefreshDelay(30);
        bannerView.stopRefresh();
        bannerView.loadAd();
        receiveBid(320, 50, 1);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        verify(mockBannerListener).onAdExpired(bannerView);
        verify(mockBidLoader, times(2)).load();
    }

    @Test
    public void whenBidExpiresWhileAdIsLoading_NotifyExpiredRightAfterLoaded()
        throws IllegalAccessException {
        receiveBid(320, 50, 1);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        verify(mockBannerListener, never()).onAdExpired(bannerView);

        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        InOrder inOrder = inOrder(mockBannerListener);
        inOrder.verify(mockBannerListener).onAdLoaded(bannerView);
        inOrder.verify(mockBannerListener).onAdExpired(bannerView);
        assertTrue(bannerView.isExpired());
    }

    @Test
    public void whenCreativeLoadsSlowly_ExpirationStillCountsFromBidReceipt()
        throws IllegalAccessException {
        receiveBid(320, 50, 2);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        verify(mockBannerListener, never()).onAdExpired(bannerView);

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        verify(mockBannerListener).onAdExpired(bannerView);
    }

    @Test
    public void whenBannerImpressionTrackedBeforeExpiration_DoNotNotifyExpired()
        throws IllegalAccessException {
        receiveBid(320, 50, 1);
        DisplayViewListener displayViewListener = RenderingTestUtils.getDisplayViewListener(bannerView);

        displayViewListener.onAdLoaded();
        displayViewListener.onAdDisplayed();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertFalse(bannerView.isExpired());
        verify(mockBannerListener, never()).onAdExpired(bannerView);
        verify(mockDisplayView, never()).destroy();
    }

    @Test
    public void whenAdServerWins_DoNotNotifyExpired()
        throws IllegalAccessException {
        receiveBid(320, 50, 1);
        RenderingTestUtils.getBannerEventListener(bannerView).onAdServerWin(new View(mockContext), null);

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertFalse(bannerView.isExpired());
        verify(mockBannerListener, never()).onAdExpired(bannerView);
    }

    @Test
    public void whenBannerDestroyedBeforeExpiration_DoNotNotifyExpired()
        throws IllegalAccessException {
        receiveBid(320, 50, 1);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();
        bannerView.destroy();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertFalse(bannerView.isExpired());
        verify(mockBannerListener, never()).onAdExpired(bannerView);
    }

    @Test
    public void whenNewBidWithoutExpirationArrives_PreviousAdStopsExpiring()
        throws IllegalAccessException {
        receiveBid(320, 50, 1);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();
        receiveBid(320, 50, null);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertFalse(bannerView.isExpired());
        verify(mockBannerListener, never()).onAdExpired(bannerView);
    }

    @Test
    public void whenBannerLoadedWithoutExpiration_DoNotNotifyExpired()
        throws IllegalAccessException {
        receiveBid(320, 50, null);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertFalse(bannerView.isExpired());
        verify(mockBannerListener, never()).onAdExpired(bannerView);
    }

    @Test
    public void whenDisplayViewOnAdDisplayed_CallBannerListenerOnAdDisplayedAndTrackImpression()
        throws IllegalAccessException {
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdDisplayed();
        verify(mockBannerListener).onAdDisplayed(bannerView);
        verify(mockEventHandler).trackImpression();
    }

    @Test
    public void whenDisplayViewOnAdFailed_CallBannerListenerOnAdFailed()
        throws IllegalAccessException {
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdFailed(new AdException(AdException.INTERNAL_ERROR, ""));
        verify(mockBannerListener).onAdFailed(eq(bannerView), any(AdException.class));
    }

    @Test
    public void whenDisplayViewOnAdOpened_CallBannerListenerOnAdClicked()
        throws IllegalAccessException {
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdClicked();
        verify(mockBannerListener).onAdClicked(bannerView);
    }

    @Test
    public void whenDisplayViewOnAdClosed_CallBannerListenerOnAdClosed()
        throws IllegalAccessException {
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdClosed();
        verify(mockBannerListener).onAdClosed(bannerView);
    }

    @Test
    public void whenDisplayVideoOnVideoCompleted_CallBannerVideoListenerOnVideoCompleted()
            throws IllegalAccessException {
        RenderingTestUtils.getDisplayVideoListener(bannerView).onVideoCompleted();
        verify(mockBannerVideoListener).onVideoCompleted(bannerView);
    }

    @Test
    public void whenDisplayVideoOnVideoPaused_CallBannerVideoListenerOnVideoPaused()
            throws IllegalAccessException {
        RenderingTestUtils.getDisplayVideoListener(bannerView).onVideoPaused();
        verify(mockBannerVideoListener).onVideoPaused(bannerView);
    }

    @Test
    public void whenDisplayVideoOnVideoResumed_CallBannerVideoListenerOnVideoResumed()
            throws IllegalAccessException {
        RenderingTestUtils.getDisplayVideoListener(bannerView).onVideoResumed();
        verify(mockBannerVideoListener).onVideoResumed(bannerView);
    }

    @Test
    public void whenDisplayVideoOnVideoUnMuted_CallBannerVideoListenerOnVideoUnMuted()
            throws IllegalAccessException {
        RenderingTestUtils.getDisplayVideoListener(bannerView).onVideoUnMuted();
        verify(mockBannerVideoListener).onVideoUnMuted(bannerView);
    }

    @Test
    public void whenDisplayVideoOnVideoMuted_CallBannerVideoListenerOnVideoMuted()
            throws IllegalAccessException {
        RenderingTestUtils.getDisplayVideoListener(bannerView).onVideoMuted();
        verify(mockBannerVideoListener).onVideoMuted(bannerView);
    }

    @Test
    public void whenStopRefresh_BidLoaderStopRefresh() {
        bannerView.stopRefresh();

        verify(mockBidLoader, times(1)).stopRefresh();
    }

    @Test
    public void setAdPosition_EqualsGetAdPosition() {
        bannerView.setAdPosition(null);
        assertEquals(AdPosition.UNDEFINED, bannerView.getAdPosition());

        bannerView.setAdPosition(AdPosition.FOOTER);
        assertEquals(AdPosition.FOOTER, bannerView.getAdPosition());

        bannerView.setAdPosition(AdPosition.HEADER);
        assertEquals(AdPosition.HEADER, bannerView.getAdPosition());

        bannerView.setAdPosition(AdPosition.SIDEBAR);
        assertEquals(AdPosition.SIDEBAR, bannerView.getAdPosition());

        bannerView.setAdPosition(AdPosition.UNKNOWN);
        assertEquals(AdPosition.UNKNOWN, bannerView.getAdPosition());
    }

    @Test
    public void setPbAdSlot_EqualsGetPbAdSlot() {
        final String expected = "12345";
        bannerView.setPbAdSlot(expected);
        assertEquals(expected, bannerView.getPbAdSlot());
    }

    //region ================= Creative size
    @Test
    public void creativeSize_BeforeAnyAd_IsNull() {
        assertNull(bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_OnPrebidWin_IsPublishedWhenCreativeLoads() throws IllegalAccessException {
        final AdSize[] sizeAtOnAdLoaded = new AdSize[1];
        doAnswer(invocation -> {
            sizeAtOnAdLoaded[0] = bannerView.getCreativeSize();
            return null;
        }).when(mockBannerListener).onAdLoaded(bannerView);

        displayPrebidAd(320, 50, null);

        // The creative is still loading, so it is not reported yet.
        assertNull(bannerView.getCreativeSize());

        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        assertEquals(new AdSize(320, 50), sizeAtOnAdLoaded[0]);
        assertEquals(new AdSize(320, 50), bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_OnPrebidWin_CreativeFillsBannerView() {
        displayPrebidAd(320, 50, null);

        assertEquals(1, bannerView.getChildCount());
        assertEquals(MATCH_PARENT, bannerView.getChildAt(0).getLayoutParams().width);
        assertEquals(MATCH_PARENT, bannerView.getChildAt(0).getLayoutParams().height);
    }

    @Test
    public void creativeSize_OnPrebidWinWithoutBidSize_IsUnknown() throws IllegalAccessException {
        displayPrebidAd(0, 0, null);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        assertEquals(new AdSize(0, 0), bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_OnAdServerWinWithSize_IsAdServerSizeNotLosingBidSize() {
        final AdSize[] sizeAtOnAdLoaded = new AdSize[1];
        doAnswer(invocation -> {
            sizeAtOnAdLoaded[0] = bannerView.getCreativeSize();
            return null;
        }).when(mockBannerListener).onAdLoaded(bannerView);

        // Prebid bids 320x50 but the ad server serves its own 300x250 creative.
        receiveBid(320, 50, null);
        RenderingTestUtils.getBannerEventListener(bannerView).onAdServerWin(new View(mockContext), new AdSize(300, 250));

        assertEquals(new AdSize(300, 250), sizeAtOnAdLoaded[0]);
        assertEquals(new AdSize(300, 250), bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_OnAdServerWinWithoutSize_IsUnknown() {
        RenderingTestUtils.getBannerEventListener(bannerView).onAdServerWin(new View(mockContext), null);

        assertEquals(new AdSize(0, 0), bannerView.getCreativeSize());
    }

    @Test
    @SuppressWarnings("deprecation")
    public void creativeSize_OnDeprecatedAdServerWin_IsUnknown() {
        RenderingTestUtils.getBannerEventListener(bannerView).onAdServerWin(new View(mockContext));

        verify(mockBannerListener).onAdLoaded(bannerView);
        assertEquals(new AdSize(0, 0), bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_OnAdServerWinWithFluidSize_IsUnknown() {
        RenderingTestUtils.getBannerEventListener(bannerView).onAdServerWin(new View(mockContext), new AdSize(-3, -4));

        assertEquals(new AdSize(0, 0), bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_OnAdServerWinWithNullView_IsNullAndReportsFailure() throws IllegalAccessException {
        displayPrebidAd(320, 50, null);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        receiveBid(300, 250, null);
        RenderingTestUtils.getBannerEventListener(bannerView).onAdServerWin(null, new AdSize(300, 250));

        verify(mockBannerListener).onAdFailed(eq(bannerView), any(AdException.class));
        assertNull(bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_OnAdServerFailureFallbackToPrebid_IsBidSize() throws IllegalAccessException {
        receiveBid(300, 250, null);
        registerFakeRenderer();

        RenderingTestUtils.getBannerEventListener(bannerView)
                .onAdFailed(new AdException(AdException.THIRD_PARTY, "GAM SDK - no fill."));
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        assertEquals(new AdSize(300, 250), bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_PrebidThenAdServerThenPrebid_TracksDisplayedCreative() throws IllegalAccessException {
        displayPrebidAd(300, 250, null);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();
        assertEquals(new AdSize(300, 250), bannerView.getCreativeSize());

        receiveBid(300, 250, null);
        RenderingTestUtils.getBannerEventListener(bannerView).onAdServerWin(new View(mockContext), new AdSize(320, 50));
        assertEquals(new AdSize(320, 50), bannerView.getCreativeSize());

        displayPrebidAd(728, 90, null);
        assertNull(bannerView.getCreativeSize());
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();
        assertEquals(new AdSize(728, 90), bannerView.getCreativeSize());
    }

    @Test
    public void onAdServerWin_DestroysPreviousPrebidCreative() throws IllegalAccessException {
        RenderingTestUtils.getBannerEventListener(bannerView).onAdServerWin(new View(mockContext), new AdSize(300, 250));

        verify(mockDisplayView).destroy();
        assertNull(WhiteBox.field(BannerView.class, "displayView").get(bannerView));
    }

    @Test
    public void creativeSize_WhileRefreshIsInFlight_KeepsDisplayedCreativeSize() throws IllegalAccessException {
        displayPrebidAd(300, 250, null);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        receiveBid(320, 50, null);

        assertEquals(new AdSize(300, 250), bannerView.getCreativeSize());

        RenderingTestUtils.getBannerEventListener(bannerView).onPrebidSdkWin();
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        assertEquals(new AdSize(320, 50), bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_WhenRefreshFindsNoBid_KeepsDisplayedCreativeSize() throws IllegalAccessException {
        displayPrebidAd(300, 250, null);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        RenderingTestUtils.getBidRequesterListener(bannerView).onError(new AdException(AdException.NO_BIDS, "No bids"));
        RenderingTestUtils.getBannerEventListener(bannerView).onPrebidSdkWin();

        verify(mockBannerListener).onAdFailed(eq(bannerView), any(AdException.class));
        assertEquals(new AdSize(300, 250), bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_WhenCreativeFailsToRender_IsNull() throws IllegalAccessException {
        displayPrebidAd(320, 50, null);
        final DisplayViewListener displayViewListener = RenderingTestUtils.getDisplayViewListener(bannerView);

        displayViewListener.onAdFailed(new AdException(AdException.INTERNAL_ERROR, ""));
        assertNull(bannerView.getCreativeSize());

        // The failed creative's size is discarded, not published by a later callback.
        displayViewListener.onAdLoaded();
        assertNull(bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_WhenExpiredAdIsRemoved_IsNull() throws IllegalAccessException {
        bannerView.setAutoRefreshDelay(30);
        displayPrebidAd(320, 50, 1);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        verify(mockBannerListener).onAdExpired(bannerView);
        assertNull(bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_WhenExpiredAdIsKept_KeepsSize() throws IllegalAccessException {
        displayPrebidAd(320, 50, 1);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        verify(mockBannerListener).onAdExpired(bannerView);
        assertEquals(new AdSize(320, 50), bannerView.getCreativeSize());
    }

    @Test
    public void creativeSize_AfterDestroy_IsNull() throws IllegalAccessException {
        displayPrebidAd(320, 50, null);
        RenderingTestUtils.getDisplayViewListener(bannerView).onAdLoaded();

        bannerView.destroy();

        assertNull(bannerView.getCreativeSize());
    }

    /**
     * Receives a bid and lets Prebid win the ad server request, so its creative starts loading.
     */
    private void displayPrebidAd(int width, int height, Integer expirationTimeSeconds) {
        registerFakeRenderer();
        receiveBid(width, height, expirationTimeSeconds);
        RenderingTestUtils.getBannerEventListener(bannerView).onPrebidSdkWin();
    }

    /**
     * Replaces the default renderer with one that returns a fresh plain view, so a Prebid win can be
     * displayed without rendering a real creative.
     */
    private void registerFakeRenderer() {
        if (fakeRenderer != null) {
            return;
        }
        fakeRenderer = mock(PrebidMobilePluginRenderer.class);
        when(fakeRenderer.getName()).thenReturn(PrebidMobilePluginRegister.PREBID_MOBILE_RENDERER_NAME);
        when(fakeRenderer.getVersion()).thenReturn("1.0");
        when(fakeRenderer.isSupportRenderingFor(any())).thenReturn(true);
        when(fakeRenderer.createBannerAdView(any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> new View(mockContext));

        final PrebidMobilePluginRegister register = PrebidMobilePluginRegister.getInstance();
        previousDefaultRenderer = register.getDefaultPluginRenderer();
        register.registerPlugin(fakeRenderer);
    }
    //endregion ================= Creative size

}
