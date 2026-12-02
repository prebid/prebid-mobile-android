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

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.rendering.models.internal.InternalPlayerState;
import org.prebid.mobile.rendering.networking.tracking.TrackingManager;
import org.prebid.mobile.rendering.video.vast.VASTErrorCodes;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

@RunWith(JUnit4.class)
@Config(sdk = 19)
public class VideoCreativeModelTest {

    private VideoCreativeModel videoCreativeModel;

    private OmEventTracker mockOmEventTracker;
    private TrackingManager mockTrackingManager;

    @Before
    public void setup() {
        AdUnitConfiguration adConfiguration = mock(AdUnitConfiguration.class);
        mockOmEventTracker = mock(OmEventTracker.class);

        mockTrackingManager = mock(TrackingManager.class);

        videoCreativeModel = new VideoCreativeModel(mockTrackingManager, mockOmEventTracker, adConfiguration);
    }

    @Test
    public void trackVideoEventTest() {
        videoCreativeModel.getVideoEventUrls().put(VideoAdEvent.Event.AD_COLLAPSE, new ArrayList<String>());

        videoCreativeModel.trackVideoEvent(VideoAdEvent.Event.AD_COLLAPSE);
        verify(mockTrackingManager).fireEventTrackingURLs(any(ArrayList.class));
        verify(mockOmEventTracker).trackOmVideoAdEvent(VideoAdEvent.Event.AD_COLLAPSE);

        videoCreativeModel.trackNonSkippableStandaloneVideoLoaded(false);
        verify(mockOmEventTracker).trackNonSkippableStandaloneVideoLoaded(false);

        videoCreativeModel.trackPlayerStateChange(InternalPlayerState.FULLSCREEN);
        verify(mockOmEventTracker).trackOmPlayerStateChange(InternalPlayerState.FULLSCREEN);

        videoCreativeModel.trackVideoAdStarted(0, 0);
        verify(mockOmEventTracker).trackVideoAdStarted(0, 0);
    }

    @Test
    public void trackVastError_requestsErrorUrlsWithErrorCode() {
        videoCreativeModel.getVideoEventUrls().put(VideoAdEvent.Event.AD_ERROR, new ArrayList<>(Arrays.asList(
                "https://example.com/error/inline?code=[ERRORCODE]&ts=[TIMESTAMP]",
                "https://example.com/error/wrapper?code=%5BERRORCODE%5D"
        )));

        videoCreativeModel.trackVastError(VASTErrorCodes.MEDIA_DISPLAY_ERROR);

        verify(mockTrackingManager).fireEventTrackingURLs(Arrays.asList(
                "https://example.com/error/inline?code=405&ts=[TIMESTAMP]",
                "https://example.com/error/wrapper?code=405"
        ));
    }

    @Test
    public void trackVastError_onlyFirstErrorRequestsErrorUrls() {
        videoCreativeModel.getVideoEventUrls().put(VideoAdEvent.Event.AD_ERROR, new ArrayList<>(Arrays.asList(
                "https://example.com/error?code=[ERRORCODE]"
        )));

        videoCreativeModel.trackVastError(VASTErrorCodes.AD_DISPLAY_TIMEOUT_ERROR);
        videoCreativeModel.trackVastError(VASTErrorCodes.MEDIA_DISPLAY_ERROR);

        verify(mockTrackingManager).fireEventTrackingURLs(Arrays.asList("https://example.com/error?code=304"));
        verifyNoMoreInteractions(mockTrackingManager);
    }

    @Test
    public void trackVastProgress_requestsEachUrlOnceWhenItsOffsetIsReached() {
        videoCreativeModel.setProgressTrackers(Arrays.asList(
                new VideoCreativeModel.ProgressTracker(1_000, "https://example.com/progress/1"),
                new VideoCreativeModel.ProgressTracker(2_500, "https://example.com/progress/2.5"),
                new VideoCreativeModel.ProgressTracker(2_500, "https://example.com/progress/2.5-second"),
                new VideoCreativeModel.ProgressTracker(10_000, "https://example.com/progress/10")
        ));

        videoCreativeModel.trackVastProgress(500);
        verifyNoInteractions(mockTrackingManager);

        videoCreativeModel.trackVastProgress(1_000);
        verify(mockTrackingManager).fireEventTrackingURLs(Arrays.asList("https://example.com/progress/1"));

        videoCreativeModel.trackVastProgress(3_000);
        verify(mockTrackingManager).fireEventTrackingURLs(Arrays.asList(
                "https://example.com/progress/2.5",
                "https://example.com/progress/2.5-second"
        ));

        // Played again from the start: nothing is requested twice.
        videoCreativeModel.trackVastProgress(0);
        videoCreativeModel.trackVastProgress(3_000);
        verifyNoMoreInteractions(mockTrackingManager);

        videoCreativeModel.trackVastProgress(30_000);
        verify(mockTrackingManager).fireEventTrackingURLs(Arrays.asList("https://example.com/progress/10"));
    }

    @Test
    public void trackVastProgress_noTrackers_requestsNothing() {
        videoCreativeModel.trackVastProgress(30_000);

        verifyNoInteractions(mockTrackingManager);
    }

    @Test
    public void trackVastError_noErrorUrls_requestsNothing() {
        videoCreativeModel.trackVastError(VASTErrorCodes.MEDIA_NOT_FOUND_ERROR);

        verifyNoInteractions(mockTrackingManager);
    }

    @Test
    public void registerVideoEventTest() {
        assertEquals(0, videoCreativeModel.getVideoEventUrls().size());
        videoCreativeModel.registerVideoEvent(VideoAdEvent.Event.AD_COLLAPSE, new ArrayList<String>());
        assertEquals(1, videoCreativeModel.getVideoEventUrls().size());
    }
}