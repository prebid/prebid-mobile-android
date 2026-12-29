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

import androidx.annotation.NonNull;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InOrder;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.rendering.loading.CreativeFactory;
import org.prebid.mobile.rendering.loading.Transaction;
import org.prebid.mobile.rendering.loading.TransactionManager;
import org.prebid.mobile.rendering.models.AbstractCreative;
import org.prebid.mobile.rendering.models.AdDetails;
import org.prebid.mobile.rendering.models.CreativeVisibilityTracker;
import org.prebid.mobile.rendering.models.HTMLCreative;
import org.prebid.mobile.rendering.models.internal.VisibilityTrackerResult;
import org.prebid.mobile.rendering.models.ntv.NativeEventTracker;
import org.prebid.mobile.rendering.utils.exposure.ViewExposure;
import org.prebid.mobile.rendering.video.VideoCreative;
import org.prebid.mobile.rendering.video.VideoCreativeView;
import org.prebid.mobile.rendering.views.AdViewManager;
import org.prebid.mobile.rendering.views.video.VideoViewListener;
import org.prebid.mobile.rendering.views.webview.PrebidWebViewBase;
import org.prebid.mobile.test.utils.ResourceUtils;
import org.prebid.mobile.test.utils.WhiteBox;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.prebid.mobile.api.rendering.VideoView.State.PLAYBACK_NOT_STARTED;
import static org.prebid.mobile.api.rendering.VideoView.State.PLAYING;
import static org.prebid.mobile.api.rendering.VideoView.State.UNDEFINED;

/**
 * Starting a loaded ad with a real {@link VideoView}, {@link AdViewManager} and {@link TransactionManager}.
 * Only the creatives are mocks. A mocked creative never reports that it is playing, like a player that is
 * still preparing, so each extra attempt to display it is counted.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19)
public class VideoViewAutoPlayTest {

    private VideoView videoView;
    private AdViewManager adViewManager;
    private TransactionManager transactionManager;
    private final AdUnitConfiguration configuration = new AdUnitConfiguration();
    private final VideoCreative mockCreative = mockVideoCreative();

    private Runnable onLoaded = () -> { };
    private int displayedCount;

    @Before
    public void setup() throws Exception {
        configuration.setAdFormat(AdFormat.VAST);
        videoView = new VideoView(Robolectric.buildActivity(Activity.class).create().get(), configuration);
        videoView.setVideoViewListener(new VideoViewListener() {
            @Override
            public void onLoaded(@NonNull VideoView videoAdView, AdDetails adDetails) {
                onLoaded.run();
            }

            @Override
            public void onDisplayed(@NonNull VideoView videoAdView) {
                displayedCount++;
            }
        });
        adViewManager = WhiteBox.getInternalState(videoView, "adViewManager");
        transactionManager = WhiteBox.getInternalState(adViewManager, "transactionManager");
    }

    @After
    public void tearDown() {
        videoView.destroy();
    }

    // region =============== Autoplay is off
    @Test
    public void autoPlayOff_PlayInOnLoaded_DisplayedOnceAfterLoadedIsTracked() {
        videoView.setAutoPlay(false);
        onLoaded = videoView::play;

        load(mockCreative);

        InOrder inOrder = inOrder(mockCreative);
        inOrder.verify(mockCreative).trackAdLoaded();
        inOrder.verify(mockCreative).display();
        assertEquals(PLAYING, getState());

        videoView.play();
        verify(mockCreative).display();
        assertEquals(1, displayedCount);
    }

    @Test
    public void autoPlayOff_PlayTwiceInOnLoaded_DisplayedOnce() {
        videoView.setAutoPlay(false);
        onLoaded = () -> {
            videoView.play();
            videoView.play();
        };

        load(mockCreative);

        verify(mockCreative).display();
        assertEquals(1, displayedCount);
    }

    @Test
    public void autoPlayOff_PlayAfterOnLoaded_DisplayedOnce() {
        videoView.setAutoPlay(false);
        load(mockCreative);
        verify(mockCreative, never()).display();

        videoView.play();
        videoView.play();

        InOrder inOrder = inOrder(mockCreative);
        inOrder.verify(mockCreative).trackAdLoaded();
        inOrder.verify(mockCreative).display();
        verify(mockCreative).display();
        assertEquals(1, displayedCount);
    }

    @Test
    public void autoPlayOff_NoPlay_NotDisplayed() {
        videoView.setAutoPlay(false);

        load(mockCreative);

        verify(mockCreative).trackAdLoaded();
        verify(mockCreative, never()).display();
        assertEquals(0, displayedCount);
        assertEquals(PLAYBACK_NOT_STARTED, getState());
    }

    @Test
    public void autoPlayOff_NextAd_PlayInOnLoaded_EachDisplayedOnce() {
        videoView.setAutoPlay(false);
        onLoaded = videoView::play;
        load(mockCreative);

        VideoCreative mockNextCreative = mockVideoCreative();
        load(mockNextCreative);

        verify(mockCreative).display();
        verify(mockNextCreative).display();
        assertEquals(2, displayedCount);
    }

    // The play() of the first ad must not start the second one.
    @Test
    public void autoPlayOff_NextAdWithoutPlay_NotDisplayed() {
        videoView.setAutoPlay(false);
        onLoaded = videoView::play;
        load(mockCreative);

        onLoaded = () -> { };
        VideoCreative mockNextCreative = mockVideoCreative();
        load(mockNextCreative);

        verify(mockNextCreative, never()).display();
        assertEquals(PLAYBACK_NOT_STARTED, getState());
    }

    @Test
    public void autoPlayOff_WatchAgain_DisplayedAgain() {
        videoView.setAutoPlay(false);
        onLoaded = videoView::play;
        load(mockCreative);

        adViewManager.creativeDidComplete(mockCreative);
        verify(mockCreative).display();

        // The "watch again" button is added on top of the creative.
        videoView.getChildAt(videoView.getChildCount() - 1).performClick();
        becomeVisible();

        verify(mockCreative, times(2)).display();
        assertEquals(2, displayedCount);
    }

    @Test
    public void autoPlayOff_VideoEnds_EndCardDisplayed() {
        videoView.setAutoPlay(false);
        onLoaded = videoView::play;
        HTMLCreative mockEndCard = mockEndCard();
        load(mockCreative, mockEndCard);
        verify(mockEndCard, never()).display();

        adViewManager.creativeDidComplete(mockCreative);

        verify(mockCreative).display();
        verify(mockEndCard).display();
        assertEquals(1, displayedCount);
    }
    // endregion

    // region =============== Autoplay is on
    @Test
    public void autoPlayOn_DisplayedOnceOnLoad() {
        load(mockCreative);

        InOrder inOrder = inOrder(mockCreative);
        inOrder.verify(mockCreative).trackAdLoaded();
        inOrder.verify(mockCreative).display();
        verify(mockCreative).display();
        assertEquals(1, displayedCount);
    }

    @Test
    public void autoPlayOn_PlayInOnLoaded_DisplayedOnce() {
        onLoaded = videoView::play;

        load(mockCreative);
        becomeVisible();

        InOrder inOrder = inOrder(mockCreative);
        inOrder.verify(mockCreative).trackAdLoaded();
        inOrder.verify(mockCreative).display();
        verify(mockCreative).display();
        assertEquals(1, displayedCount);
    }

    // Only the first ad of a view is displayed on load by AdViewManager.
    @Test
    public void autoPlayOn_NextAd_PlayInOnLoaded_DisplayedOnce() {
        load(mockCreative);

        onLoaded = videoView::play;
        VideoCreative mockNextCreative = mockVideoCreative();
        load(mockNextCreative);
        becomeVisible();

        verify(mockNextCreative).display();
    }
    // endregion

    // region =============== Other calls in the same callback, autoplay is off
    @Test
    public void autoPlayOff_PlayAndPauseInOnLoaded_NotDisplayedUntilPlay() {
        videoView.setAutoPlay(false);
        onLoaded = () -> {
            videoView.play();
            videoView.pause();
        };
        load(mockCreative);
        verify(mockCreative).trackAdLoaded();
        verify(mockCreative, never()).display();

        videoView.play();
        verify(mockCreative).display();
        assertEquals(1, displayedCount);
    }

    @Test
    public void autoPlayOff_PlayAndDestroyInOnLoaded_NotDisplayed() {
        videoView.setAutoPlay(false);
        onLoaded = () -> {
            videoView.play();
            videoView.destroy();
        };

        load(mockCreative);

        verify(mockCreative, never()).display();
    }

    @Test
    public void autoPlayOff_DestroyAndPlayInOnLoaded_NotDisplayed() {
        videoView.setAutoPlay(false);
        onLoaded = () -> {
            videoView.destroy();
            videoView.play();
        };

        load(mockCreative);

        verify(mockCreative, never()).display();
    }

    @Test
    public void autoPlayOff_PlayAndLoadAdInOnLoaded_NeitherAdDisplayedUntilPlay() throws Exception {
        videoView.setAutoPlay(false);
        String vast = ResourceUtils.convertResourceToString("vast_inline_linear.xml");
        onLoaded = () -> {
            videoView.play();
            videoView.loadAd(configuration, vast);
        };
        load(mockCreative);
        verify(mockCreative, never()).display();

        onLoaded = () -> { };
        VideoCreative mockNextCreative = mockVideoCreative();
        load(mockNextCreative);
        verify(mockNextCreative, never()).display();

        videoView.play();
        verify(mockNextCreative).display();
        verify(mockCreative, never()).display();
    }

    // AdViewManager catches the exception and doesn't track the load.
    @Test
    public void autoPlayOff_PlayInOnLoadedThatThrows_NotDisplayedUntilPlay() {
        videoView.setAutoPlay(false);
        onLoaded = () -> {
            videoView.play();
            throw new IllegalStateException("Thrown by the app");
        };
        load(mockCreative);
        verify(mockCreative, never()).trackAdLoaded();
        verify(mockCreative, never()).display();

        videoView.play();
        verify(mockCreative).display();
        assertEquals(1, displayedCount);
    }
    // endregion

    // region =============== Other calls in the same callback, autoplay is on
    // pause() cancels only the play() of the app, not autoplay.
    @Test
    public void autoPlayOn_PlayAndPauseInOnLoaded_DisplayedOnceOnLoad() {
        onLoaded = () -> {
            videoView.play();
            videoView.pause();
        };

        load(mockCreative);

        InOrder inOrder = inOrder(mockCreative);
        inOrder.verify(mockCreative).trackAdLoaded();
        inOrder.verify(mockCreative).display();
        verify(mockCreative).display();
        assertEquals(1, displayedCount);
    }

    // Only the first ad of a view is displayed on load, the next ones when the view is visible.
    @Test
    public void autoPlayOn_NextAd_PlayAndPauseInOnLoaded_DisplayedOnceWhenVisible() {
        load(mockCreative);

        onLoaded = () -> {
            videoView.play();
            videoView.pause();
        };
        CreativeVisibilityTracker firstAdTracker = getVisibilityTracker();
        VideoCreative mockNextCreative = mockVideoCreative();
        load(mockNextCreative);
        verify(mockNextCreative).trackAdLoaded();
        verify(mockNextCreative, never()).display();
        assertNotSame(firstAdTracker, getVisibilityTracker());

        becomeVisible();
        verify(mockNextCreative).display();
    }

    @Test
    public void autoPlayOn_PlayInOnLoadedThatThrows_DisplayedOnceOnLoad() {
        onLoaded = () -> {
            videoView.play();
            throw new IllegalStateException("Thrown by the app");
        };

        load(mockCreative);

        verify(mockCreative, never()).trackAdLoaded();
        verify(mockCreative).display();
        assertEquals(1, displayedCount);
    }

    // Visibility tracking, which displays the next ads, starts after the callback, so not when the callback throws.
    @Test
    public void autoPlayOn_NextAd_PlayInOnLoadedThatThrows_NotDisplayedUntilPlay() {
        load(mockCreative);

        onLoaded = () -> {
            videoView.play();
            throw new IllegalStateException("Thrown by the app");
        };
        CreativeVisibilityTracker firstAdTracker = getVisibilityTracker();
        VideoCreative mockNextCreative = mockVideoCreative();
        load(mockNextCreative);
        verify(mockNextCreative, never()).trackAdLoaded();
        verify(mockNextCreative, never()).display();
        assertSame(firstAdTracker, getVisibilityTracker());

        videoView.play();
        verify(mockNextCreative).display();
    }

    @Test
    public void autoPlayOn_PlayAndDestroyInOnLoaded_NotDisplayed() {
        onLoaded = () -> {
            videoView.play();
            videoView.destroy();
        };

        load(mockCreative);
        becomeVisible();

        verify(mockCreative, never()).display();
    }

    @Test
    public void autoPlayOn_PlayAndLoadAdInOnLoaded_OnlyNewAdDisplayedOnceWhenVisible() throws Exception {
        String vast = ResourceUtils.convertResourceToString("vast_inline_linear.xml");
        onLoaded = () -> {
            videoView.play();
            videoView.loadAd(configuration, vast);
        };
        load(mockCreative);
        becomeVisible();
        verify(mockCreative, never()).display();

        onLoaded = () -> { };
        VideoCreative mockNextCreative = mockVideoCreative();
        load(mockNextCreative);
        becomeVisible();

        verify(mockNextCreative).display();
        verify(mockCreative, never()).display();
        assertEquals(1, displayedCount);
    }
    // endregion

    /** Same steps as {@link VideoView#loadAd}, with loaded creatives in place of the downloaded ones. */
    private void load(AbstractCreative... creatives) {
        List<CreativeFactory> creativeFactories = new ArrayList<>();
        for (AbstractCreative creative : creatives) {
            CreativeFactory mockCreativeFactory = mock(CreativeFactory.class);
            when(mockCreativeFactory.getCreative()).thenReturn(creative);
            creativeFactories.add(mockCreativeFactory);
        }
        Transaction mockTransaction = mock(Transaction.class);
        when(mockTransaction.getCreativeFactories()).thenReturn(creativeFactories);

        CreativeVisibilityTracker visibilityTracker = getVisibilityTracker();
        if (visibilityTracker != null) {
            visibilityTracker.stopVisibilityCheck();
        }
        WhiteBox.setInternalState(videoView, "videoViewState", UNDEFINED);

        WhiteBox.setInternalState(adViewManager, "adConfiguration", configuration);
        adViewManager.resetTransactionState();
        transactionManager.onTransactionSuccess(mockTransaction);
    }

    private static VideoCreative mockVideoCreative() {
        VideoCreative mockCreative = mock(VideoCreative.class);
        when(mockCreative.isVideo()).thenReturn(true);
        when(mockCreative.isBuiltInVideo()).thenReturn(true);
        when(mockCreative.isResolved()).thenReturn(true);
        VideoCreativeView mockCreativeView = mock(VideoCreativeView.class);
        when(mockCreative.getCreativeView()).thenReturn(mockCreativeView);
        return mockCreative;
    }

    private static HTMLCreative mockEndCard() {
        HTMLCreative mockCreative = mock(HTMLCreative.class);
        when(mockCreative.isDisplay()).thenReturn(true);
        when(mockCreative.isEndCard()).thenReturn(true);
        when(mockCreative.isResolved()).thenReturn(true);
        PrebidWebViewBase mockWebView = mock(PrebidWebViewBase.class);
        when(mockCreative.getCreativeView()).thenReturn(mockWebView);
        return mockCreative;
    }

    private void becomeVisible() {
        CreativeVisibilityTracker.VisibilityTrackerListener visibilityTrackerListener =
            WhiteBox.getInternalState(videoView, "visibilityTrackerListener");
        visibilityTrackerListener.onVisibilityChanged(
            new VisibilityTrackerResult(NativeEventTracker.EventType.IMPRESSION, new ViewExposure(), true, true)
        );
    }

    private CreativeVisibilityTracker getVisibilityTracker() {
        return WhiteBox.getInternalState(videoView, "visibilityTracker");
    }

    private VideoView.State getState() {
        return WhiteBox.getInternalState(videoView, "videoViewState");
    }
}
