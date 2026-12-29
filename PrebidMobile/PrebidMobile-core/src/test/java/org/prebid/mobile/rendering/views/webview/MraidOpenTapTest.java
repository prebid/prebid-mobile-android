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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.prebid.mobile.LogUtil;
import org.prebid.mobile.reflection.sdk.ManagersResolverReflection;
import org.prebid.mobile.rendering.listeners.CreativeViewListener;
import org.prebid.mobile.rendering.models.CreativeModel;
import org.prebid.mobile.rendering.models.HTMLCreative;
import org.prebid.mobile.rendering.mraid.methods.MraidController;
import org.prebid.mobile.rendering.sdk.ManagersResolver;
import org.prebid.mobile.rendering.session.manager.OmAdSessionManager;
import org.prebid.mobile.rendering.views.interstitial.InterstitialManager;
import org.prebid.mobile.rendering.views.webview.mraid.JSInterface;
import org.prebid.mobile.test.utils.WhiteBox;
import org.prebid.mobile.testutils.RecordingLogger;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

/**
 * Calls the "jsBridge" object the way mraid.js does, on the real web views of an ad.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19)
public class MraidOpenTapTest {

    private static final String HTML = "<html></html>";
    private static final String URL = "https://example.com/landing";

    private MraidController mockMraidController;
    private CreativeViewListener mockCreativeViewListener;
    private PrebidWebViewBanner prebidWebView;

    @Before
    public void setUp() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        ManagersResolver.getInstance().prepare(activity);

        InterstitialManager interstitialManager = mock(InterstitialManager.class);
        mockMraidController = mock(MraidController.class);
        mockCreativeViewListener = mock(CreativeViewListener.class);

        CreativeModel mockCreativeModel = mock(CreativeModel.class);
        when(mockCreativeModel.getHtml()).thenReturn(HTML);
        HTMLCreative creative = spy(new HTMLCreative(activity, mockCreativeModel, mock(OmAdSessionManager.class), interstitialManager));
        WhiteBox.setInternalState(creative, "mraidController", mockMraidController);
        creative.setCreativeViewListener(mockCreativeViewListener);

        prebidWebView = new PrebidWebViewBanner(activity, interstitialManager);
        prebidWebView.setCreative(creative);
        prebidWebView.setWebViewDelegate(creative);
        creative.setCreativeView(prebidWebView);
        activity.setContentView(prebidWebView);
    }

    @After
    public void tearDown() {
        ManagersResolverReflection.resetManagers(ManagersResolver.getInstance());
    }

    @Test
    public void openByAd_withoutTap_isBlockedAndNotCountedAsClick() {
        WebViewBase webView = loadAd();

        openByAd(webView);

        verifyOpened(0);
    }

    @Test
    public void openByAd_withoutTap_doesNotLogTheUrl() {
        WebViewBase webView = loadAd();
        RecordingLogger logger = new RecordingLogger(LogUtil.VERBOSE).install();

        try {
            openByAd(webView, "https://name:password@example.com:8443/secret-path?key=secret-query#secret-fragment");
        } finally {
            logger.uninstall();
        }

        List<String> warnings = logger.getMessages(LogUtil.WARN);
        assertEquals(warnings.toString(), 1, warnings.size());
        for (String message : logger.getMessages()) {
            for (String part : new String[]{"password", "example.com", "8443", "secret"}) {
                assertFalse(message, message.contains(part));
            }
        }
    }

    @Test
    public void openByAd_afterTap_opensAndCountsClick() {
        WebViewBase webView = loadAd();

        tap(webView);
        openByAd(webView);

        verifyOpened(1);
    }

    @Test
    public void openByAd_twiceAfterOneTap_opensOnce() {
        WebViewBase webView = loadAd();

        tap(webView);
        openByAd(webView);
        openByAd(webView);

        verifyOpened(1);
    }

    @Test
    public void openByAd_afterScrollThatStartedOnTheAd_isBlocked() {
        WebViewBase webView = loadAd();

        touch(webView, MotionEvent.ACTION_DOWN);
        touch(webView, MotionEvent.ACTION_CANCEL);
        openByAd(webView);

        verifyOpened(0);
    }

    @Test
    public void openByAd_inSecondPartOfTwoPartExpand_needsTapToo() {
        WebViewBase webView = loadSecondPart();

        openByAd(webView);
        verifyOpened(0);

        tap(webView);
        openByAd(webView);
        verifyOpened(1);
    }

    @Test
    public void secondPartOfTwoPartExpand_keepsMoveEventsForTheAd() {
        WebViewBase webView = loadSecondPart();
        touch(webView, MotionEvent.ACTION_DOWN);

        // An OnTouchListener that returns true would hide the event from the web view.
        View.OnTouchListener listener = shadowOf(webView).getOnTouchListener();
        MotionEvent move = event(MotionEvent.ACTION_MOVE);
        assertFalse(listener != null && listener.onTouch(webView, move));
    }

    @Test
    public void ordinaryLink_afterTap_opens() {
        WebViewBase webView = loadAd();

        tap(webView);
        shadowOf(webView).getWebViewClient().shouldOverrideUrlLoading(webView, URL);
        shadowOf(Looper.getMainLooper()).idle();

        verifyOpened(1);
    }

    private WebViewBase loadAd() {
        prebidWebView.loadHTML(HTML, 320, 50);
        return attach(prebidWebView.getWebView());
    }

    private WebViewBase loadSecondPart() {
        prebidWebView.initTwoPartAndLoad("https://example.com/part2.html");
        return attach(prebidWebView.getMraidWebView());
    }

    /**
     * View.post() runs only once the view is attached.
     */
    private WebViewBase attach(WebViewBase webView) {
        prebidWebView.addView(webView);
        prebidWebView.currentWebViewBase = webView;
        shadowOf(Looper.getMainLooper()).idle();
        return webView;
    }

    private void openByAd(WebViewBase webView) {
        openByAd(webView, URL);
    }

    private void openByAd(WebViewBase webView, String url) {
        ((JSInterface) shadowOf(webView).getJavascriptInterface("jsBridge")).open(url);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void tap(WebViewBase webView) {
        touch(webView, MotionEvent.ACTION_DOWN);
        touch(webView, MotionEvent.ACTION_UP);
    }

    private void touch(WebViewBase webView, int action) {
        webView.dispatchTouchEvent(event(action));
    }

    private MotionEvent event(int action) {
        long now = SystemClock.uptimeMillis();
        return MotionEvent.obtain(now, now, action, 0f, 0f, 0);
    }

    private void verifyOpened(int count) {
        verify(mockMraidController, times(count)).handleMraidEvent(any(), any(), any(), any());
        verify(mockCreativeViewListener, times(count)).creativeWasClicked(any(), any());
    }
}
