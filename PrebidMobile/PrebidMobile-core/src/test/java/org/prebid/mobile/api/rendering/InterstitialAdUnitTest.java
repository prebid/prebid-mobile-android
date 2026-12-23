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
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.MockitoAnnotations;
import org.prebid.mobile.AdSize;
import org.prebid.mobile.PrebidMobile;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.data.AdUnitFormat;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.api.rendering.listeners.InterstitialAdUnitListener;
import org.prebid.mobile.api.rendering.pluginrenderer.PrebidMobilePluginRegister;
import org.prebid.mobile.api.rendering.pluginrenderer.PrebidMobilePluginRenderer;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.rendering.bidding.data.bid.Bid;
import org.prebid.mobile.rendering.bidding.data.bid.BidResponse;
import org.prebid.mobile.rendering.bidding.display.InterstitialController;
import org.prebid.mobile.rendering.bidding.interfaces.InterstitialEventHandler;
import org.prebid.mobile.rendering.bidding.interfaces.StandaloneInterstitialEventHandler;
import org.prebid.mobile.rendering.bidding.listeners.BidRequesterListener;
import org.prebid.mobile.rendering.bidding.listeners.InterstitialEventListener;
import org.prebid.mobile.rendering.bidding.loader.BidLoader;
import org.prebid.mobile.rendering.models.AdPosition;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.Imp;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.MobileSdkPassThrough;
import org.prebid.mobile.rendering.networking.WinNotifier;
import org.prebid.mobile.rendering.networking.parameters.AdRequestInput;
import org.prebid.mobile.rendering.networking.parameters.BasicParameterBuilder;
import org.prebid.mobile.test.utils.WhiteBox;
import org.prebid.mobile.testutils.FakePrebidMobilePluginRenderer;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;

import java.util.EnumSet;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import static org.prebid.mobile.api.rendering.BaseInterstitialAdUnit.InterstitialAdUnitState.*;
import static org.prebid.mobile.api.rendering.pluginrenderer.PrebidMobilePluginRegister.PREBID_MOBILE_RENDERER_NAME;

@RunWith(RobolectricTestRunner.class)
public class InterstitialAdUnitTest {

    private static final String CONFIGURATION_ID = "12345678";
    private static final AdSize AD_SIZE = new AdSize(320, 480);

    private InterstitialAdUnit interstitialAdUnit;
    private Context context;

    @Mock
    BidLoader mockBidLoader;
    @Mock
    InterstitialAdUnitListener mockInterstitialAdUnitListener;
    @Mock
    InterstitialEventHandler mockInterstitialEventHandler;
    @Mock
    InterstitialController mockInterstitialController;

    private PrebidMobilePluginRenderer defaultRendererBeforeTest;

    @Before
    public void setup() {
        MockitoAnnotations.initMocks(this);
        defaultRendererBeforeTest = PrebidMobilePluginRegister.getInstance().getDefaultPluginRenderer();

        context = Robolectric.buildActivity(Activity.class).create().get();

        interstitialAdUnit = new InterstitialAdUnit(context, CONFIGURATION_ID, mockInterstitialEventHandler);
        interstitialAdUnit.setMinSizePercentage(AD_SIZE);

        interstitialAdUnit.setInterstitialAdUnitListener(mockInterstitialAdUnitListener);
        WhiteBox.setInternalState(interstitialAdUnit, "bidLoader", mockBidLoader);
        WhiteBox.setInternalState(interstitialAdUnit, "interstitialController", mockInterstitialController);

        final AdUnitConfiguration adUnitConfig = interstitialAdUnit.config;
        assertEquals(AdPosition.FULLSCREEN.getValue(), adUnitConfig.getAdPositionValue());
    }

    // Tests replace the default Prebid renderer in the global register: put back what was there.
    @After
    public void tearDown() {
        PrebidMobilePluginRegister register = PrebidMobilePluginRegister.getInstance();
        PrebidMobilePluginRenderer current = register.getDefaultPluginRenderer();
        if (current != null) {
            register.unregisterPlugin(current);
        }
        if (defaultRendererBeforeTest != null) {
            register.registerPlugin(defaultRendererBeforeTest);
        }
    }

    @Test
    public void createInterstitialAdUnit_BothDefaultAdUnitFormats() {
        InterstitialAdUnit interstitialAdUnit = new InterstitialAdUnit(
                context,
                CONFIGURATION_ID
        );

        EnumSet<AdFormat> adFormats = interstitialAdUnit.config.getAdFormats();
        assertEquals(EnumSet.of(AdFormat.INTERSTITIAL, AdFormat.VAST), adFormats);
    }

    @Test
    public void createInterstitialAdUnitOtherConstructor_BothDefaultAdUnitFormats() {
        InterstitialAdUnit interstitialAdUnit = new InterstitialAdUnit(
                context,
                CONFIGURATION_ID,
                mock(InterstitialEventHandler.class)
        );

        EnumSet<AdFormat> adFormats = interstitialAdUnit.config.getAdFormats();
        assertEquals(EnumSet.of(AdFormat.INTERSTITIAL, AdFormat.VAST), adFormats);
    }

    @Test
    public void createInterstitialAdUnitNoEventHandler_InstanceCreatedStandaloneEventHandlerProvidedBidLoaderIsNotNull() {
        InterstitialAdUnit interstitialAdUnit = new InterstitialAdUnit(
            context,
            CONFIGURATION_ID,
            EnumSet.of(AdUnitFormat.VIDEO)
        );

        Object eventHandler = WhiteBox.getInternalState(interstitialAdUnit, "eventHandler");
        BidLoader bidLoader = ((BidLoader) WhiteBox.getInternalState(interstitialAdUnit, "bidLoader"));

        assertNotNull(interstitialAdUnit);
        assertTrue(eventHandler instanceof StandaloneInterstitialEventHandler);
        assertNotNull(bidLoader);
        assertEquals(EnumSet.of(AdFormat.INTERSTITIAL, AdFormat.VAST), interstitialAdUnit.config.getAdFormats());
        assertTrue(interstitialAdUnit.config.isFullScreen());
    }

    @Test
    public void videoOnly_RequestsNoBannerAndIsStillInterstitial() {
        InterstitialAdUnit interstitialAdUnit = new InterstitialAdUnit(
                context,
                CONFIGURATION_ID,
                EnumSet.of(AdUnitFormat.VIDEO)
        );

        Imp imp = buildImp(interstitialAdUnit.config);

        assertNull(imp.banner);
        assertNotNull(imp.video);
        assertEquals(Integer.valueOf(1), imp.instl);
    }

    // The renderers in the request and the one for the response are chosen by the formats
    @Test
    public void videoOnly_MatchesARendererThatChecksForInterstitial() {
        PrebidMobilePluginRenderer renderer = mock(PrebidMobilePluginRenderer.class);
        when(renderer.getName()).thenReturn("InterstitialRenderer");
        when(renderer.getVersion()).thenReturn("1.0");
        when(renderer.isSupportRenderingFor(any())).thenAnswer(invocation ->
                ((AdUnitConfiguration) invocation.getArgument(0)).isAdType(AdFormat.INTERSTITIAL));
        PrebidMobilePluginRegister register = PrebidMobilePluginRegister.getInstance();
        register.registerPlugin(renderer);
        try {
            InterstitialAdUnit interstitialAdUnit = new InterstitialAdUnit(
                    context,
                    CONFIGURATION_ID,
                    EnumSet.of(AdUnitFormat.VIDEO)
            );

            assertTrue(register.getRTBListOfRenderersFor(interstitialAdUnit.config).contains(renderer));
        } finally {
            register.unregisterPlugin(renderer);
        }
    }

    private Imp buildImp(AdUnitConfiguration config) {
        AdRequestInput adRequestInput = new AdRequestInput();
        new BasicParameterBuilder(config, context.getResources(), true).appendBuilderParameters(adRequestInput);
        return adRequestInput.getBidRequest().getImp().get(0);
    }

    @Test
    public void createInterstitialAdUnitWithoutFormats_RequestsADisplayInterstitial() {
        InterstitialAdUnit interstitialAdUnit = new InterstitialAdUnit(
                context,
                CONFIGURATION_ID,
                EnumSet.noneOf(AdUnitFormat.class)
        );

        assertEquals(EnumSet.of(AdFormat.INTERSTITIAL), interstitialAdUnit.config.getAdFormats());
        assertNotNull(buildImp(interstitialAdUnit.config).banner);
    }

    @Test
    public void createInterstitialAdUnitWithBannerParameter_AdFormatMustBeInterstitial() {
        InterstitialAdUnit interstitialAdUnit = new InterstitialAdUnit(
                context,
                CONFIGURATION_ID,
                EnumSet.of(AdUnitFormat.BANNER)
        );

        assertEquals(EnumSet.of(AdFormat.INTERSTITIAL), interstitialAdUnit.config.getAdFormats());
    }

    @Test
    public void loadAdWithNullBidLoader_NoExceptionIsThrown() {
        WhiteBox.setInternalState(interstitialAdUnit, "bidLoader", null);

        interstitialAdUnit.loadAd();
    }

    @Test
    public void loadAdWithInvalidInterstitialAdState_DoNothing() {
        RenderingTestUtils.changeInterstitialState(interstitialAdUnit, LOADING);
        interstitialAdUnit.loadAd();
        verifyNoInteractions(mockBidLoader);

        RenderingTestUtils.changeInterstitialState(interstitialAdUnit, BaseInterstitialAdUnit.InterstitialAdUnitState.READY_TO_DISPLAY_PREBID);
        interstitialAdUnit.loadAd();
        verifyNoInteractions(mockBidLoader);

        RenderingTestUtils.changeInterstitialState(interstitialAdUnit, BaseInterstitialAdUnit.InterstitialAdUnitState.READY_TO_DISPLAY_GAM);
        interstitialAdUnit.loadAd();
        verifyNoInteractions(mockBidLoader);

        RenderingTestUtils.changeInterstitialState(interstitialAdUnit, BaseInterstitialAdUnit.InterstitialAdUnitState.PREBID_LOADING);
        interstitialAdUnit.loadAd();
        verifyNoInteractions(mockBidLoader);
    }

    @Test
    public void loadAdWithValidBidLoaderAndAdUnitState_ExecuteBidLoad() {
        interstitialAdUnit.loadAd();

        verify(mockBidLoader, times(1)).load();
    }

    @Test
    public void showWhenAuctionWinnerIsNotReadyToDisplay_DoNothing() {
        interstitialAdUnit.show();

        verify(mockInterstitialEventHandler, times(0)).show();
    }

    @Test
    public void showWhenAuctionWinnerIsGAM_ShowGam() {
        RenderingTestUtils.changeInterstitialState(interstitialAdUnit, READY_TO_DISPLAY_GAM);

        interstitialAdUnit.show();

        verify(mockInterstitialEventHandler, times(1)).show();
    }

    @Test
    public void showWhenAuctionWinnerIsPrebid_ShowPrebid() {
        final InterstitialController mockInterstitialController = mock(InterstitialController.class);

        RenderingTestUtils.changeInterstitialState(interstitialAdUnit, READY_TO_DISPLAY_PREBID);

        WhiteBox.setInternalState(interstitialAdUnit, "interstitialController", mockInterstitialController);
        interstitialAdUnit.show();

        verify(mockInterstitialController, times(1)).show();
    }

    @Test
    public void isLoadedWhenAuctionIsNotReadyForDisplay_ReturnFalse() {
        RenderingTestUtils.changeInterstitialState(interstitialAdUnit, READY_FOR_LOAD);
        assertFalse(interstitialAdUnit.isLoaded());

        RenderingTestUtils.changeInterstitialState(interstitialAdUnit, LOADING);
        assertFalse(interstitialAdUnit.isLoaded());

        RenderingTestUtils.changeInterstitialState(interstitialAdUnit, PREBID_LOADING);
        assertFalse(interstitialAdUnit.isLoaded());
    }

    @Test
    public void isLoadedWhenAuctionIsReadyForDisplay_ReturnTrue() {
        RenderingTestUtils.changeInterstitialState(interstitialAdUnit, READY_TO_DISPLAY_PREBID);
        assertTrue(interstitialAdUnit.isLoaded());

        RenderingTestUtils.changeInterstitialState(interstitialAdUnit, READY_TO_DISPLAY_GAM);
        assertTrue(interstitialAdUnit.isLoaded());
    }

    @Test
    public void whenReadyAdExpires_NotifyListenerAndKeepAdLoaded() {
        receiveBid(1);
        interstitialAdUnit.controllerListener.onInterstitialReadyForDisplay();

        assertTrue(interstitialAdUnit.isLoaded());

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertTrue(interstitialAdUnit.isExpired());
        assertTrue(interstitialAdUnit.isLoaded());
        assertEquals(READY_TO_DISPLAY_PREBID, interstitialAdUnit.getAdUnitState());
        verify(mockInterstitialController, never()).destroy();
        verify(mockInterstitialAdUnitListener, times(1)).onAdExpired(interstitialAdUnit);
    }

    @Test
    public void whenBidExpiresWhileAdIsLoading_NotifyExpiredRightAfterLoaded() {
        receiveBid(1);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        verify(mockInterstitialAdUnitListener, never()).onAdExpired(interstitialAdUnit);

        interstitialAdUnit.controllerListener.onInterstitialReadyForDisplay();

        InOrder inOrder = inOrder(mockInterstitialAdUnitListener);
        inOrder.verify(mockInterstitialAdUnitListener).onAdLoaded(interstitialAdUnit);
        inOrder.verify(mockInterstitialAdUnitListener).onAdExpired(interstitialAdUnit);
        assertTrue(interstitialAdUnit.isExpired());
        assertTrue(interstitialAdUnit.isLoaded());
    }

    @Test
    public void whenCreativeLoadsSlowly_ExpirationStillCountsFromBidReceipt() {
        receiveBid(2);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
        interstitialAdUnit.controllerListener.onInterstitialReadyForDisplay();

        verify(mockInterstitialAdUnitListener, never()).onAdExpired(interstitialAdUnit);

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        verify(mockInterstitialAdUnitListener).onAdExpired(interstitialAdUnit);
    }

    @Test
    public void showWhenReadyAdExpired_ShowPrebid() {
        receiveBid(1);
        interstitialAdUnit.controllerListener.onInterstitialReadyForDisplay();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        interstitialAdUnit.show();

        verify(mockInterstitialController).show();
    }

    @Test
    public void loadAdWhenReadyAdExpired_ReleaseExpiredAdAndLoadNewOne() {
        receiveBid(1);
        interstitialAdUnit.controllerListener.onInterstitialReadyForDisplay();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        interstitialAdUnit.loadAd();

        assertFalse(interstitialAdUnit.isExpired());
        assertFalse(interstitialAdUnit.isLoaded());
        verify(mockInterstitialController).destroy();
        verify(mockBidLoader).load();
    }

    @Test
    public void whenDisplayedAdExpirationTimerFires_DoNotNotifyExpired() {
        receiveBid(1);
        interstitialAdUnit.controllerListener.onInterstitialReadyForDisplay();
        interstitialAdUnit.controllerListener.onInterstitialDisplayed();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertFalse(interstitialAdUnit.isExpired());
        verify(mockInterstitialController, never()).destroy();
        verify(mockInterstitialAdUnitListener, never()).onAdExpired(interstitialAdUnit);
    }

    @Test
    public void whenAdServerWins_DoNotNotifyExpired() {
        receiveBid(1);
        RenderingTestUtils.getInterstitialEventListener(interstitialAdUnit).onAdServerWin();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertFalse(interstitialAdUnit.isExpired());
        assertTrue(interstitialAdUnit.isLoaded());
        verify(mockInterstitialAdUnitListener, never()).onAdExpired(interstitialAdUnit);
    }

    @Test
    public void whenDestroyedBeforeExpiration_DoNotNotifyExpired() {
        receiveBid(1);
        interstitialAdUnit.controllerListener.onInterstitialReadyForDisplay();
        interstitialAdUnit.destroy();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertFalse(interstitialAdUnit.isExpired());
        verify(mockInterstitialAdUnitListener, never()).onAdExpired(interstitialAdUnit);
    }

    @Test
    public void whenLoadAdBeforeExpiration_DoNotNotifyExpiredFromPreviousTimer() {
        receiveBid(1);
        interstitialAdUnit.controllerListener.onInterstitialReadyForDisplay();
        RenderingTestUtils.changeInterstitialState(interstitialAdUnit, READY_FOR_LOAD);

        interstitialAdUnit.loadAd();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertFalse(interstitialAdUnit.isExpired());
        verify(mockBidLoader).load();
        verify(mockInterstitialAdUnitListener, never()).onAdExpired(interstitialAdUnit);
    }

    @Test
    public void whenReadyWithoutExpiration_DoNotNotifyExpired() {
        receiveBid(null);
        interstitialAdUnit.controllerListener.onInterstitialReadyForDisplay();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertFalse(interstitialAdUnit.isExpired());
        assertTrue(interstitialAdUnit.isLoaded());
        verify(mockInterstitialAdUnitListener, never()).onAdExpired(interstitialAdUnit);
    }

    @Test
    public void destroy_DestroyEventHandlerAndBidLoader() {
        interstitialAdUnit.destroy();

        verify(mockInterstitialEventHandler).destroy();
        verify(mockBidLoader).destroy();
        verify(mockInterstitialController).destroy();
    }

    //region ======================= BidRequestListener tests
    @Test
    public void onFetchComplete_ChangeInterstitialStateToLoadingAndRequestAdWithBid() {
        final BidResponse mockBidResponse = mock(BidResponse.class);
        final Bid mockBid = mock(Bid.class);

        when(mockBidResponse.getWinningBid()).thenReturn(mockBid);

        BidRequesterListener listener = RenderingTestUtils.getBidRequesterListener(interstitialAdUnit);
        listener.onFetchCompleted(mockBidResponse);

        verify(mockInterstitialEventHandler, times(1)).requestAdWithBid(eq(mockBid));
        assertEquals(LOADING, interstitialAdUnit.getAdUnitState());
    }

    @Test
    public void onError_RequestAdWitNullBid() {
        BidRequesterListener listener = RenderingTestUtils.getBidRequesterListener(interstitialAdUnit);
        listener.onError(any());

        verify(mockInterstitialEventHandler, times(1)).requestAdWithBid(eq(null));
    }
    //endregion ======================= BidRequestListener tests

    //region ================= EventListener tests
    @Test
    public void onPrebidSdkWinAndWinnerBidIsNull_AdStatusReadyForLoadNotifyErrorListener() {
        final InterstitialEventListener eventListener = RenderingTestUtils.getInterstitialEventListener(interstitialAdUnit);

        eventListener.onPrebidSdkWin();

        verify(mockInterstitialAdUnitListener, times(1)).onAdFailed(eq(interstitialAdUnit), any(AdException.class));
        assertEquals(READY_FOR_LOAD, interstitialAdUnit.getAdUnitState());
    }

    @Test
    public void onAdServerWin_AdStatusReadyToDisplayGAMNotifyAdLoaded() {
        final InterstitialEventListener eventListener = RenderingTestUtils.getInterstitialEventListener(interstitialAdUnit);

        eventListener.onAdServerWin();

        assertEquals(BaseInterstitialAdUnit.InterstitialAdUnitState.READY_TO_DISPLAY_GAM, interstitialAdUnit.getAdUnitState());
        verify(mockInterstitialAdUnitListener, times(1)).onAdLoaded(interstitialAdUnit);
    }

    @Test
    public void onFailedAndNoWinnerBid_AdStatusReadyForLoadNotifyErrorListener() {
        final AdException exception = new AdException(AdException.INTERNAL_ERROR, "GAM error");
        final InterstitialEventListener eventListener = RenderingTestUtils.getInterstitialEventListener(interstitialAdUnit);

        eventListener.onAdFailed(exception);

        verify(mockInterstitialAdUnitListener, times(1)).onAdFailed(interstitialAdUnit, new AdException(AdException.NO_BIDS, "GAM status: \"SDK internal error: GAM error\". Prebid status: \"SDK internal error: Unknown exception\""));
        assertEquals(READY_FOR_LOAD, interstitialAdUnit.getAdUnitState());
    }

    @Test
    public void onFailedAndWithWinnerBid_ExecuteInterstitialControllerLoadAd() {
        final BidResponse mockBidResponse = mock(BidResponse.class);
        final InterstitialController mockInterstitialController = mock(InterstitialController.class);
        final Bid mockBid = mock(Bid.class);
        final InterstitialEventListener spyEventListener = spy(RenderingTestUtils.getInterstitialEventListener(interstitialAdUnit));
        when(mockBidResponse.getWinningBid()).thenReturn(mockBid);
        PrebidMobilePluginRenderer fakePrebidRenderer = FakePrebidMobilePluginRenderer.getFakePrebidRenderer(mockInterstitialController, null, true, PREBID_MOBILE_RENDERER_NAME, "1.0");
        // A renderer whose name is already registered is ignored, so replace it.
        PrebidMobile.unregisterPluginRenderer(fakePrebidRenderer);
        PrebidMobile.registerPluginRenderer(fakePrebidRenderer);

        WhiteBox.setInternalState(interstitialAdUnit, "bidResponse", mockBidResponse);
        WhiteBox.setInternalState(interstitialAdUnit, "interstitialController", mockInterstitialController);

        spyEventListener.onAdFailed(new AdException(AdException.INTERNAL_ERROR, "Test"));

        verify(spyEventListener, times(1)).onPrebidSdkWin();
        verify(mockInterstitialController, times(1)).loadAd(any(), any());
    }

    @Test
    public void onPrebidSdkWin_pluginRendererOwnController_sendsWinNoticeAndLoadsAd() {
        final BidResponse mockBidResponse = mock(BidResponse.class);
        when(mockBidResponse.getWinningBid()).thenReturn(mock(Bid.class));
        when(mockBidResponse.getPreferredPluginRendererName()).thenReturn("CustomRenderer");
        when(mockBidResponse.getPreferredPluginRendererVersion()).thenReturn("2.0");

        final PrebidMobileInterstitialControllerInterface pluginController = mock(PrebidMobileInterstitialControllerInterface.class);
        final PrebidMobilePluginRenderer pluginRenderer = spy(
                FakePrebidMobilePluginRenderer.getFakePrebidRenderer(null, null, true, "CustomRenderer", "2.0")
        );
        doReturn(pluginController).when(pluginRenderer).createInterstitialController(any(), any(), any(), any());
        PrebidMobile.registerPluginRenderer(pluginRenderer);
        WhiteBox.setInternalState(interstitialAdUnit, "bidResponse", mockBidResponse);

        try (MockedConstruction<WinNotifier> winNotifiers = mockConstruction(WinNotifier.class)) {
            RenderingTestUtils.getInterstitialEventListener(interstitialAdUnit).onPrebidSdkWin();

            assertEquals(1, winNotifiers.constructed().size());
            verify(winNotifiers.constructed().get(0)).notifyWin(eq(mockBidResponse), any());
        } finally {
            PrebidMobilePluginRegister.getInstance().unregisterPlugin(pluginRenderer);
        }
        verify(pluginController).loadAd(any(), eq(mockBidResponse));
    }

    // The renderer works on a copy: a server side ismuted mutes this ad and never reaches the ad
    // unit's own configuration, so the next load starts from the publisher's setting again.
    @Test
    public void onPrebidSdkWin_serverIsMuted_rendersFromAMutedCopyAndKeepsTheAdUnitUnmuted() throws Exception {
        interstitialAdUnit.setIsMuted(false);
        final BidResponse mockBidResponse = mockBidResponseWithServerIsMuted();
        final InterstitialController mockInterstitialController = mock(InterstitialController.class);
        PrebidMobilePluginRenderer fakePrebidRenderer = FakePrebidMobilePluginRenderer.getFakePrebidRenderer(
                mockInterstitialController, null, true, PREBID_MOBILE_RENDERER_NAME, "1.0"
        );
        // A renderer whose name is already registered is ignored, so replace it.
        PrebidMobile.unregisterPluginRenderer(fakePrebidRenderer);
        PrebidMobile.registerPluginRenderer(fakePrebidRenderer);
        WhiteBox.setInternalState(interstitialAdUnit, "bidResponse", mockBidResponse);

        RenderingTestUtils.getInterstitialEventListener(interstitialAdUnit).onPrebidSdkWin();

        ArgumentCaptor<AdUnitConfiguration> rendered = ArgumentCaptor.forClass(AdUnitConfiguration.class);
        verify(mockInterstitialController).loadAd(rendered.capture(), eq(mockBidResponse));
        assertNotSame("A renderer must never be handed the ad unit's own configuration", interstitialAdUnit.config, rendered.getValue());
        assertTrue(rendered.getValue().isMuted());
        assertFalse("The server value must not be written back into the ad unit", interstitialAdUnit.config.isMuted());
    }

    // A plugin renderer's controller gets the same copy, with the server's rendering controls applied.
    @Test
    public void onPrebidSdkWin_pluginRendererOwnController_getsTheServerRenderingControls() throws Exception {
        final BidResponse mockBidResponse = mockBidResponseWithServerIsMuted();
        when(mockBidResponse.getPreferredPluginRendererName()).thenReturn("CustomRenderer");
        when(mockBidResponse.getPreferredPluginRendererVersion()).thenReturn("2.0");
        final PrebidMobileInterstitialControllerInterface pluginController = mock(PrebidMobileInterstitialControllerInterface.class);
        final PrebidMobilePluginRenderer pluginRenderer = spy(
                FakePrebidMobilePluginRenderer.getFakePrebidRenderer(null, null, true, "CustomRenderer", "2.0")
        );
        doReturn(pluginController).when(pluginRenderer).createInterstitialController(any(), any(), any(), any());
        PrebidMobile.registerPluginRenderer(pluginRenderer);
        WhiteBox.setInternalState(interstitialAdUnit, "bidResponse", mockBidResponse);

        ArgumentCaptor<AdUnitConfiguration> created = ArgumentCaptor.forClass(AdUnitConfiguration.class);
        ArgumentCaptor<AdUnitConfiguration> loaded = ArgumentCaptor.forClass(AdUnitConfiguration.class);
        try (MockedConstruction<WinNotifier> ignored = mockConstruction(WinNotifier.class)) {
            RenderingTestUtils.getInterstitialEventListener(interstitialAdUnit).onPrebidSdkWin();

            verify(pluginRenderer).createInterstitialController(any(), any(), created.capture(), eq(mockBidResponse));
            verify(pluginController).loadAd(loaded.capture(), eq(mockBidResponse));
        } finally {
            PrebidMobilePluginRegister.getInstance().unregisterPlugin(pluginRenderer);
        }
        assertSame(created.getValue(), loaded.getValue());
        assertNotSame(interstitialAdUnit.config, loaded.getValue());
        assertTrue(loaded.getValue().isMuted());
        assertFalse(interstitialAdUnit.config.isMuted());
    }

    private static BidResponse mockBidResponseWithServerIsMuted() throws Exception {
        BidResponse mockBidResponse = mock(BidResponse.class);
        when(mockBidResponse.getWinningBid()).thenReturn(mock(Bid.class));
        when(mockBidResponse.getMobileSdkPassThrough()).thenReturn(MobileSdkPassThrough.create(new JSONObject(
                "{\"prebid\":{\"passthrough\":[{\"type\":\"prebidmobilesdk\",\"adconfiguration\":{\"ismuted\":true}}]}}"
        )));
        return mockBidResponse;
    }

    @Test
    public void onAdClosed_NotifyAdClosedListener() {
        final InterstitialEventListener eventListener = RenderingTestUtils.getInterstitialEventListener(interstitialAdUnit);
        eventListener.onAdClosed();

        verify(mockInterstitialAdUnitListener, times(1)).onAdClosed(interstitialAdUnit);
    }
    //endregion ================= EventListener tests

    private void receiveBid(Integer expirationTimeSeconds) {
        BidResponse mockBidResponse = mock(BidResponse.class);
        when(mockBidResponse.getExpirationTimeSeconds()).thenReturn(expirationTimeSeconds);
        RenderingTestUtils.getBidRequesterListener(interstitialAdUnit).onFetchCompleted(mockBidResponse);
    }

}
