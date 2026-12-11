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

package org.prebid.mobile.rendering.views.webview;

import android.webkit.WebView;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.prebid.mobile.rendering.views.webview.mraid.BaseJSInterface;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19)
public class AdWebViewClientTest {

    public static final String TEST_URL = "test";

    private AdWebViewClient adWebViewClient;
    private AdWebViewClient.AdAssetsLoadedListener adAssetLoadListener;

    @Before
    public void setup() {
        adAssetLoadListener = mock(AdWebViewClient.AdAssetsLoadedListener.class);

        adWebViewClient = new AdWebViewClient(adAssetLoadListener);
    }

    @Test
    public void onPageStartedLoadingTest() {
        WebView mockWebView = mock(WebView.class);

        adWebViewClient.onPageStarted(mockWebView, TEST_URL, null);

        verify(adAssetLoadListener).startLoadingAssets();
        assertEquals(false, adWebViewClient.isLoadingFinished());
    }

    @Test
    public void onPageFinishedTest() {
        WebView mockWebView = mock(WebView.class);

        adWebViewClient.onPageFinished(mockWebView, TEST_URL);

        verify(adAssetLoadListener).adAssetsLoaded();
        assertEquals(true, adWebViewClient.isLoadingFinished());
    }

    @Test
    public void onLoadResource_clickedIFrameAnchor_opensTheClickUrlExternally() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);

        adWebViewClient.onLoadResource(mockWebView, TEST_URL);

        verify(mockWebView).stopLoading();
        verify(mockListener).openExternalLink(TEST_URL);
        // loadUrl() never reaches shouldOverrideUrlLoading, so it must not be the route to the click.
        verify(mockWebView, never()).loadUrl(anyString());
    }

    @Test
    public void onLoadResource_clickedIFrameImageAnchor_opensTheClickUrlExternally() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE, mockListener);

        adWebViewClient.onLoadResource(mockWebView, TEST_URL);

        verify(mockListener).openExternalLink(TEST_URL);
    }

    @Test
    public void onLoadResource_prefersTheTargetUrlOverTheIFrameNavigation() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        when(mockWebView.getTargetUrl()).thenReturn("https://landing.example");

        adWebViewClient.onLoadResource(mockWebView, TEST_URL);

        verify(mockListener).openExternalLink("https://landing.example");
    }

    @Test
    public void onLoadResource_afterTheTapIsUsed_unrelatedLoadsAreNotClicks() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        boolean[] touched = trackTouches(mockWebView);

        touched[0] = true;
        adWebViewClient.onLoadResource(mockWebView, TEST_URL);
        // The creative keeps loading resources (next carousel image, a pixel) with no new tap.
        // The hit test still reports the last touched anchor, so only the touch flag stops them.
        adWebViewClient.onLoadResource(mockWebView, "https://creative.example/next.png");
        adWebViewClient.onLoadResource(mockWebView, "https://tracker.example/pixel");

        verify(mockListener, times(1)).openExternalLink(anyString());
        verify(mockListener).openExternalLink(TEST_URL);
    }

    @Test
    public void onLoadResource_afterATopLevelClick_unrelatedLoadsAreNotClicks() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        boolean[] touched = trackTouches(mockWebView);

        // A tap on a link in the main document (the markup also contains an iframe).
        touched[0] = true;
        adWebViewClient.shouldOverrideUrlLoading(mockWebView, "https://landing.example/top");
        // The creative then loads another resource with no new tap.
        adWebViewClient.onLoadResource(mockWebView, "https://tracker.example/pixel");

        verify(mockListener, times(1)).openExternalLink(anyString());
        verify(mockListener).openExternalLink("https://landing.example/top");
    }

    @Test
    public void onLoadResource_secondTapOnTheSameLink_opensAgain() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        boolean[] touched = trackTouches(mockWebView);

        touched[0] = true;
        adWebViewClient.onLoadResource(mockWebView, TEST_URL);
        touched[0] = true;
        adWebViewClient.onLoadResource(mockWebView, TEST_URL);

        verify(mockListener, times(2)).openExternalLink(TEST_URL);
    }

    @Test
    public void onLoadResource_replayThatReloadsTheCreativeAfterAClick_isNotAClick() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        boolean[] touched = trackTouches(mockWebView);
        String creativeUrl = "https://creative.example/ad.html";

        // The ad's iframe loads the creative.
        adWebViewClient.onLoadResource(mockWebView, creativeUrl);
        // A tap on the banner link is a click.
        touched[0] = true;
        when(mockWebView.getTouchedLinkHref()).thenReturn("https://landing.example/page");
        adWebViewClient.onLoadResource(mockWebView, "https://landing.example/page");
        // Back in the app, a tap on <a href="#" onclick="location.reload()"> reloads the creative.
        touched[0] = true;
        when(mockWebView.getTouchedLinkHref()).thenReturn(creativeUrl + "#");
        adWebViewClient.onLoadResource(mockWebView, creativeUrl);

        verify(mockListener, times(1)).openExternalLink(anyString());
        verify(mockListener).openExternalLink("https://landing.example/page");
    }

    @Test
    public void onLoadResource_afterATopLevelClick_replayThatReloadsTheCreativeIsNotAClick() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        boolean[] touched = trackTouches(mockWebView);
        String creativeUrl = "https://creative.example/ad.html";

        adWebViewClient.onLoadResource(mockWebView, creativeUrl);
        touched[0] = true;
        adWebViewClient.shouldOverrideUrlLoading(mockWebView, "https://landing.example/top");
        touched[0] = true;
        when(mockWebView.getTouchedLinkHref()).thenReturn(creativeUrl + "#");
        adWebViewClient.onLoadResource(mockWebView, creativeUrl);

        verify(mockListener, times(1)).openExternalLink(anyString());
        verify(mockListener).openExternalLink("https://landing.example/top");
    }

    @Test
    public void onLoadResource_twoLinksThenTheFirstAgain_eachTapIsAClick() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        boolean[] touched = trackTouches(mockWebView);

        tapLink(mockWebView, touched, "https://landing.example/a");
        tapLink(mockWebView, touched, "https://landing.example/b");
        tapLink(mockWebView, touched, "https://landing.example/a");

        verify(mockListener, times(2)).openExternalLink("https://landing.example/a");
        verify(mockListener, times(1)).openExternalLink("https://landing.example/b");
    }

    @Test
    public void onLoadResource_touchstartLinkTappedAgainAfterAnotherClick_isAClick() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        boolean[] touched = trackTouches(mockWebView);
        String landingE = "https://landing.example/e";

        // A link that navigates on touchstart: the tap's click event then navigates again,
        // after the click has already used the tap.
        tapLink(mockWebView, touched, landingE);
        adWebViewClient.onLoadResource(mockWebView, landingE);
        tapLink(mockWebView, touched, "https://landing.example/a");
        tapLink(mockWebView, touched, landingE);

        verify(mockListener, times(2)).openExternalLink(landingE);
    }

    @Test
    public void onLoadResource_touchstartLinkTappedTwice_eachTapIsAClick() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        boolean[] touched = trackTouches(mockWebView);
        String landingE = "https://landing.example/e";

        tapLink(mockWebView, touched, landingE);
        adWebViewClient.onLoadResource(mockWebView, landingE);
        tapLink(mockWebView, touched, landingE);

        verify(mockListener, times(2)).openExternalLink(landingE);
    }

    private void tapLink(WebViewBase mockWebView, boolean[] touched, String href) {
        touched[0] = true;
        when(mockWebView.getTouchedLinkHref()).thenReturn(href);
        adWebViewClient.onLoadResource(mockWebView, href);
    }

    @Test
    public void onLoadResource_withoutATap_isNotAClick() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        when(mockWebView.isClicked()).thenReturn(false);

        adWebViewClient.onLoadResource(mockWebView, TEST_URL);

        verify(mockWebView, never()).stopLoading();
        verify(mockListener, never()).openExternalLink(anyString());
    }

    @Test
    public void onLoadResource_tapThatIsNotOnALink_isNotAClick() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.UNKNOWN_TYPE, mockListener);

        adWebViewClient.onLoadResource(mockWebView, TEST_URL);

        verify(mockWebView, never()).stopLoading();
        verify(mockListener, never()).openExternalLink(anyString());
    }

    @Test
    public void onLoadResource_tapOnAHashLink_nextLoadIsNotAClick() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        // <a href="#"> carousel arrow: the tap doesn't navigate, the carousel loads its next image.
        when(mockWebView.getTouchedLinkHref()).thenReturn("https://creative.example/ad.html#");

        adWebViewClient.onLoadResource(mockWebView, "https://creative.example/next.png");

        verify(mockWebView, never()).stopLoading();
        verify(mockListener, never()).openExternalLink(anyString());
    }

    @Test
    public void onLoadResource_tapOnAJavascriptLink_nextLoadIsNotAClick() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE, mockListener);
        // Chromium doesn't report javascript: links as anchors, so this is a guard, not a device case.
        when(mockWebView.getTouchedLinkHref()).thenReturn("javascript:void(0)");

        adWebViewClient.onLoadResource(mockWebView, "https://creative.example/next.png");

        verify(mockWebView, never()).stopLoading();
        verify(mockListener, never()).openExternalLink(anyString());
    }

    @Test
    public void onLoadResource_onclickTrackerBeforeTheNavigation_onlyTheLinkIsTheClick() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        trackTouches(mockWebView)[0] = true;
        when(mockWebView.getTouchedLinkHref()).thenReturn("https://landing.example/page");

        // The link's onclick fires a tracking pixel, then the link navigates the iframe.
        adWebViewClient.onLoadResource(mockWebView, "https://tracker.example/pixel");
        adWebViewClient.onLoadResource(mockWebView, "https://landing.example/page");

        verify(mockWebView, times(1)).stopLoading();
        verify(mockListener, times(1)).openExternalLink(anyString());
        verify(mockListener).openExternalLink("https://landing.example/page");
    }

    @Test
    public void onLoadResource_longPressOnALink_laterLoadsAreNotClicks() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        // A long-press leaves the touch flag and the hit test on the link, but doesn't navigate.
        when(mockWebView.getTouchedLinkHref()).thenReturn("https://landing.example/page");

        adWebViewClient.onLoadResource(mockWebView, "https://creative.example/next.png");
        adWebViewClient.onLoadResource(mockWebView, "https://tracker.example/pixel");

        verify(mockWebView, never()).stopLoading();
        verify(mockListener, never()).openExternalLink(anyString());
    }

    @Test
    public void onLoadResource_linkWithAFragment_isTheClick() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        when(mockWebView.getTouchedLinkHref()).thenReturn("https://landing.example/page#offer");

        adWebViewClient.onLoadResource(mockWebView, "https://landing.example/page");

        verify(mockListener).openExternalLink("https://landing.example/page");
    }

    @Test
    public void onLoadResource_touchedLinkUnknown_isNotAClick() {
        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        WebViewBase mockWebView = clickedIFrameWebView(WebView.HitTestResult.SRC_ANCHOR_TYPE, mockListener);
        when(mockWebView.getTouchedLinkHref()).thenReturn(null);

        adWebViewClient.onLoadResource(mockWebView, TEST_URL);

        verify(mockWebView, never()).stopLoading();
        verify(mockListener, never()).openExternalLink(anyString());
    }

    /**
     * Backs isClicked()/setIsClicked() on the mock with real state, as WebViewBase's touch
     * listener does, so a test can tell a new tap from a reused one.
     */
    private static boolean[] trackTouches(WebViewBase mockWebView) {
        boolean[] touched = {false};
        when(mockWebView.isClicked()).thenAnswer(invocation -> touched[0]);
        doAnswer(invocation -> {
            touched[0] = invocation.getArgument(0);
            return null;
        }).when(mockWebView).setIsClicked(anyBoolean());
        return touched;
    }

    private static WebViewBase clickedIFrameWebView(int hitTestType, MraidEventsManager.MraidListener listener) {
        WebViewBase mockWebView = mock(WebViewBase.class);
        WebView.HitTestResult mockHitTestResult = mock(WebView.HitTestResult.class);
        mockWebView.mraidListener = listener;

        when(mockWebView.isClicked()).thenReturn(true);
        when(mockWebView.containsIFrame()).thenReturn(true);
        when(mockWebView.getHitTestResult()).thenReturn(mockHitTestResult);
        when(mockHitTestResult.getType()).thenReturn(hitTestType);
        when(mockWebView.getTouchedLinkHref()).thenReturn(TEST_URL);
        when(mockWebView.getMRAIDInterface()).thenReturn(mock(BaseJSInterface.class));
        when(mockWebView.getPreloadedListener()).thenReturn(mock(PreloadManager.PreloadedListener.class));
        when(mockWebView.canHandleClick()).thenReturn(true);
        return mockWebView;
    }

    @Test
    public void shouldOverrideUrlLoadingTest() {
        WebViewBase mockWebView = mock(WebViewBase.class);
        when(mockWebView.isClicked()).thenReturn(false);

        boolean returnValue = adWebViewClient.shouldOverrideUrlLoading(mockWebView, TEST_URL);

        // Get the rendered HTML
        verify(mockWebView).loadUrl("javascript:window.HtmlViewer.showHTML" + "('<html>'+document.getElementsByTagName('html')[0].innerHTML+'</html>');");
        verify(mockWebView).stopLoading();
        assertEquals(true, returnValue);

        MraidEventsManager.MraidListener mockListener = mock(MraidEventsManager.MraidListener.class);
        mockWebView.mraidListener = mockListener;
        when(mockWebView.getMRAIDInterface()).thenReturn(mock(BaseJSInterface.class));
        when(mockWebView.getPreloadedListener()).thenReturn(mock(PreloadManager.PreloadedListener.class));
        when(mockWebView.canHandleClick()).thenReturn(true);
        when(mockWebView.isClicked()).thenReturn(true);
        returnValue = adWebViewClient.shouldOverrideUrlLoading(mockWebView, TEST_URL);
        // Get the rendered HTML
        verify(mockListener).openExternalLink(TEST_URL);
        assertEquals(true, returnValue);
    }
}
