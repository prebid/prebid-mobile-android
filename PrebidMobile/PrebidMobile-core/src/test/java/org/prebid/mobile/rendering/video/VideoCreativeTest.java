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

package org.prebid.mobile.rendering.video;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.MockitoAnnotations;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.reflection.Reflection;
import org.prebid.mobile.rendering.listeners.CreativeViewListener;
import org.prebid.mobile.rendering.models.AbstractCreative;
import org.prebid.mobile.rendering.models.ViewPool;
import org.prebid.mobile.rendering.models.internal.InternalPlayerState;
import org.prebid.mobile.rendering.networking.tracking.TrackingManager;
import org.prebid.mobile.rendering.session.manager.OmAdSessionManager;
import org.prebid.mobile.rendering.views.VolumeControlView;
import org.prebid.mobile.rendering.views.interstitial.InterstitialManager;
import org.prebid.mobile.test.utils.WhiteBox;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.Mockito.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19)
public class VideoCreativeTest {

    private static final ArrayList<String> MUTE_URLS = new ArrayList<>(Collections.singletonList("https://example.com/mute"));
    private static final ArrayList<String> UNMUTE_URLS = new ArrayList<>(Collections.singletonList("https://example.com/unmute"));

    private Context context;
    @Mock private VideoCreativeModel mockModel;
    @Mock private OmAdSessionManager mockOmAdSessionManager;
    @Mock private InterstitialManager mockInterstitialManager;
    @Mock private VideoCreativeView mockVideoCreativeView;

    private VideoCreative videoCreative;
    private CreativeViewListener creativeViewListener;

    @Before
    public void setUp() throws Exception {
        MockitoAnnotations.initMocks(this);
        context = Robolectric.buildActivity(Activity.class).create().get();

        AdUnitConfiguration mockConfig = mock(AdUnitConfiguration.class);
        when(mockModel.getAdConfiguration()).thenReturn(mockConfig);

        videoCreative = new VideoCreative(context, mockModel, mockOmAdSessionManager, mockInterstitialManager);
        videoCreative.videoCreativeView = mockVideoCreativeView;
    }

    @After
    public void tearDown() throws Exception {
        videoCreative.destroy();
    }

    @Test
    public void displayTest() throws Exception {
        VideoCreative spyVideoCreative = spy(videoCreative);

        spyVideoCreative.display();

        verify(videoCreative.videoCreativeView).start(anyFloat());
    }

    @Test
    public void initNativeAdSessionManagerSuccessTest() throws Exception {
        videoCreative.videoCreativeView = new VideoCreativeView(context, videoCreative, new AdUnitConfiguration());
        VideoCreative spyVideoCreative = spy(videoCreative);

        spyVideoCreative.createOmAdSession();

        verify(mockOmAdSessionManager).initVideoAdSession(any(), any());
    }

    @Test
    public void initNativeAdSessionManagerFailureTest() {
        videoCreative.videoCreativeView = null;
        VideoCreative spyVideoCreative = Mockito.spy(videoCreative);

        spyVideoCreative.createOmAdSession();

        verify(mockOmAdSessionManager, never()).registerAdView(any());
        verify(mockOmAdSessionManager, never()).startAdSession();
    }

    @Test
    public void trackAdVideoEventTest() throws Exception {
        CreativeViewListener mockCreativeViewListener = mock(CreativeViewListener.class);
        VideoPlayerView mockView = mock(VideoPlayerView.class);
        videoCreative.setCreativeViewListener(mockCreativeViewListener);
        when(mockView.getDuration()).thenReturn(0);
        when(mockView.getVolume()).thenReturn(0f);
        when(mockVideoCreativeView.hasVideoStarted()).thenReturn(true);
        when(mockVideoCreativeView.isPlaying()).thenReturn(true);
        when(mockVideoCreativeView.getVideoPlayerView()).thenReturn(mockView);

        videoCreative.complete();
        verify(mockModel).trackVideoEvent(VideoAdEvent.Event.AD_COMPLETE);
        mockCreativeViewListener.creativeDidComplete(videoCreative);

        videoCreative.onVolumeChanged(1);
        verify(mockOmAdSessionManager).trackVolumeChange(1);

        videoCreative.onPlayerStateChanged(InternalPlayerState.NORMAL);
        verify(mockModel).trackPlayerStateChange(InternalPlayerState.NORMAL);

        videoCreative.skip();
        verify(mockModel).trackVideoEvent(VideoAdEvent.Event.AD_SKIP);
        mockCreativeViewListener.creativeDidComplete(videoCreative);

        videoCreative.onEvent(VideoAdEvent.Event.AD_RESUME);
        verify(mockModel).trackVideoEvent(VideoAdEvent.Event.AD_RESUME);

        videoCreative.onEvent(VideoAdEvent.Event.AD_PAUSE);
        verify(mockModel).trackVideoEvent(VideoAdEvent.Event.AD_PAUSE);

        videoCreative.onEvent(VideoAdEvent.Event.AD_UNMUTE);
        verify(mockModel).trackVideoEvent(VideoAdEvent.Event.AD_UNMUTE);

        videoCreative.onEvent(VideoAdEvent.Event.AD_MUTE);
        verify(mockModel).trackVideoEvent(VideoAdEvent.Event.AD_MUTE);

        videoCreative.onEvent(VideoAdEvent.Event.AD_FULLSCREEN);
        verify(mockModel).trackVideoEvent(VideoAdEvent.Event.AD_FULLSCREEN);

        videoCreative.onEvent(VideoAdEvent.Event.AD_EXITFULLSCREEN);
        verify(mockModel).trackVideoEvent(VideoAdEvent.Event.AD_EXITFULLSCREEN);

        videoCreative.onEvent(VideoAdEvent.Event.AD_START);
        verify(mockModel).trackVideoEvent(VideoAdEvent.Event.AD_START);

        videoCreative.videoCreativeView = null;
        videoCreative.onEvent(VideoAdEvent.Event.AD_START);
        verify(mockModel, atLeastOnce()).trackVideoEvent(VideoAdEvent.Event.AD_START);
    }

    @Test
    public void startEvent_reportsVastDurationInSecondsToOm() {
        VideoPlayerView mockView = mock(VideoPlayerView.class);
        // When the start event fires, ExoPlayer doesn't know the duration yet: (int) C.TIME_UNSET is 1.
        when(mockView.getDuration()).thenReturn(1);
        when(mockView.getVolume()).thenReturn(0.5f);
        when(mockVideoCreativeView.getVideoPlayerView()).thenReturn(mockView);
        when(mockModel.getMediaDuration()).thenReturn(15500L);

        videoCreative.onEvent(VideoAdEvent.Event.AD_START);

        verify(mockModel).trackVideoAdStarted(15.5f, 0.5f);
    }

    @Test
    public void destroyTest() throws Exception {
        VideoDownloadTask mockVideoDownloadTask = mock(VideoDownloadTask.class);
        WhiteBox.field(VideoCreative.class, "videoDownloadTask").set(videoCreative, mockVideoDownloadTask);

        videoCreative.destroy();

        verify(mockVideoCreativeView).destroy();
        verify(mockVideoDownloadTask).cancel(true);
    }

    @Test
    public void loadTest() throws Exception {
        VideoCreativeModel mockModel = mock(VideoCreativeModel.class);
        when(mockModel.getMediaUrl()).thenReturn("/video.mp4");
        AdUnitConfiguration mockAdConfig = mock(AdUnitConfiguration.class);
        when(mockModel.getAdConfiguration()).thenReturn(mockAdConfig);
        WhiteBox.field(VideoCreative.class, "model").set(videoCreative, mockModel);

        videoCreative.load();
        assertNotNull(WhiteBox.getInternalState(videoCreative, "videoDownloadTask"));
    }

    @Test
    public void getVideoDurationTest() {
        long duration = 15 * 1000;
        when(mockModel.getMediaDuration()).thenReturn(duration);
        assertEquals(15000, videoCreative.getMediaDuration());
    }

    @Test
    public void mute_volumeZero_MuteVideoCreativeView() {
        when(mockVideoCreativeView.getVolume()).thenReturn(0f);

        videoCreative.mute();

        verify(mockVideoCreativeView).mute();
    }

    @Test
    public void mute_volumeNotZero_MuteVideoCreativeView() {
        when(mockVideoCreativeView.getVolume()).thenReturn(1f);

        videoCreative.mute();

        verify(mockVideoCreativeView).mute();
    }

    @Test
    public void unmute_volumeZero_UnMuteVideoCreativeView() {
        when(mockVideoCreativeView.getVolume()).thenReturn(0f);

        videoCreative.unmute();

        verify(mockVideoCreativeView).unMute();
    }

    @Test
    public void unmute_volumeNotZero_UnMuteVideoCreativeView() {
        when(mockVideoCreativeView.getVolume()).thenReturn(1f);

        videoCreative.unmute();

        verify(mockVideoCreativeView).unMute();
    }

    @Test
    public void getCreativeModelTest() {
        assertEquals(mockModel, videoCreative.getCreativeModel());
    }

    @Test
    public void videoAdLoaded_TrackEvent() {
        videoCreative.trackAdLoaded();
        verify(mockModel).trackNonSkippableStandaloneVideoLoaded(false);
    }

    @Test
    public void whenOnCallToAction_CreativeViewListenerCreativeWasClicked() {
        CreativeViewListener mockListener = mock(CreativeViewListener.class);
        when(mockVideoCreativeView.getCallToActionUrl()).thenReturn("url");
        videoCreative.setCreativeViewListener(mockListener);

        videoCreative.onEvent(VideoAdEvent.Event.AD_CLICK);

        verify(mockListener).creativeWasClicked(any(AbstractCreative.class), eq("url"));
    }

    @Test
    public void rewardedVideoWithClickThrough_ShowsCallToAction() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setRewarded(true);
        when(mockModel.getAdConfiguration()).thenReturn(configuration);
        when(mockModel.getVastClickthroughUrl()).thenReturn("https://example.com");

        videoCreative.showCallToAction();

        verify(mockVideoCreativeView).showCallToAction(true);
    }

    @Test
    public void rewardedVideoWithBlankClickThrough_DoesNotShowCallToAction() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setRewarded(true);
        when(mockModel.getAdConfiguration()).thenReturn(configuration);
        when(mockModel.getVastClickthroughUrl()).thenReturn(" ");

        videoCreative.showCallToAction();

        verify(mockVideoCreativeView, never()).showCallToAction(anyBoolean());
    }

    @Test
    public void whenOnVideoInterstitialClosed_DestroyCreativeViewAndCallCreativeDidComplete() {
        CreativeViewListener mockListener = mock(CreativeViewListener.class);

        videoCreative.setCreativeViewListener(mockListener);

        videoCreative.onVideoInterstitialClosed();
        verify(mockVideoCreativeView).destroy();
        verify(mockListener).creativeDidComplete(any(AbstractCreative.class));
    }

    @Test
    public void whenOnVideoInterstitialClosedAfterComplete_DestroyCreativeViewAndDoNotReportCompletionAgain() {
        CreativeViewListener mockListener = mock(CreativeViewListener.class);
        videoCreative.setCreativeViewListener(mockListener);

        videoCreative.complete();
        videoCreative.onVideoInterstitialClosed();

        verify(mockVideoCreativeView).destroy();
        verify(mockListener, times(1)).creativeDidComplete(videoCreative);
    }

    @Test
    public void whenOnVideoInterstitialClosedTwice_ReportCompletionOnce() {
        CreativeViewListener mockListener = mock(CreativeViewListener.class);
        videoCreative.setCreativeViewListener(mockListener);

        videoCreative.onVideoInterstitialClosed();
        videoCreative.onVideoInterstitialClosed();

        verify(mockListener, times(1)).creativeDidComplete(videoCreative);
    }

    @Test
    public void whenAdConfigurationMuted_MuteCreative() throws AdException {
        VideoCreativeModel mockModel = mock(VideoCreativeModel.class);
        VideoCreative videoCreative = spy(new VideoCreative(
            context,
            mockModel,
            mockOmAdSessionManager,
            mockInterstitialManager
        ));
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsMuted(true);

        when(mockModel.getAdConfiguration()).thenReturn(configuration);
        VideoCreativeView videoCreativeView = mock(VideoCreativeView.class);
        Reflection.setVariableTo(videoCreative, "videoCreativeView", videoCreativeView);

        videoCreative.display();

        verify(videoCreativeView).setStartIsMutedProperty(true);
        verify(videoCreative, never()).mute();
        verify(videoCreative, never()).unmute();
    }

    @Test
    public void whenAdConfigurationUnMuted_UnMuteCreative() throws AdException {
        VideoCreativeModel mockModel = mock(VideoCreativeModel.class);
        VideoCreative videoCreative = spy(new VideoCreative(context,
                mockModel,
                mockOmAdSessionManager,
                mockInterstitialManager
        ));
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsMuted(false);

        VideoCreativeView videoCreativeView = mock(VideoCreativeView.class);
        when(mockModel.getAdConfiguration()).thenReturn(configuration);
        Reflection.setVariableTo(videoCreative, "videoCreativeView", videoCreativeView);

        videoCreative.display();

        verify(videoCreativeView).setStartIsMutedProperty(false);
        verify(videoCreative, never()).unmute();
        verify(videoCreative, never()).mute();
    }

    @Test
    public void whenMutedAndPlayerStartsAtFullVolume_DisplayMutesPlayer() throws AdException {
        // Interstitial and rewarded video keep the default initial volume
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsMuted(true);

        VideoCreativeView realVideoCreativeView = displayWithRealCreativeView(configuration);

        assertEquals(0f, realVideoCreativeView.getVolume(), 0f);
        realVideoCreativeView.showVolumeControls();
        assertVolumeControlState(realVideoCreativeView, VolumeControlView.VolumeState.MUTED);
    }

    @Test
    public void whenMutedAndPlayerStartsAtFullVolume_StartPlayerSilent() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsMuted(true);
        when(mockModel.getAdConfiguration()).thenReturn(configuration);
        VideoCreative spyVideoCreative = spy(videoCreative);

        spyVideoCreative.display();

        verify(mockVideoCreativeView).start(0f);
    }

    @Test
    public void whenNotMutedAndPlayerStartsAtFullVolume_DisplayKeepsVolumeWithoutVolumeChange() throws AdException {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsMuted(false);

        VideoCreativeView realVideoCreativeView = displayWithRealCreativeView(configuration);

        assertEquals(ExoPlayerView.DEFAULT_INITIAL_VIDEO_VOLUME, realVideoCreativeView.getVolume(), 0f);
        verify(mockOmAdSessionManager, never()).trackVolumeChange(anyFloat());
        realVideoCreativeView.showVolumeControls();
        assertVolumeControlState(realVideoCreativeView, VolumeControlView.VolumeState.UN_MUTED);
    }

    @Test
    public void whenMutedAndPlayerStartsSilent_DisplayKeepsPlayerMuted() throws AdException {
        // Outstream and banner video start silent
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setVideoInitialVolume(0f);
        configuration.setIsMuted(true);

        VideoCreativeView realVideoCreativeView = displayWithRealCreativeView(configuration);

        assertEquals(0f, realVideoCreativeView.getVolume(), 0f);
        realVideoCreativeView.showVolumeControls();
        assertVolumeControlState(realVideoCreativeView, VolumeControlView.VolumeState.MUTED);
    }

    @Test
    public void whenNotMutedAndPlayerStartsSilent_DisplayUnMutesPlayer() throws AdException {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setVideoInitialVolume(0f);
        configuration.setIsMuted(false);

        VideoCreativeView realVideoCreativeView = displayWithRealCreativeView(configuration);

        assertEquals(ExoPlayerView.DEFAULT_INITIAL_VIDEO_VOLUME, realVideoCreativeView.getVolume(), 0f);
        realVideoCreativeView.showVolumeControls();
        assertVolumeControlState(realVideoCreativeView, VolumeControlView.VolumeState.UN_MUTED);
    }

    @Test
    public void mutedStartAndVolumeControlTaps_RequestVastMuteUrlsOncePerTap() throws AdException {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsMuted(true);
        TrackingManager mockTrackingManager = mock(TrackingManager.class);
        VideoCreative creative = createCreativeWithVastMuteUrls(configuration, mockTrackingManager);
        VideoCreativeView realVideoCreativeView = creative.videoCreativeView;

        try {
            creative.display();
            realVideoCreativeView.showVolumeControls();

            verify(mockTrackingManager, never()).fireEventTrackingURLs(MUTE_URLS);
            verify(mockTrackingManager, never()).fireEventTrackingURLs(UNMUTE_URLS);

            realVideoCreativeView.getVolumeControlView().performClick();

            assertEquals(ExoPlayerView.DEFAULT_INITIAL_VIDEO_VOLUME, realVideoCreativeView.getVolume(), 0f);
            verify(mockTrackingManager, never()).fireEventTrackingURLs(MUTE_URLS);
            verify(mockTrackingManager, times(1)).fireEventTrackingURLs(UNMUTE_URLS);

            realVideoCreativeView.getVolumeControlView().performClick();

            assertEquals(0f, realVideoCreativeView.getVolume(), 0f);
            verify(mockTrackingManager, times(1)).fireEventTrackingURLs(MUTE_URLS);
            verify(mockTrackingManager, times(1)).fireEventTrackingURLs(UNMUTE_URLS);
        } finally {
            creative.destroy();
        }
    }

    @Test
    public void programmaticMuteAndUnMute_ReportVolumeButRequestNoVastMuteUrls() throws AdException {
        TrackingManager mockTrackingManager = mock(TrackingManager.class);
        VideoCreative creative = createCreativeWithVastMuteUrls(new AdUnitConfiguration(), mockTrackingManager);

        try {
            creative.display();

            creative.mute();
            creative.unmute();

            verify(mockOmAdSessionManager).trackVolumeChange(0f);
            verify(mockOmAdSessionManager).trackVolumeChange(ExoPlayerView.DEFAULT_INITIAL_VIDEO_VOLUME);
            verify(mockTrackingManager, never()).fireEventTrackingURLs(MUTE_URLS);
            verify(mockTrackingManager, never()).fireEventTrackingURLs(UNMUTE_URLS);
        } finally {
            creative.destroy();
        }
    }

    @Test
    public void pause_PlayerStillPreparing_StopsPlayerAndTracksPause() throws Exception {
        ExoPlayer mockPlayer = useRealCreativeViewWithMockPlayer();
        // Right after display() the player prepares the media file: it isn't playing yet,
        // but it would start on its own once it is ready
        when(mockPlayer.isPlaying()).thenReturn(false);
        when(mockPlayer.getPlaybackState()).thenReturn(Player.STATE_BUFFERING);

        videoCreative.pause();

        verify(mockPlayer).stop();
        verify(mockModel).trackVideoEvent(VideoAdEvent.Event.AD_PAUSE);
        verify(creativeViewListener).creativePaused(videoCreative);
    }

    @Test
    public void pause_Playing_StopsPlayerAndTracksPause() throws Exception {
        ExoPlayer mockPlayer = useRealCreativeViewWithMockPlayer();
        when(mockPlayer.isPlaying()).thenReturn(true);
        when(mockPlayer.getPlaybackState()).thenReturn(Player.STATE_READY);

        videoCreative.pause();

        verify(mockPlayer).stop();
        verify(mockModel).trackVideoEvent(VideoAdEvent.Event.AD_PAUSE);
        verify(creativeViewListener).creativePaused(videoCreative);
    }

    @Test
    public void pause_AlreadyPausedOrFinished_DoesNothing() throws Exception {
        ExoPlayer mockPlayer = useRealCreativeViewWithMockPlayer();

        // A paused player is stopped, which leaves it idle
        when(mockPlayer.getPlaybackState()).thenReturn(Player.STATE_IDLE);
        videoCreative.pause();

        when(mockPlayer.getPlaybackState()).thenReturn(Player.STATE_ENDED);
        videoCreative.pause();

        verify(mockPlayer, never()).stop();
        verify(mockModel, never()).trackVideoEvent(VideoAdEvent.Event.AD_PAUSE);
        verify(creativeViewListener, never()).creativePaused(any());
    }

    @Test
    public void resume_AfterPauseWhilePreparing_PreparesPlayerAgainAndTracksResume() throws Exception {
        ExoPlayer mockPlayer = useRealCreativeViewWithMockPlayer();
        when(mockPlayer.getPlaybackState()).thenReturn(Player.STATE_BUFFERING);
        videoCreative.pause();

        // stop() leaves the player idle, at the position it reached
        when(mockPlayer.getPlaybackState()).thenReturn(Player.STATE_IDLE);
        when(mockPlayer.getContentPosition()).thenReturn(0L);

        videoCreative.resume();

        verify(mockPlayer).setMediaSource(any(MediaSource.class), eq(false));
        verify(mockPlayer).prepare();
        verify(mockModel).trackVideoEvent(VideoAdEvent.Event.AD_RESUME);
        verify(creativeViewListener).creativeResumed(videoCreative);
    }

    /**
     * Gives the creative a real {@link VideoCreativeView} whose {@link ExoPlayerView} plays through a mock player,
     * so a test sets the player state that {@link VideoCreative#pause()} and {@link VideoCreative#resume()} see.
     */
    private ExoPlayer useRealCreativeViewWithMockPlayer() throws Exception {
        // The pool hands out views left by other tests, which may be bound to another creative or not be a player
        ViewPool.getInstance().clear();

        AdUnitConfiguration configuration = new AdUnitConfiguration();
        when(mockModel.getAdConfiguration()).thenReturn(configuration);
        creativeViewListener = mock(CreativeViewListener.class);
        videoCreative.setCreativeViewListener(creativeViewListener);

        VideoCreativeView realVideoCreativeView = new VideoCreativeView(context, videoCreative, configuration);
        realVideoCreativeView.setVideoUri(Uri.EMPTY);
        videoCreative.setCreativeView(realVideoCreativeView);
        videoCreative.videoCreativeView = realVideoCreativeView;

        ExoPlayer mockPlayer = mock(ExoPlayer.class);
        WhiteBox.field(ExoPlayerView.class, "player").set(realVideoCreativeView.getVideoPlayerView(), mockPlayer);
        return mockPlayer;
    }

    private VideoCreative createCreativeWithVastMuteUrls(
        AdUnitConfiguration configuration,
        TrackingManager trackingManager
    ) throws AdException {
        VideoCreativeModel model = new VideoCreativeModel(trackingManager, mock(OmEventTracker.class), configuration);
        model.registerVideoEvent(VideoAdEvent.Event.AD_MUTE, MUTE_URLS);
        model.registerVideoEvent(VideoAdEvent.Event.AD_UNMUTE, UNMUTE_URLS);
        VideoCreative creative = new VideoCreative(context, model, mockOmAdSessionManager, mockInterstitialManager);
        creative.setCreativeViewListener(mock(CreativeViewListener.class));
        VideoCreativeView realVideoCreativeView = new VideoCreativeView(context, creative, configuration);
        creative.setCreativeView(realVideoCreativeView);
        creative.videoCreativeView = realVideoCreativeView;
        return creative;
    }

    private VideoCreativeView displayWithRealCreativeView(AdUnitConfiguration configuration) throws AdException {
        when(mockModel.getAdConfiguration()).thenReturn(configuration);
        videoCreative.setCreativeViewListener(mock(CreativeViewListener.class));
        VideoCreativeView realVideoCreativeView = new VideoCreativeView(context, videoCreative, configuration);
        videoCreative.setCreativeView(realVideoCreativeView);
        videoCreative.videoCreativeView = realVideoCreativeView;

        videoCreative.display();

        return realVideoCreativeView;
    }

    private static void assertVolumeControlState(
        VideoCreativeView videoCreativeView,
        VolumeControlView.VolumeState expectedState
    ) {
        VolumeControlView.VolumeState state = WhiteBox.getInternalState(videoCreativeView.getVolumeControlView(), "volumeState");
        assertEquals(expectedState, state);
    }

}
