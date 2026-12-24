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

import android.graphics.Bitmap;
import android.graphics.Color;
import android.text.TextUtils;
import android.util.Log;
import android.view.KeyEvent;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.prebid.mobile.LogUtil;

import java.util.ArrayList;
import java.util.HashSet;

import static android.webkit.WebView.HitTestResult.SRC_ANCHOR_TYPE;
import static android.webkit.WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE;

public class AdWebViewClient extends WebViewClient {

    private static final String TAG = AdWebViewClient.class.getSimpleName();

    private static final String JS__GET_RENDERED_HTML = "javascript:window.HtmlViewer.showHTML" + "('<html>'+document.getElementsByTagName('html')[0].innerHTML+'</html>');";

    protected AdAssetsLoadedListener adAssetsLoadedListener;

    private boolean loadingFinished = true;

    private HashSet<String> urls = new HashSet<>();
    // URLs that were iframe clicks. Kept apart from urls: urls holds what the ad loaded on its own.
    private final HashSet<String> clickUrls = new HashSet<>();
    private String pageUrl;
    private ArrayList<ActionUrl> actionUrls = new ArrayList<>();

    public interface AdAssetsLoadedListener {

        void startLoadingAssets();

        void adAssetsLoaded();

        void notifyMraidScriptInjected();

    }

    public AdWebViewClient(AdAssetsLoadedListener adAssetsLoadedListener) {
        this.adAssetsLoadedListener = adAssetsLoadedListener;
    }

    @Override
    public void onPageStarted(WebView view, String url, Bitmap favicon) {
        if (view == null) {
            LogUtil.error(TAG, "onPageStarted failed, WebView is null");
            return;
        }

        try {
            super.onPageStarted(view, url, favicon);

            pageUrl = url;

            loadingFinished = false;

            adAssetsLoadedListener.startLoadingAssets();
        }
        catch (Exception e) {
            LogUtil.error(TAG, "onPageStarted failed for url: " + url + " : " + Log.getStackTraceString(e));
        }
    }

    @Override
    public void onPageFinished(WebView view, String url) {
        if (view == null) {
            return;
        }
        LogUtil.debug(TAG, "Loading of WebView page finished");
        try {

            adAssetsLoadedListener.adAssetsLoaded();

            view.setBackgroundColor(Color.TRANSPARENT);
        } catch (Exception e) {
            LogUtil.error(TAG, "onPageFinished failed for url: " + url + " : " + Log.getStackTraceString(e));
        }
    }

    @Override
    public void onLoadResource(WebView view, String url) {
        if (view == null) {
            LogUtil.error(TAG, "onPageStarted failed, WebView is null");
            return;
        }

        if (url != null && url.equals(pageUrl)) {
            return;
        }
        try {
            WebViewBase webViewBase = (WebViewBase) view;

            // IMPORTANT: The code below should be performed only to the iframe of the raw ad (without SDK injections).
            // Need to check webViewBase.containsIFrame() because displayed ad could contain another
            // injected script (for example OpenMeasurement) that initializes own resources.
            // Otherwise, we could get an error: jira/browse/MOBILE-5100
            if (webViewBase.containsIFrame() && webViewBase.isClicked() && !urls.contains(url) && isTouchedLinkNavigation(webViewBase, url)) {

                // The tap navigated the ad's iframe. Stop that navigation and treat it as
                // the click directly. Re-loading the URL into the WebView and waiting for
                // shouldOverrideUrlLoading does not work: WebView never calls it for
                // navigations the app starts with loadUrl(), so the landing page would
                // open inside the ad and the click would never reach the browser.
                view.stopLoading();
                handleWebViewClick(url, webViewBase);
                // Not added to urls: a later tap on the same link is a new click. Repeated
                // loads of this navigation are already rejected by isClicked() above.
                clickUrls.add(url);
                return;
            }

            // A click URL is never remembered as already loaded. A link that navigates on
            // touchstart navigates again from its click event, after the tap is used. Remembered,
            // that load would block every later tap on the same link.
            if (!clickUrls.contains(url)) {
                urls.add(url);
            }
            super.onLoadResource(view, url);
        }
        catch (Exception e) {
            LogUtil.error(TAG, "onLoadResource failed for url: " + url + " : " + Log.getStackTraceString(e));
        }
    }

    //gets called when an ad is clicked by user. Takes user to the browser or such
    @Override
    public boolean shouldOverrideUrlLoading(WebView view, String url) {
        LogUtil.debug(TAG, "shouldOverrideUrlLoading, url: " + url);
        if (view == null) {
            LogUtil.error(TAG, "onPageStarted failed, WebView is null");
            return false;
        }

        try {
            if (checkSpecialUrls(url)) {
                return true;
            }

            WebViewBase webViewBase = ((WebViewBase) view);

            if (!webViewBase.isClicked()) {
                // Get the rendered HTML
                reloadUrl(view, JS__GET_RENDERED_HTML);
                return true;
            }

            handleWebViewClick(url, webViewBase);
        }
        catch (Exception e) {
            LogUtil.error(TAG, "shouldOverrideUrlLoading failed for url: " + url + " : " + Log.getStackTraceString(e));
        }
        return true;
    }

    boolean isLoadingFinished() {
        return loadingFinished;
    }

    @Override
    public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
        super.onReceivedError(view, errorCode, description, failingUrl);
    }

    @Override
    public boolean shouldOverrideKeyEvent(WebView view, KeyEvent event) {
        return super.shouldOverrideKeyEvent(view, event);
    }

    public void registerSpecialUrl(ActionUrl actionUrl) {
        if (actionUrl == null || actionUrl.action == null || actionUrl.url == null) return;

        actionUrls.add(actionUrl);
    }

    private boolean checkSpecialUrls(String url) {
        for (ActionUrl actionUrl : actionUrls) {
            if (url.equals(actionUrl.url)) {
                actionUrl.action.run();
                actionUrls.remove(actionUrl);
                return true;
            }
        }
        return false;
    }


    /**
     * Returns true when {@code url} is where the touched link points.
     * <p>
     * The touch flag and an anchor hit test alone don't tie a load to the tap. A tap on a link
     * that doesn't navigate ({@code href="#"}), a link whose onclick fires a tracking pixel, or a
     * long-press leave both set, and the next resource the creative loads
     * (a carousel image, the pixel) would be opened in the browser and counted as the click.
     * <p>
     * Limitation: the href is taken when the finger goes down. A creative that changes where the
     * link goes after that ({@code onclick="this.href=clickTag"}, {@code location.href=...} from
     * an {@code href="#"} link, a timestamp added in onclick) is not matched, so that navigation
     * loads inside the ad and no click is counted. A false click is the worse error for an ad.
     */
    private static boolean isTouchedLinkNavigation(WebViewBase view, String url) {
        WebView.HitTestResult hitTestResult = view.getHitTestResult();
        if (url == null || hitTestResult == null) {
            return false;
        }
        int type = hitTestResult.getType();
        if (type != SRC_ANCHOR_TYPE && type != SRC_IMAGE_ANCHOR_TYPE) {
            return false;
        }
        String href = view.getTouchedLinkHref();
        return href != null && withoutFragment(url).equals(withoutFragment(href));
    }

    private static String withoutFragment(String url) {
        int hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0, hash);
    }

    private void reloadUrl(WebView view, String s) {
        view.stopLoading();

        // Get the rendered HTML
        view.loadUrl(s);
    }

    private void handleWebViewClick(String url, WebViewBase webViewBase) {
        // One tap is one click, on the top-level and the iframe path alike. Without this the
        // touch flag and the last hit test stay set, so the next resource the creative loads
        // (a carousel image, a pixel) would open the browser and count a click with no new tap.
        webViewBase.setIsClicked(false);
        // urls is kept. It holds what the ad loaded before, including the creative's own page.
        // Clearing it let a later tap on an href="#" Replay button, whose onclick reloads the
        // iframe, count the reload as a click and open the creative itself in the browser.
        // Keeping it, the ad behaves after a click as it did before the first one.

        loadingFinished = false;

        String targetUrl = webViewBase.getTargetUrl();
        url = TextUtils.isEmpty(targetUrl) ? url : targetUrl;

        if (webViewBase.canHandleClick()) {
            loadingFinished = true;

            //all(generally non-mraid) comes here - open/click here
            webViewBase.mraidListener.openExternalLink(url);
        }
    }
}
