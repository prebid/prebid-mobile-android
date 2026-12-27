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
import android.view.View;
import android.widget.FrameLayout;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.rendering.bidding.data.bid.BidResponse;
import org.prebid.mobile.rendering.loading.CreativeFactory;
import org.prebid.mobile.rendering.loading.Transaction;
import org.prebid.mobile.rendering.loading.TransactionManager;
import org.prebid.mobile.rendering.models.CreativeVisibilityTracker;
import org.prebid.mobile.rendering.models.internal.VisibilityTrackerResult;
import org.prebid.mobile.rendering.models.ntv.NativeEventTracker;
import org.prebid.mobile.rendering.utils.exposure.ViewExposure;
import org.prebid.mobile.rendering.video.VideoCreative;
import org.prebid.mobile.rendering.video.VideoCreativeView;
import org.prebid.mobile.rendering.views.AdViewManager;
import org.prebid.mobile.rendering.views.AdViewManagerListener;
import org.prebid.mobile.rendering.views.video.VideoViewListener;
import org.prebid.mobile.test.utils.ResourceUtils;
import org.prebid.mobile.test.utils.WhiteBox;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Collections;
import java.util.EnumSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.*;
import static org.prebid.mobile.api.rendering.VideoView.State.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19)
public class VideoViewTest {

    private static final VisibilityTrackerResult VISIBLE_RESULT = new VisibilityTrackerResult(
        NativeEventTracker.EventType.IMPRESSION,
        new ViewExposure(),
        true,
        true
    );
    private static final VisibilityTrackerResult INVISIBLE_RESULT = new VisibilityTrackerResult(
        NativeEventTracker.EventType.IMPRESSION,
        new ViewExposure(),
        false,
        true
    );

    private Context context;

    private VideoView videoView;
    private AdViewManagerListener adViewManagerListener;

    @Mock public AdViewManager mockAdViewManager;
    @Mock public VideoViewListener mockVideoViewListener;
    @Mock private CreativeVisibilityTracker mockVisibilityTracker;
    private CreativeVisibilityTracker.VisibilityTrackerListener visibilityTrackerListener;

    @Before
    public void setup() throws AdException {
        MockitoAnnotations.initMocks(this);
        context = Robolectric.buildActivity(Activity.class).create().get();

        videoView = new VideoView(context);

        WhiteBox.setInternalState(videoView, "visibilityTracker", mockVisibilityTracker);
        WhiteBox.setInternalState(videoView, "adViewManager", mockAdViewManager);
        visibilityTrackerListener = WhiteBox.getInternalState(videoView, "visibilityTrackerListener");
        adViewManagerListener = WhiteBox.getInternalState(videoView, "onAdViewManagerListener");

        videoView.setVideoViewListener(mockVideoViewListener);
    }

    @Test
    public void videoViewConstructor_InstanceNotNull() throws Exception {
        VideoView videoView = new VideoView(context);
        VideoView secondVideoView = new VideoView(context, mock(AdUnitConfiguration.class));

        assertNotNull(videoView);
        assertNotNull(secondVideoView);
    }

    @Test
    public void notifyErrorListeners_InvokeOnLoadFailed() {
        AdException adException = new AdException(AdException.INTERNAL_ERROR, AdException.INIT_ERROR);
        videoView.notifyErrorListeners(adException);

        verify(mockVideoViewListener).onLoadFailed(videoView, adException);
    }

    @Test
    public void destroy() {
        videoView.destroy();
    }

    @Test
    public void play_StateNotStarted_AdViewManagerShow() {
        changeVideoViewState(PLAYBACK_NOT_STARTED);

        videoView.play();

        verify(mockAdViewManager).show();
        assertEquals(PLAYING, getVideoViewState());
    }

    @Test
    public void play_StateInvalid_DoNothing() {
        // initial state
        videoView.play();

        changeVideoViewState(PLAYING);
        videoView.play();

        changeVideoViewState(PAUSED_BY_USER);
        videoView.play();

        changeVideoViewState(PAUSED_AUTO);
        videoView.play();

        changeVideoViewState(PLAYBACK_FINISHED);
        videoView.play();

        verifyNoInteractions(mockAdViewManager);
    }

    @Test
    public void loadAd_LoadBidTransaction() {
        final AdUnitConfiguration adUnitConfiguration = new AdUnitConfiguration();
        final BidResponse bidResponse = new BidResponse("", new AdUnitConfiguration());

        videoView.loadAd(adUnitConfiguration, bidResponse);

        verify(mockAdViewManager).loadBidTransaction(adUnitConfiguration, bidResponse);
    }

    @Test
    public void loadAd_vastXml_StopVisibilityTrackingChangeStateToUndefined() {
        changeVideoViewState(PAUSED_AUTO);

        videoView.loadAd(new AdUnitConfiguration(), "somexml");
        VideoView.State stateAfterLoad = WhiteBox.getInternalState(videoView, "videoViewState");

        assertEquals(UNDEFINED, stateAfterLoad);
        verify(mockVisibilityTracker).stopVisibilityCheck();
    }

    @Test
    public void mute_InvokeAdViewManager() {
        videoView.mute(true);
        verify(mockAdViewManager).mute();

        videoView.mute(false);
        verify(mockAdViewManager).unmute();
    }

    @Test
    public void setAutoPlayDisabled_StopVisibilityTracker() {
        videoView.setAutoPlay(false);

        verify(mockVisibilityTracker).stopVisibilityCheck();
    }

    @Test
    public void setAutoPlayEnabled_DoNothing() {
        videoView.setAutoPlay(true);

        verifyNoInteractions(mockVisibilityTracker);
    }

    @Test
    public void pause_StatePlaying_InvokeAdViewManagerAndChangeState() {
        changeVideoViewState(PLAYING);
        videoView.pause();

        verify(mockAdViewManager).pause();
        assertEquals(PAUSED_BY_USER, getVideoViewState());
    }

    @Test
    public void pause_StateInvalid_DoNothing() {
        changeVideoViewState(PLAYBACK_FINISHED);
        videoView.pause();

        changeVideoViewState(UNDEFINED);
        videoView.pause();

        changeVideoViewState(PAUSED_AUTO);
        videoView.pause();

        changeVideoViewState(PAUSED_BY_USER);
        videoView.pause();

        changeVideoViewState(PLAYBACK_NOT_STARTED);
        videoView.pause();

        verifyNoInteractions(mockAdViewManager);
    }

    @Test
    public void resume_StatePausedAutoOrManual_InvokeAdViewManagerAndChangeState() {
        changeVideoViewState(PAUSED_AUTO);
        videoView.resume();

        changeVideoViewState(PAUSED_BY_USER);
        videoView.resume();

        verify(mockAdViewManager, times(2)).resume();
        assertEquals(PLAYING, getVideoViewState());
    }

    @Test
    public void resume_StateInvalid_DoNothing() {
        changeVideoViewState(PLAYBACK_NOT_STARTED);
        videoView.resume();

        changeVideoViewState(UNDEFINED);
        videoView.resume();

        changeVideoViewState(PLAYING);
        videoView.resume();

        changeVideoViewState(PLAYBACK_FINISHED);
        videoView.resume();

        verifyNoInteractions(mockAdViewManager);
    }

    @Test
    public void handleVisibilityChange_visible_validPlayState_ExecutePlay() {

        changeVideoViewState(PLAYBACK_NOT_STARTED);
        VisibilityTrackerResult result = new VisibilityTrackerResult(
            NativeEventTracker.EventType.IMPRESSION,
            new ViewExposure(),
            true,
            true
        );

        visibilityTrackerListener.onVisibilityChanged(result);

        verify(mockAdViewManager).show();
        assertEquals(PLAYING, getVideoViewState());
    }

    @Test
    public void handleVisibilityChange_visible_validAutoResumeState_ExecuteResume() {
        changeVideoViewState(PAUSED_AUTO);

        visibilityTrackerListener.onVisibilityChanged(VISIBLE_RESULT);

        verify(mockAdViewManager).resume();
        assertEquals(PLAYING, getVideoViewState());
    }

    @Test
    public void handleVisibilityChange_visible_validAutoPauseState_ExecutePause() {
        changeVideoViewState(PLAYING);

        visibilityTrackerListener.onVisibilityChanged(INVISIBLE_RESULT);

        verify(mockAdViewManager).pause();
        assertEquals(PAUSED_AUTO, getVideoViewState());
    }

    @Test
    public void handleVisibilityChange_visible_invalidState_DoNothing() {
        changeVideoViewState(PAUSED_BY_USER);
        visibilityTrackerListener.onVisibilityChanged(INVISIBLE_RESULT);
        visibilityTrackerListener.onVisibilityChanged(VISIBLE_RESULT);

        changeVideoViewState(UNDEFINED);
        visibilityTrackerListener.onVisibilityChanged(INVISIBLE_RESULT);
        visibilityTrackerListener.onVisibilityChanged(VISIBLE_RESULT);

        changeVideoViewState(PLAYBACK_FINISHED);
        visibilityTrackerListener.onVisibilityChanged(INVISIBLE_RESULT);
        visibilityTrackerListener.onVisibilityChanged(VISIBLE_RESULT);

        verifyNoInteractions(mockAdViewManager);
    }

    @Test
    public void handleWindowFocusChange_autoPlayEnabled_DoNothing() {
        changeVideoViewState(PLAYING);
        videoView.setAutoPlay(true);
        videoView.handleWindowFocusChange(false);

        changeVideoViewState(PAUSED_AUTO);
        videoView.handleWindowFocusChange(true);

        verifyNoInteractions(mockAdViewManager);
    }

    @Test
    public void handleWindowFocusChange_invisible_autoPlayDisabled_stateValid_ExecutePause() {
        videoView.setAutoPlay(false);
        changeVideoViewState(PLAYING);

        videoView.handleWindowFocusChange(false);

        verify(mockAdViewManager).pause();
        assertEquals(PAUSED_AUTO, getVideoViewState());
    }

    @Test
    public void handleWindowFocusChange_visible_autoPlayDisabled_stateValid_ExecuteResume() {
        videoView.setAutoPlay(false);
        changeVideoViewState(PAUSED_AUTO);

        videoView.handleWindowFocusChange(true);

        verify(mockAdViewManager).resume();
        assertEquals(PLAYING, getVideoViewState());
    }

    @Test
    public void handleWindowFocusChange_autoPlayDisabled_stateInValid_DoNothing() {
        changeVideoViewState(PAUSED_BY_USER);
        videoView.handleWindowFocusChange(true);
        videoView.handleWindowFocusChange(false);

        changeVideoViewState(UNDEFINED);
        videoView.handleWindowFocusChange(true);
        videoView.handleWindowFocusChange(false);

        changeVideoViewState(PLAYBACK_FINISHED);
        videoView.handleWindowFocusChange(true);
        videoView.handleWindowFocusChange(false);

        verifyNoInteractions(mockAdViewManager);
    }

    // region =============== AdViewManagerListener
    @Test
    public void adLoaded_autoPlayEnabled_NotifyListener_changeState() {

        adViewManagerListener.adLoaded(null);

        verify(mockVideoViewListener).onLoaded(videoView, null);
        assertEquals(PLAYBACK_NOT_STARTED, getVideoViewState());
    }

    @Test
    public void adLoaded_autoPlayDisabled_NotifyListener_changeState() {
        videoView.setAutoPlay(false);
        reset(mockVisibilityTracker);

        adViewManagerListener.adLoaded(null);

        verify(mockVideoViewListener).onLoaded(videoView, null);
        assertEquals(PLAYBACK_NOT_STARTED, getVideoViewState());
        verifyNoInteractions(mockVisibilityTracker);
    }

    @Test
    public void viewReadyForImmediateDisplay_notShowingEndCard_ShowVideoCreative() {
        final VideoCreativeView mockVideoCreativeView = mock(VideoCreativeView.class);
        when(mockAdViewManager.isNotShowingEndCard()).thenReturn(true);
        when(mockAdViewManager.getAdConfiguration()).thenReturn(new AdUnitConfiguration());

        videoView.setVideoPlayerClick(true);

        adViewManagerListener.viewReadyForImmediateDisplay(mockVideoCreativeView);

        verify(mockVideoViewListener).onDisplayed(eq(videoView));
        verify(mockVideoCreativeView).enableVideoPlayerClick();
        verify(mockVideoCreativeView).showVolumeControls();
    }

    @Test
    public void viewReadyForImmediateDisplay_soundButtonHidden_DoNotShowVolumeControls() {
        final VideoCreativeView mockVideoCreativeView = mock(VideoCreativeView.class);
        when(mockAdViewManager.isNotShowingEndCard()).thenReturn(true);
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsSoundButtonVisible(false);
        when(mockAdViewManager.getAdConfiguration()).thenReturn(configuration);

        adViewManagerListener.viewReadyForImmediateDisplay(mockVideoCreativeView);

        verify(mockVideoCreativeView, never()).showVolumeControls();
    }

    // A configuration that never set the flag, such as the one a plugin renderer or the public
    // VideoView constructor builds, keeps the volume control banner video has always had.
    @Test
    public void viewReadyForImmediateDisplay_soundButtonNotSet_ShowVolumeControls() {
        final VideoCreativeView mockVideoCreativeView = mock(VideoCreativeView.class);
        when(mockAdViewManager.isNotShowingEndCard()).thenReturn(true);
        when(mockAdViewManager.getAdConfiguration()).thenReturn(new AdUnitConfiguration());

        adViewManagerListener.viewReadyForImmediateDisplay(mockVideoCreativeView);

        verify(mockVideoCreativeView).showVolumeControls();
    }

    @Test
    public void viewReadyForImmediateDisplay_soundButtonVisible_ShowVolumeControls() {
        final VideoCreativeView mockVideoCreativeView = mock(VideoCreativeView.class);
        when(mockAdViewManager.isNotShowingEndCard()).thenReturn(true);
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsSoundButtonVisible(true);
        when(mockAdViewManager.getAdConfiguration()).thenReturn(configuration);

        adViewManagerListener.viewReadyForImmediateDisplay(mockVideoCreativeView);

        verify(mockVideoCreativeView).showVolumeControls();
    }

    @Test
    public void viewReadyForImmediateDisplay_hasEndCard_ShowEndCard_noListenerInvocation() {
        final View mockView = mock(View.class);
        reset(mockView);
        when(mockAdViewManager.isNotShowingEndCard()).thenReturn(false);
        when(mockAdViewManager.hasEndCard()).thenReturn(true);

        adViewManagerListener.viewReadyForImmediateDisplay(mockView);

        verify(mockView, times(2)).setLayoutParams(any(FrameLayout.LayoutParams.class));
        verifyNoInteractions(mockVideoViewListener);
    }

    // The ad view manager displays the creative on its own once it is loaded, and the player may still be
    // preparing when the view is first reported visible.
    @Test
    public void loadedAd_DisplayedOnLoad_BecomesVisible_DisplayedOnce() throws Exception {
        VideoCreative mockCreative = mock(VideoCreative.class);
        VideoView videoView = createVideoViewWithLoadedCreative(mockCreative);
        verify(mockCreative).display();

        becomeVisible(videoView);

        verify(mockCreative).display();
        verify(mockVideoViewListener).onDisplayed(videoView);
        assertEquals(PLAYING, WhiteBox.getInternalState(videoView, "videoViewState"));
    }

    // The video plays from the moment it is displayed on load, so it can be paused before the view is first
    // reported visible.
    @Test
    public void loadedAd_DisplayedOnLoad_PausedBeforeVisible_StaysPaused() throws Exception {
        VideoCreative mockCreative = mock(VideoCreative.class);
        VideoView videoView = createVideoViewWithLoadedCreative(mockCreative);
        assertTrue(videoView.isVideoPlaybackInProgress());

        videoView.pause();
        becomeVisible(videoView);

        verify(mockCreative).pause();
        verify(mockCreative, never()).resume();
        verify(mockCreative).display();
        assertEquals(PAUSED_BY_USER, WhiteBox.getInternalState(videoView, "videoViewState"));
    }

    @Test
    public void loadedAd_DisplayedOnLoad_OffScreen_PausedUntilVisible() throws Exception {
        VideoCreative mockCreative = mock(VideoCreative.class);
        VideoView videoView = createVideoViewWithLoadedCreative(mockCreative);

        changeVisibility(videoView, INVISIBLE_RESULT);
        verify(mockCreative).pause();
        assertEquals(PAUSED_AUTO, WhiteBox.getInternalState(videoView, "videoViewState"));

        becomeVisible(videoView);
        verify(mockCreative).resume();
        verify(mockCreative).display();
        assertEquals(PLAYING, WhiteBox.getInternalState(videoView, "videoViewState"));
    }

    @Test
    public void watchAgain_BecomesVisible_DisplayedAgain() throws Exception {
        VideoCreative mockCreative = mock(VideoCreative.class);
        VideoView videoView = createVideoViewWithLoadedCreative(mockCreative);
        becomeVisible(videoView);
        AdViewManager adViewManager = WhiteBox.getInternalState(videoView, "adViewManager");
        adViewManager.creativeDidComplete(mockCreative);

        // The "watch again" button is added on top of the creative.
        videoView.getChildAt(videoView.getChildCount() - 1).performClick();
        becomeVisible(videoView);

        verify(mockCreative, times(2)).display();
        verify(mockVideoViewListener, times(2)).onDisplayed(videoView);
        assertEquals(PLAYING, WhiteBox.getInternalState(videoView, "videoViewState"));
    }

    // Loading a video bid narrows the formats of the configuration to video, so a multiformat banner replays
    // the video like a video only one, and does not replay it on its own when it ends.
    @Test
    public void multiformatBanner_VideoWins_WatchAgain_DisplayedAgain() throws Exception {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setAdFormats(EnumSet.of(AdFormat.BANNER, AdFormat.VAST));
        VideoView videoView = new VideoView(context, configuration);
        videoView.setVideoViewListener(mockVideoViewListener);
        AdViewManager adViewManager = WhiteBox.getInternalState(videoView, "adViewManager");
        TransactionManager transactionManager = WhiteBox.getInternalState(adViewManager, "transactionManager");

        videoView.loadAd(configuration, ResourceUtils.convertResourceToString("vast_inline_linear.xml"));

        Transaction loadingTransaction = WhiteBox.getInternalState(transactionManager, "latestTransaction");
        assertTrue(loadingTransaction.getCreativeFactories().get(0).getCreative() instanceof VideoCreative);
        // Stops the download of the media file, a loaded creative takes its place.
        loadingTransaction.destroy();
        VideoCreative mockCreative = mock(VideoCreative.class);
        transactionManager.onTransactionSuccess(mockLoadedTransaction(mockCreative));
        becomeVisible(videoView);
        verify(mockCreative).display();

        adViewManager.creativeDidComplete(mockCreative);
        verify(mockCreative).display();

        // The "watch again" button is added on top of the creative.
        videoView.getChildAt(videoView.getChildCount() - 1).performClick();
        becomeVisible(videoView);

        verify(mockCreative, times(2)).display();
        verify(mockVideoViewListener, times(2)).onDisplayed(videoView);
        assertEquals(PLAYING, WhiteBox.getInternalState(videoView, "videoViewState"));
    }

    // Only the first ad of a view is displayed on load, the next ones wait for the view to be visible.
    @Test
    public void nextLoadedAd_BecomesVisible_Displayed() throws Exception {
        VideoView videoView = createVideoViewWithLoadedCreative(mock(VideoCreative.class));
        VideoCreative mockNextCreative = mock(VideoCreative.class);

        loadCreative(videoView, mockNextCreative);
        verify(mockNextCreative, never()).display();
        becomeVisible(videoView);

        verify(mockNextCreative).display();
    }

    @Test
    public void failedToLoad_NotifyListener() {
        final AdException expectedException = new AdException(AdException.INTERNAL_ERROR, "message");

        adViewManagerListener.failedToLoad(expectedException);

        verify(mockVideoViewListener).onLoadFailed(videoView, expectedException);
    }

    @Test
    public void videoCreativePlaybackFinished_noEndCard__StopVisibilityTracking_changeState_notifyListener_addWatchAgain() {
        when(mockAdViewManager.isNotShowingEndCard()).thenReturn(true);

        adViewManagerListener.videoCreativePlaybackFinished();

        verify(mockVisibilityTracker).stopVisibilityCheck();
        assertEquals(PLAYBACK_FINISHED, getVideoViewState());
        verify(mockVideoViewListener).onPlayBackCompleted(videoView);
        verify(mockAdViewManager).addObstructions(any());
    }

    @Test
    public void videoCreativePlaybackFinished_hasEndCard__StopVisibilityTracking_changeState_notifyListener() {
        when(mockAdViewManager.isNotShowingEndCard()).thenReturn(false);

        adViewManagerListener.videoCreativePlaybackFinished();

        verify(mockVisibilityTracker).stopVisibilityCheck();
        assertEquals(PLAYBACK_FINISHED, getVideoViewState());
        verify(mockVideoViewListener).onPlayBackCompleted(videoView);
        verify(mockAdViewManager, times(0)).addObstructions(any());
    }

    @Test
    public void creativeClicked_NotifyListener() {
        adViewManagerListener.creativeClicked("test");
        verify(mockVideoViewListener).onClickThroughOpened(videoView);
    }

    @Test
    public void creativeMuted_NotifyListener() {
        adViewManagerListener.creativeMuted();
        verify(mockVideoViewListener).onVideoMuted();
    }

    @Test
    public void creativeUnMuted_NotifyListener() {
        adViewManagerListener.creativeUnMuted();
        verify(mockVideoViewListener).onVideoUnMuted();
    }

    @Test
    public void creativePaused_NotifyListener() {
        adViewManagerListener.creativePaused();
        verify(mockVideoViewListener).onPlaybackPaused();
    }

    @Test
    public void creativeResumed_NotifyListener() {
        adViewManagerListener.creativeResumed();
        verify(mockVideoViewListener).onPlaybackResumed();
    }
    // endregion =============== AdViewManagerListener

    private VideoView createVideoViewWithLoadedCreative(VideoCreative mockCreative) throws Exception {
        VideoView videoView = new VideoView(context, new AdUnitConfiguration());
        videoView.setVideoViewListener(mockVideoViewListener);
        loadCreative(videoView, mockCreative);
        return videoView;
    }

    private void loadCreative(VideoView videoView, VideoCreative mockCreative) throws Exception {
        Transaction mockTransaction = mockLoadedTransaction(mockCreative);
        TransactionManager mockTransactionManager = mock(TransactionManager.class);
        when(mockTransactionManager.getCurrentCreative()).thenReturn(mockCreative);

        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setAdFormat(AdFormat.VAST);
        configuration.setBuiltInVideo(true);

        AdViewManager adViewManager = WhiteBox.getInternalState(videoView, "adViewManager");
        WhiteBox.setInternalState(adViewManager, "adConfiguration", configuration);
        WhiteBox.setInternalState(adViewManager, "transactionManager", mockTransactionManager);
        adViewManager.onFetchingCompleted(mockTransaction);
    }

    private Transaction mockLoadedTransaction(VideoCreative mockCreative) {
        when(mockCreative.isVideo()).thenReturn(true);
        when(mockCreative.isBuiltInVideo()).thenReturn(true);
        when(mockCreative.isResolved()).thenReturn(true);
        when(mockCreative.getCreativeView()).thenReturn(mock(VideoCreativeView.class));

        CreativeFactory mockCreativeFactory = mock(CreativeFactory.class);
        when(mockCreativeFactory.getCreative()).thenReturn(mockCreative);
        Transaction mockTransaction = mock(Transaction.class);
        when(mockTransaction.getCreativeFactories()).thenReturn(Collections.singletonList(mockCreativeFactory));
        return mockTransaction;
    }

    private void becomeVisible(VideoView videoView) {
        changeVisibility(videoView, VISIBLE_RESULT);
    }

    private void changeVisibility(VideoView videoView, VisibilityTrackerResult result) {
        CreativeVisibilityTracker.VisibilityTrackerListener visibilityTrackerListener =
            WhiteBox.getInternalState(videoView, "visibilityTrackerListener");
        visibilityTrackerListener.onVisibilityChanged(result);
    }

    private void changeVideoViewState(VideoView.State state) {
        WhiteBox.setInternalState(videoView, "videoViewState", state);
    }

    private VideoView.State getVideoViewState() {
        return WhiteBox.getInternalState(videoView, "videoViewState");
    }

    // TODO: 2/8/21 Remove or refactor in scope of expand-on-click task
    // @Test
    // public void showFullScreen() throws Exception {
    //     AdViewManager mockAdViewManager = getMockAdViewManager();
    //     when(mockAdViewManager.canShowFullScreen()).thenReturn(true);
    //
    //     VideoView spyVideoAdView = spy(videoAdView);
    //
    //     when(spyVideoAdView.getChildAt(anyInt())).thenReturn(mockVideoCreativeView);
    //
    //     WhiteBox.method(VideoView.class, "showFullScreen").invoke(spyVideoAdView);
    //     verify(spyVideoAdView).createDialog(mockContext, mockVideoCreativeView);
    // }

    // @Test
    // public void isFullScreen() throws IllegalAccessException, InvocationTargetException {
    //     boolean fullScreen = ((boolean) WhiteBox.method(VideoView.class, "isFullScreen").invoke(videoAdView));
    //     assertFalse(fullScreen);
    //
    //     VideoDialog mock = mock(VideoDialog.class);
    //     when(mock.isShowing()).thenReturn(true);
    //     WhiteBox.field(VideoView.class, "videoDialog").set(videoAdView, mock);
    //     fullScreen = ((boolean) WhiteBox.method(VideoView.class, "isFullScreen").invoke(videoAdView));
    //     assertTrue(fullScreen);
    // }

    // @Test
    // public void whenClickthroughBrowserClosed_CallCallback() {
    //
    //     managerDelegate.onClickThroughClosed();
    //     verify(mockVideoViewListener).onClickThroughClosed(any(VideoView.class));
    // }
    //
    // @Test
    // public void whenInterstitialAdClosed_CallCallback() throws IllegalAccessException {
    //     getMockAdViewManager();
    //
    //     managerDelegate.onInterstitialAdClosed();
    //     verify(mockAdViewManager).resetTransactionState();
    //     verify(mockVideoViewListener).onInterstitialClosed(any(VideoView.class));
    // }
    //
    // @Test
    // public void whenShowFullScreen_CallCallback() throws Exception {
    //     getMockAdViewManager();
    //
    //     managerDelegate.onAdClicked();
    //     verify(mockAdViewManager).canShowFullScreen();
    //     verify(mockVideoViewListener).onInterstitialOpened(any(VideoView.class));
    // }
    //
    // @Test
    // public void whenShowWatchAgain_WatchAgainButtonSetup() throws IllegalAccessException {
    //     getMockAdViewManager();
    //
    //     managerDelegate.onVideoCompleted();
    //
    //     verify(mockAdViewManager).addObstructions(any(InternalFriendlyObstruction.class));
    //     assertNotNull(videoAdView.getChildAt(0));
    // }
    //
    // @Test
    // public void whenCollapse_CallCallback() {
    //     managerDelegate.onVideoDialogClosed();
    //     verify(mockVideoViewListener).onInterstitialClosed(any(VideoView.class));
    // }

    // private VideoCreative getSimpleVideoCreative() throws IllegalAccessException {
    //     VideoCreative simpleVideoCreative = mock(VideoCreative.class);
    //     AdConfiguration adConfiguration = new AdConfiguration();
    //     adConfiguration.setBuiltInVideo(true);
    //
    //     when(simpleVideoCreative.getCreativeModel())
    //         .thenReturn(new VideoCreativeModel(mock(TrackingManager.class), mock(OmEventTracker.class), adConfiguration));
    //     WhiteBox.field(VideoView.class, "currentCreativeShown").set(videoView, simpleVideoCreative);
    //     return simpleVideoCreative;
    // }
}