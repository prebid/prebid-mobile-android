/*
 *    Copyright 2020-2021 Prebid.org, Inc.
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

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.prebid.mobile.rendering.bidding.events.EventsNotifier;
import org.prebid.mobile.rendering.models.internal.MacrosModel;
import org.prebid.mobile.rendering.utils.helpers.ExternalViewerUtils;
import org.prebid.mobile.rendering.utils.helpers.MacrosResolutionHelper;
import org.prebid.mobile.rendering.video.vast.AdVerifications;
import org.prebid.mobile.rendering.video.vast.Verification;

import java.lang.ref.WeakReference;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.regex.Pattern;

/**
 * Response native ad object for all assets.
 */
public class PrebidNativeAd {

    // OpenRTB Native 1.2, section 7.6 (event types) and 7.7 (tracking methods).
    private static final int EVENT_IMPRESSION = 1;
    private static final int EVENT_VIEWABLE_MRC50 = 2;
    private static final int METHOD_IMAGE = 1;
    private static final int METHOD_JS = 2;
    // Custom event for a verification script to run in OM SDK, from the IAB guidance "OpenRTB support for OMSDK".
    private static final int EVENT_OMID = 555;
    // An escaped control character, quote or backslash. OM SDK 1.4.1 runs its JavaScript as a javascript: URL, which
    // the WebView unescapes first, so each of these would break the start of the session for all scripts of the ad.
    // OM SDK 1.6.14 doesn't need this check.
    private static final Pattern UNSAFE_ESCAPE = Pattern.compile("%(?:[01]\\p{XDigit}|22|5[Cc])");
    // The characters of CharacterSet.whitespacesAndNewlines, which iOS uses. trim() and Character.isWhitespace() have
    // other sets: both leave out the no-break space, for example.
    private static final Pattern BLANK = Pattern.compile(
            "[\\u0009-\\u000D\\u0020\\u0085\\u00A0\\u1680\\u2000-\\u200B\\u2028\\u2029\\u202F\\u205F\\u3000]*");

    private static final String TAG = "PrebidNativeAd";

    // The registerView() calls that are not applied yet. The main thread applies them in the order of this queue: a call
    // off the main thread has to wait, and a newer call on the main thread must not run before it. The lock of the
    // queue also guards the "expired" field of the ads, so an ad can't expire while one of its registrations waits.
    private static final Queue<Runnable> pendingRegistrations = new ConcurrentLinkedQueue<>();

    private boolean impressionIsNotNotified = true;

    private final ArrayList<NativeTitle> titles = new ArrayList<>();
    private final ArrayList<NativeImage> images = new ArrayList<>();
    private final ArrayList<NativeData> dataList = new ArrayList<>();
    private String clickUrl;
    @Nullable
    private ArrayList<String> imp_trackers;
    @Nullable
    private ArrayList<String> click_trackers;
    private VisibilityDetector visibilityDetector;
    private boolean expired;
    private WeakReference<View> registeredView;
    private PrebidNativeAdEventListener listener;
    private ArrayList<ImpressionTracker> impressionTrackers;
    private ArrayList<ClickTracker> clickTrackers;
    private String winEvent;
    private String impEvent;
    @Nullable
    private String privacyUrl;
    // Null if the ad has no verification scripts. Used only on the main thread.
    @Nullable
    private NativeOmSession omSession;


    private static String resolveNativePrice(String url, String price, Map<String, MacrosModel> priceMacros) {
        if (price == null) {
            return url;
        }
        return MacrosResolutionHelper.resolveAuctionMacros(url, priceMacros).replace("{AUCTION_PRICE}", price);
    }

    public static PrebidNativeAd create(String cacheId) {
        String content = CacheManager.get(cacheId);
        if (!TextUtils.isEmpty(content)) {
            try {
                JSONObject details = new JSONObject(content);
                String admStr = details.getString("adm");
                JSONObject adm = new JSONObject(admStr);

                JSONObject nativeObj;
                if (adm.has("native")) {
                    nativeObj = adm.getJSONObject("native");
                } else {
                    nativeObj = adm;
                }

                String price = details.optString("price", null);
                Map<String, MacrosModel> priceMacros = price == null ? null : MacrosResolutionHelper.auctionPriceMacros(price);
                JSONArray asset = nativeObj.getJSONArray("assets");
                final PrebidNativeAd ad = new PrebidNativeAd();
                CacheManager.registerCacheExpiryListener(cacheId, new CacheExpireListenerImpl(ad));
                for (int i = 0; i < asset.length(); i++) {
                    JSONObject adObject = asset.getJSONObject(i);
                    if (adObject.has("title")) {
                        JSONObject title = adObject.getJSONObject("title");
                        if (title.has("text")) {
                            String titleText = title.getString("text");
                            if (!titleText.isEmpty()) {
                                ad.addTitle(new NativeTitle(titleText));
                            }
                        } else {
                            LogUtil.warning(TAG, "Json title object doesn't have text field");
                        }
                    }
                    if (adObject.has("data")) {
                        JSONObject data = adObject.getJSONObject("data");

                        if (data.has("value")) {
                            int type = 0;
                            if (data.has("type")) {
                                type = data.optInt("type");
                            }
                            String value = data.getString("value");
                            ad.addData(new NativeData(type, value));
                        } else {
                            LogUtil.warning(TAG, "Json data object doesn't have type or value field");
                        }
                    }

                    if (adObject.has("img")) {
                        JSONObject img = adObject.getJSONObject("img");
                        if (img.has("url")) {
                            int type = 0;
                            if (img.has("type")) {
                                type = img.optInt("type");
                            }
                            String url = img.getString("url");
                            ad.addImage(new NativeImage(type, url));
                        } else {
                            LogUtil.warning(TAG, "Json image object doesn't have url or type field");
                        }
                    }
                }

                if (nativeObj.has("link")) {
                    JSONObject link = nativeObj.getJSONObject("link");
                    if (link.has("url")) {
                        String url = link.getString("url");
                        url = resolveNativePrice(url, price, priceMacros);
                        ad.setClickUrl(url);
                    }

                    if (link.has("clicktrackers")) {
                        JSONArray clicktrackers = link.getJSONArray("clicktrackers");
                        if (clicktrackers.length() > 0) {
                            ad.click_trackers = new ArrayList<>();
                            for (int count = 0; count < clicktrackers.length(); count++) {
                                String clickTrackerUrl = clicktrackers.getString(count);
                                clickTrackerUrl = resolveNativePrice(clickTrackerUrl, price, priceMacros);
                                ad.click_trackers.add(clickTrackerUrl);
                            }
                        }
                    }
                }

                ad.imp_trackers = parseImpressionTrackers(nativeObj, price);

                AdVerifications adVerifications = parseOmVerifications(nativeObj, price);
                if (adVerifications != null) {
                    ad.omSession = new NativeOmSession(adVerifications);
                }

                if (nativeObj.has("privacy")) {
                    String url = nativeObj.getString("privacy");
                    ad.setPrivacyUrl(url);
                }
                parseEvents(details, ad);
                return ad;
            } catch (JSONException e) {
                e.printStackTrace();
            }
        }
        return null;
    }

    /**
     * Impression trackers this SDK can honour: image pixels for an impression (event 1) or a
     * 50%-viewable impression (event 2, which is what {@link VisibilityDetector} measures:
     * at least half the view on screen for {@link Util#NATIVE_AD_VISIBLE_PERIOD_MILLIS}),
     * plus the legacy Native 1.1 {@code imptrackers} array.
     * <p>
     * Not fired: JavaScript trackers (method 2), which need a page to run in and would only
     * be downloaded, never executed, if requested as a pixel; and events this SDK does not
     * measure (100% viewable, video, custom), which would otherwise be reported as met at
     * 50% visibility. OM verification scripts are not pixels either: see
     * {@link #parseOmVerifications}. A missing event or method is treated as an impression
     * pixel, as before.
     * The same URL sent in both {@code imptrackers} and {@code eventtrackers}, as Native 1.2
     * recommends during migration, is fired once.
     *
     * @return the tracker URLs, or null if there are none.
     */
    @Nullable
    static ArrayList<String> parseImpressionTrackers(@NonNull JSONObject nativeObj, @Nullable String price) {
        Map<String, MacrosModel> priceMacros = price == null ? null : MacrosResolutionHelper.auctionPriceMacros(price);
        LinkedHashSet<String> urls = new LinkedHashSet<>();

        JSONArray eventTrackers = nativeObj.optJSONArray("eventtrackers");
        if (eventTrackers != null) {
            for (int i = 0; i < eventTrackers.length(); i++) {
                JSONObject tracker = eventTrackers.optJSONObject(i);
                if (tracker == null) {
                    continue;
                }
                String url = tracker.optString("url", "");
                int event = tracker.optInt("event", EVENT_IMPRESSION);
                int method = tracker.optInt("method", METHOD_IMAGE);
                if (url.isEmpty() || isOmTracker(tracker)) {
                    continue;
                }
                if (method != METHOD_IMAGE || (event != EVENT_IMPRESSION && event != EVENT_VIEWABLE_MRC50)) {
                    LogUtil.debug(TAG, "Skipping native event tracker (event " + event + ", method " + method + "): " + urlForLog(url));
                    continue;
                }
                urls.add(resolveNativePrice(url, price, priceMacros));
            }
        }

        JSONArray legacyImpTrackers = nativeObj.optJSONArray("imptrackers");
        if (legacyImpTrackers != null) {
            for (int i = 0; i < legacyImpTrackers.length(); i++) {
                String url = legacyImpTrackers.optString(i, "");
                if (!url.isEmpty()) {
                    urls.add(resolveNativePrice(url, price, priceMacros));
                }
            }
        }

        return urls.isEmpty() ? null : new ArrayList<>(urls);
    }

    private static boolean isOmTracker(@NonNull JSONObject tracker) {
        return hasNumber(tracker, "event", EVENT_OMID) && hasNumber(tracker, "method", METHOD_JS);
    }

    /**
     * Not optInt(): it reads 555.5 as 555.
     *
     * @return true if the value is this number in JSON: 555 or 555.0, but not the string "555". iOS uses the same rule.
     */
    private static boolean hasNumber(@NonNull JSONObject object, @NonNull String key, int number) {
        Object value = object.opt(key);
        return value instanceof Number && ((Number) value).doubleValue() == number;
    }

    /**
     * Verification scripts for OM SDK: JavaScript event trackers (method 2) with the custom event 555. The
     * vendor key and the verification parameters are optional and come from {@code ext.vendorKey} and
     * {@code ext.verification_parameters}. OM SDK takes them only together, so if one is missing or blank, the script
     * runs without both. Other JavaScript trackers are not verification scripts.
     * <p>
     * A tracker that OM SDK can't run is skipped here, because in the session it could break the other ones.
     *
     * @return the scripts, or null if there are none.
     */
    @Nullable
    static AdVerifications parseOmVerifications(@NonNull JSONObject nativeObj, @Nullable String price) {
        JSONArray eventTrackers = nativeObj.optJSONArray("eventtrackers");
        if (eventTrackers == null) {
            return null;
        }

        Map<String, MacrosModel> priceMacros = price == null ? null : MacrosResolutionHelper.auctionPriceMacros(price);
        ArrayList<Verification> verifications = new ArrayList<>();
        for (int i = 0; i < eventTrackers.length(); i++) {
            JSONObject tracker = eventTrackers.optJSONObject(i);
            if (tracker == null || !isOmTracker(tracker)) {
                continue;
            }
            JSONObject ext = tracker.optJSONObject("ext");
            String url = resolveOptionalValue(tracker, "url", price, priceMacros);
            String vendorKey = resolveOptionalValue(ext, "vendorKey", null, null);
            String parameters = resolveOptionalValue(ext, "verification_parameters", price, priceMacros);
            if (vendorKey == null || parameters == null) {
                vendorKey = null;
                parameters = null;
            }
            if (!isUsableScriptUrl(url) || hasUnsafeEscape(url) || hasUnsafeEscape(vendorKey) || hasUnsafeEscape(parameters)) {
                // The URL from the bid: the resolved one may have the price in its path.
                String loggedUrl = urlForLog(tracker.optString("url"));
                LogUtil.warning(TAG, "Skipping unusable OM event tracker: " + vendorKey + ", " + loggedUrl);
                continue;
            }
            verifications.add(new Verification(vendorKey, url, parameters));
        }
        return verifications.isEmpty() ? null : new AdVerifications(verifications);
    }

    /**
     * OM SDK puts the URL into JavaScript as it is, so a URL with a quote, for example, would break the script.
     *
     * @return true for a valid http(s) URL with a host. iOS uses the same rule.
     */
    private static boolean isUsableScriptUrl(@Nullable String url) {
        try {
            // URI.getHost() is null for a host with an underscore, so the host comes from URL.
            String host = new URL(url).getHost();
            // Unlike URL, URI rejects characters and escapes that aren't valid.
            String scheme = new URI(url).getScheme();
            return !TextUtils.isEmpty(host) && ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme));
        } catch (MalformedURLException | URISyntaxException e) {
            return false;
        }
    }

    private static boolean hasUnsafeEscape(@Nullable String value) {
        return value != null && UNSAFE_ESCAPE.matcher(value).find();
    }

    /**
     * @return the value with its price macros replaced, or null if it is blank (as on iOS) or isn't a JSON string.
     */
    @Nullable
    private static String resolveOptionalValue(
            @Nullable JSONObject object, @NonNull String key, @Nullable String price, @Nullable Map<String, MacrosModel> priceMacros
    ) {
        // Not optString(): it turns any other JSON value into a string.
        Object value = object == null ? null : object.opt(key);
        if (!(value instanceof String)) {
            return null;
        }
        String resolved = resolveNativePrice((String) value, price, priceMacros);
        return BLANK.matcher(resolved).matches() ? null : resolved;
    }

    /**
     * @return the URL without its user info, query and fragment, because they may be private.
     */
    private static String urlForLog(@NonNull String url) {
        return url.replaceFirst("(?s)[?#].*", "").replaceFirst("[^/]*@", "");
    }

    private static void parseEvents(
            JSONObject bidJson,
            PrebidNativeAd ad
    ) {
        ad.winEvent = EventsNotifier.parseEvent("win", bidJson);
        ad.impEvent = EventsNotifier.parseEvent("imp", bidJson);
    }


    private PrebidNativeAd() {
    }

    public void addTitle(NativeTitle title) {
        titles.add(title);
    }

    public void addData(NativeData data) {
        dataList.add(data);
    }

    public void addImage(NativeImage image) {
        images.add(image);
    }

    @NonNull
    public ArrayList<NativeTitle> getTitles() {
        return titles;
    }

    @NonNull
    public ArrayList<NativeImage> getImages() {
        return images;
    }

    @NonNull
    public ArrayList<NativeData> getDataList() {
        return dataList;
    }

    public String getClickUrl() {
        return clickUrl;
    }

    private void setClickUrl(String clickUrl) {
        this.clickUrl = clickUrl;
    }

    /**
     * @return First title or empty string if it doesn't exist
     */
    @NonNull
    public String getTitle() {
        if (!titles.isEmpty()) {
            return titles.get(0).getText();
        }
        return "";
    }

    /**
     * @return First description data value or empty string if it doesn't exist
     */
    @NonNull
    public String getDescription() {
        for (NativeData data : dataList) {
            if (data.getType() == NativeData.Type.DESCRIPTION) {
                return data.getValue();
            }
        }
        return "";
    }

    /**
     * @return First icon url or empty string if it doesn't exist
     */
    @NonNull
    public String getIconUrl() {
        for (NativeImage image : images) {
            if (image.getType() == NativeImage.Type.ICON) {
                return image.getUrl();
            }
        }
        return "";
    }

    /**
     * @return First main image url or empty string if it doesn't exist
     */
    @NonNull
    public String getImageUrl() {
        for (NativeImage image : images) {
            if (image.getType() == NativeImage.Type.MAIN_IMAGE) {
                return image.getUrl();
            }
        }
        return "";
    }

    /**
     * @return First call to action data value or empty string if it doesn't exist
     */
    @NonNull
    public String getCallToAction() {
        for (NativeData data : dataList) {
            if (data.getType() == NativeData.Type.CALL_TO_ACTION) {
                return data.getValue();
            }
        }
        return "";
    }

    /**
     * @return First sponsored by data value or empty string if it doesn't exist
     */
    @NonNull
    public String getSponsoredBy() {
        for (NativeData data : dataList) {
            if (data.getType() == NativeData.Type.SPONSORED_BY) {
                return data.getValue();
            }
        }
        return "";
    }

    @Nullable
    public String getPrivacyUrl() {
        return privacyUrl;
    }

    private void setPrivacyUrl(@Nullable String url) {
        privacyUrl = url;
    }

    /**
     * This API is used to register the view for Ad Events (#onAdClicked(), #onAdImpression, #onAdExpired).
     * <p>
     * If the ad has Open Measurement verification scripts, they start measuring the container here, and stop
     * when the container is registered for another ad, when its Activity is destroyed, or when it is garbage
     * collected.
     * <p>
     * This method can be called on any thread. The impression tracking and the click listeners are always set up on
     * the main thread, so after a call on another thread they may start to work a moment after this method returns.
     *
     * @param container      the native ad container used to track impression
     * @param clickableViews list of views that should handle click
     * @param listener must not contain any references to View, Activity, because it can be in memory for a long time.
     *                 Should be class implementation and not anonymous object.
     *                 If it is anonymous class it can produce memory leak.
     * @return true if views registered successfully, false if there are no views or the ad has expired
     */
    public boolean registerView(View container, List<View> clickableViews, final PrebidNativeAdEventListener listener) {
        if (container == null || clickableViews == null || clickableViews.isEmpty()) {
            return false;
        }
        // The app may change its list before the main thread gets to this registration.
        List<View> views = new ArrayList<>(clickableViews);
        // Another thread may register the ad at the same time, so nothing of the ad changes here: the queue decides
        // which registration is the last one, and that one sets everything.
        synchronized (pendingRegistrations) {
            if (expired) {
                return false;
            }
            pendingRegistrations.add(() -> applyRegistration(container, views, listener));
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runPendingRegistrations();
        } else {
            new Handler(Looper.getMainLooper()).post(PrebidNativeAd::runPendingRegistrations);
        }
        return true;
    }

    @MainThread
    private static void runPendingRegistrations() {
        Runnable registration;
        while ((registration = pendingRegistrations.poll()) != null) {
            registration.run();
        }
    }

    @MainThread
    private void applyRegistration(View container, List<View> clickableViews, PrebidNativeAdEventListener listener) {
        this.listener = listener;
        registeredView = new WeakReference<>(container);
        trackImpression(container);
        setClickListeners(container, clickableViews, listener);
    }

    /**
     * Makes the ad expired, so it can't be registered anymore. Only a live registered view keeps the ad, also if its
     * registration still waits for the main thread. An ad that was never registered expires too.
     *
     * @return false if the ad is kept.
     */
    @MainThread
    private boolean expire() {
        while (true) {
            runPendingRegistrations();
            if (registeredView != null && registeredView.get() != null) {
                return false;
            }
            synchronized (pendingRegistrations) {
                // Another thread may have added a registration in the meantime.
                if (pendingRegistrations.isEmpty()) {
                    expired = true;
                    return true;
                }
            }
        }
    }

    private void createImpressionTrackers(View view) {
        ArrayList<String> combinedImpTrackers = new ArrayList<>();
        if (imp_trackers != null) {
            combinedImpTrackers.addAll(imp_trackers);
        }
        if (impEvent != null) {
            combinedImpTrackers.add(impEvent);
        }

        impressionTrackers = new ArrayList<>();
        for (String url : combinedImpTrackers) {
            ImpressionTracker impressionTracker = ImpressionTracker.create(url, visibilityDetector, view.getContext(), new ImpressionTrackerListener() {
                @Override
                public void onImpressionTrackerFired() {
                    if (listener != null) {
                        listener.onAdImpression();
                    }
                }
            });
            impressionTrackers.add(impressionTracker);
        }
    }

    /**
     * Starts the OM session and then the visibility checks. The session goes first: it creates a WebView, which
     * blocks the main thread, and the checks that wait for the thread then run all at once, so they would count
     * time that hasn't passed. Nothing else runs on the main thread in between, so the image trackers and the OM
     * impression count the same checks.
     */
    @MainThread
    private void trackImpression(View container) {
        NativeOmSession.register(container, omSession);

        visibilityDetector = VisibilityDetector.create(container);
        createImpressionTrackers(container);
        if (omSession != null) {
            omSession.watchImpression(visibilityDetector);
        }
    }

    /**
     * A click listener makes its view clickable. If the view is already laid out, Android allows that only on the
     * main thread.
     */
    @MainThread
    private void setClickListeners(View container, List<View> clickableViews, PrebidNativeAdEventListener listener) {
        container.setOnClickListener(v -> handleClick(v, listener));
        for (View view : clickableViews) {
            if (view != null) {
                view.setOnClickListener(v -> handleClick(v, listener));
            }
        }
    }

    protected boolean registerPrebidNativeAdEventListener(PrebidNativeAdEventListener listener) {
        this.listener = listener;
        return true;
    }

    private boolean handleClick(View v, PrebidNativeAdEventListener listener) {
        if (clickUrl == null || clickUrl.isEmpty()) {
            return false;
        }

        // open browser
        if (openNativeIntent(clickUrl, v.getContext())) {
            if (listener != null) {
                listener.onAdClicked();
            }
            fireClickTrackers(v.getContext());
            return true;
        }
        return false;
    }

    private boolean openNativeIntent(
            String url,
            Context context
    ) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ExternalViewerUtils.startActivity(context, intent);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        }
    }

    public String getWinEvent() {
        return winEvent;
    }

    public String getImpEvent() {
        return impEvent;
    }


    private void notifyImpressionEvent() {
        if (impressionIsNotNotified) {
            impressionIsNotNotified = false;
            EventsNotifier.notify(impEvent);
        }
    }

    private void fireClickTrackers(Context context) {
        if (click_trackers == null) {
            return;
        }
        for (String url: click_trackers) {
            ClickTracker.createAndFire(url, context, null);
        }
    }

    static class CacheExpireListenerImpl implements CacheManager.CacheExpiryListener {

        private PrebidNativeAd ad;

        public CacheExpireListenerImpl(PrebidNativeAd ad) {
            this.ad = ad;
        }

        @Override
        public void onCacheExpired() {
            LogUtil.error(TAG, "Cache expired");
            if (!ad.expire()) return;

            if (ad.listener != null) {
                ad.listener.onAdExpired();
            }
            if (ad.omSession != null) {
                ad.omSession.finish();
            }
            if (ad.visibilityDetector != null) {
                ad.visibilityDetector.destroy();
                ad.visibilityDetector = null;
            }
            ad.impressionTrackers = null;
            ad.clickTrackers = null;
            ad.listener = null;
        }

    }

}
