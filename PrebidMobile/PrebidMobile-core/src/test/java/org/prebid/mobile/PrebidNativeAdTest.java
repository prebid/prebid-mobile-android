package org.prebid.mobile;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.prebid.mobile.reflection.Reflection;
import org.prebid.mobile.rendering.video.vast.AdVerifications;
import org.prebid.mobile.rendering.video.vast.Verification;
import org.prebid.mobile.test.utils.ResourceUtils;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
public class PrebidNativeAdTest {

    private static final String THREAD_CHECK_SETTING = "sAutoFocusableOffUIThreadWontNotifyParents";

    private final List<PrebidNativeAd> adsWithClickUrl = new ArrayList<>();
    private FrameLayout root;
    private Boolean previousThreadCheckSetting;

    @Before
    public void setUp() {
        CacheManager.clear();
    }

    @After
    public void tearDown() {
        // A test that failed may leave registrations in the queue, and the queue is static.
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        // Stops the visibility checks.
        for (PrebidNativeAd ad : adsWithClickUrl) {
            VisibilityDetector detector = Reflection.getFieldOf(ad, "visibilityDetector");
            if (detector != null) {
                detector.destroy();
            }
        }
        if (previousThreadCheckSetting != null) {
            Reflection.setStaticVariableTo(View.class, THREAD_CHECK_SETTING, previousThreadCheckSetting);
        }
    }

    @Test
    public void cachedNativeAdResolvesPricesInClickAndTrackingUrls() throws Exception {
        String url = "https://example.test/?plain=${AUCTION_PRICE}&encoded=${AUCTION_PRICE:B64}&legacy={AUCTION_PRICE}";
        JSONObject bid = new JSONObject(ResourceUtils.convertResourceToString("PrebidServerValidResponsePrebidNativeNativeBid.json"));
        JSONObject nativeAd = new JSONObject(bid.getString("adm"));
        nativeAd.getJSONObject("link").put("url", url).put("clicktrackers", new JSONArray().put(url));
        nativeAd.put("eventtrackers", new JSONArray().put(new JSONObject().put("event", 1).put("method", 1).put("url", url)));
        nativeAd.put("imptrackers", new JSONArray().put(url));
        bid.put("adm", nativeAd.toString());
        assertNativeUrls(bid, "https://example.test/?plain=0.05&encoded=MC4wNQ==&legacy=0.05");

        bid.remove("price");
        assertNativeUrls(bid, url);
        bid.put("price", 0.05);
        String literal = "https://example.test/literal";
        nativeAd.getJSONObject("link").put("url", literal).put("clicktrackers", new JSONArray().put(literal));
        nativeAd.getJSONArray("eventtrackers").getJSONObject(0).put("url", literal);
        nativeAd.put("imptrackers", new JSONArray().put(literal));
        bid.put("adm", nativeAd.toString());
        assertNativeUrls(bid, literal);
    }

    private void assertNativeUrls(JSONObject bid, String expected) {
        PrebidNativeAd ad = PrebidNativeAd.create(CacheManager.save(bid.toString()));
        assertNotNull(ad);
        assertEquals(expected, ad.getClickUrl());
        assertEquals(Collections.singletonList(expected), Reflection.getFieldOf(ad, "click_trackers"));
        assertEquals(Collections.singletonList(expected), PrebidNativeAdTestHelper.reflectAdmImpressionTrackers(ad));
    }

    @Test
    public void registerView_withAllTrackers() {
        PrebidNativeAd nativeAd = PrebidNativeAdTestHelper.nativeAdFromFile("PrebidNativeAdTest/Full.json");

        assertEquals("https://prebid.qa.openx.net//event?t=win&b=5f6bec03-a3ae-4084-b2ae-dedfb0ac01ff&a=b4eb1475-4e3d-4186-97b7-25b6a6cf8618&bidder=openx&ts=1643899069308", nativeAd.getWinEvent());
        assertEquals("https://prebid.qa.openx.net//event?t=imp&b=5f6bec03-a3ae-4084-b2ae-dedfb0ac01ff&a=b4eb1475-4e3d-4186-97b7-25b6a6cf8618&bidder=openx&ts=1643899069308", nativeAd.getImpEvent());

        // The fixture's only event tracker is the OM SDK verification script (method 2, JS,
        // custom event 555). It is not an impression pixel and must not be requested as one.
        assertNull(PrebidNativeAdTestHelper.reflectAdmImpressionTrackers(nativeAd));


        View view = PrebidNativeAdTestHelper.createViewMock();
        nativeAd.registerView(view, Collections.singletonList(view), mock(PrebidNativeAdEventListener.class));


        ArrayList<ImpressionTracker> trackerObjects = PrebidNativeAdTestHelper.reflectImpressionTrackerObjects(nativeAd);
        assertEquals(1, trackerObjects.size());
        assertEquals("https://prebid.qa.openx.net//event?t=imp&b=5f6bec03-a3ae-4084-b2ae-dedfb0ac01ff&a=b4eb1475-4e3d-4186-97b7-25b6a6cf8618&bidder=openx&ts=1643899069308", PrebidNativeAdTestHelper.reflectImpressionTrackerUrl(trackerObjects.get(0)));
    }

    @Test
    public void parseImpressionTrackers_firesOnlyImagePixelsForMeasuredEvents() throws Exception {
        JSONObject nativeObj = new JSONObject("{\"eventtrackers\":["
                + "{\"event\":1,\"method\":1,\"url\":\"https://t.example/imp\"},"
                + "{\"event\":2,\"method\":1,\"url\":\"https://t.example/mrc50\"},"
                + "{\"event\":3,\"method\":1,\"url\":\"https://t.example/mrc100\"},"
                + "{\"event\":4,\"method\":1,\"url\":\"https://t.example/video50\"},"
                + "{\"event\":555,\"method\":1,\"url\":\"https://t.example/custom\"},"
                + "{\"event\":1,\"method\":2,\"url\":\"https://t.example/trk.js\"}"
                + "]}");

        ArrayList<String> trackers = PrebidNativeAd.parseImpressionTrackers(nativeObj, null);

        assertEquals(2, trackers.size());
        assertEquals("https://t.example/imp", trackers.get(0));
        assertEquals("https://t.example/mrc50", trackers.get(1));
    }

    @Test
    public void parseImpressionTrackers_firesLegacyImptrackers() throws Exception {
        // Native 1.1 bidders still send imptrackers; they were previously ignored entirely.
        JSONObject nativeObj = new JSONObject("{\"imptrackers\":[\"https://t.example/legacy?p={AUCTION_PRICE}\"]}");

        ArrayList<String> trackers = PrebidNativeAd.parseImpressionTrackers(nativeObj, "1.25");

        assertEquals(1, trackers.size());
        assertEquals("https://t.example/legacy?p=1.25", trackers.get(0));
    }

    @Test
    public void parseImpressionTrackers_sameUrlInBothFieldsFiresOnce() throws Exception {
        // Native 1.2 recommends sending both fields while buyers migrate.
        JSONObject nativeObj = new JSONObject("{"
                + "\"eventtrackers\":[{\"event\":1,\"method\":1,\"url\":\"https://t.example/imp\"}],"
                + "\"imptrackers\":[\"https://t.example/imp\",\"https://t.example/other\"]}");

        ArrayList<String> trackers = PrebidNativeAd.parseImpressionTrackers(nativeObj, null);

        assertEquals(2, trackers.size());
        assertEquals("https://t.example/imp", trackers.get(0));
        assertEquals("https://t.example/other", trackers.get(1));
    }

    @Test
    public void parseImpressionTrackers_missingEventOrMethodIsTreatedAsAnImpressionPixel() throws Exception {
        JSONObject nativeObj = new JSONObject("{\"eventtrackers\":["
                + "{\"url\":\"https://t.example/no-fields\"},"
                + "{\"event\":1,\"url\":\"https://t.example/no-method\"},"
                + "{\"method\":1,\"url\":\"https://t.example/no-event\"},"
                + "{\"event\":1,\"method\":1}"
                + "]}");

        ArrayList<String> trackers = PrebidNativeAd.parseImpressionTrackers(nativeObj, null);

        assertEquals(3, trackers.size());
    }

    @Test
    public void parseImpressionTrackers_noneReturnsNull() throws Exception {
        assertNull(PrebidNativeAd.parseImpressionTrackers(new JSONObject("{}"), null));
        assertNull(PrebidNativeAd.parseImpressionTrackers(new JSONObject(
                "{\"eventtrackers\":[{\"event\":1,\"method\":2,\"url\":\"https://t.example/trk.js\"}]}"), null));
    }

    @Test
    public void parseOmVerifications_readsUrlVendorAndParameters() {
        PrebidNativeAd nativeAd = PrebidNativeAdTestHelper.nativeAdFromFile("PrebidNativeAdTest/Full.json");

        NativeOmSession session = Reflection.getFieldOf(nativeAd, "omSession");
        AdVerifications adVerifications = Reflection.getFieldOf(session, "adVerifications");

        assertEquals(1, adVerifications.getVerifications().size());
        assertVerification(
                adVerifications.getVerifications().get(0),
                "https://s3-us-west-2.amazonaws.com/omsdk-files/compliance-js/omid-validation-verification-script-v1.js",
                "iabtechlab.com-omid",
                "iabtechlab-Openx"
        );
    }

    @Test
    public void parseOmVerifications_keepsEveryScriptWithOrWithoutExt() throws Exception {
        JSONObject nativeObj = new JSONObject("{\"eventtrackers\":["
                + "{\"event\":555,\"method\":2,\"url\":\"https://v.example/1.js\",\"ext\":{\"vendorKey\":\"one.com-omid\",\"verification_parameters\":\"p=1\"}},"
                + "{\"event\":1,\"method\":1,\"url\":\"https://t.example/imp\"},"
                + "{\"event\":555,\"method\":2,\"url\":\"https://v.example/2.js\"},"
                + "{\"event\":555,\"method\":2,\"url\":\"https://v.example/3.js\",\"ext\":{\"vendorKey\":null,\"verification_parameters\":\"\"}},"
                + "{\"event\":555,\"method\":2,\"url\":\"https://v.example/4.js\",\"ext\":{\"vendorKey\":\"four.com-omid\"}}"
                + "]}");

        List<Verification> verifications = PrebidNativeAd.parseOmVerifications(nativeObj, null).getVerifications();

        assertEquals(4, verifications.size());
        assertVerification(verifications.get(0), "https://v.example/1.js", "one.com-omid", "p=1");
        assertVerification(verifications.get(1), "https://v.example/2.js", null, null);
        assertVerification(verifications.get(2), "https://v.example/3.js", null, null);
        assertVerification(verifications.get(3), "https://v.example/4.js", null, null);
    }

    @Test
    public void parseOmVerifications_ignoresOtherTrackers() throws Exception {
        assertNull(PrebidNativeAd.parseOmVerifications(new JSONObject("{}"), null));
        assertNull(PrebidNativeAd.parseOmVerifications(new JSONObject("{\"eventtrackers\":["
                + "{\"event\":1,\"method\":2,\"url\":\"https://t.example/trk.js\"},"
                + "{\"event\":555,\"method\":1,\"url\":\"https://t.example/custom\"},"
                + "{\"event\":555,\"url\":\"https://t.example/no-method\"},"
                + "{\"method\":2,\"url\":\"https://t.example/no-event.js\"},"
                + "{\"event\":555,\"method\":2},"
                + "{\"event\":555,\"method\":2,\"url\":\"\"}"
                + "],\"jstracker\":\"<script src='https://t.example/legacy.js'></script>\"}"), null));
    }

    @Test
    public void parseOmVerifications_skipsUnusableUrlsOneByOne() throws Exception {
        List<String> unusable = Arrays.asList(
                // Not absolute.
                "",
                "omid.js",
                "/omid.js",
                "//v.example/omid.js",
                "v.example/omid.js",
                // Another scheme.
                "ftp://v.example/omid.js",
                "file:///sdcard/omid.js",
                "data:text/javascript,1",
                "javascript:alert(1)",
                "about:blank",
                // No host.
                "https://",
                "https:omid.js",
                "https:/omid.js",
                "https:///omid.js",
                "https://:8080/omid.js",
                // Not valid as sent.
                " https://v.example/omid.js",
                "https://v.example/omid.js ",
                "https://v.example/a b.js",
                "https://v.example/a\nb.js",
                "https://v.example/a\"b.js",
                "https://v.example/a\\b.js",
                "https://v.example/omid.js?a|b",
                "https://v.example/omid.js?p=${MACRO}",
                "https://v.example/omid.js?a<b",
                "https://v.example/omid.js?a>b",
                "https://v.example/omid.js?a^b",
                "https://v.example/%zz.js",
                "https://v.example/omid.js?p=50%",
                "https://v.example/omid.js?p=100%&y=1",
                // Valid, but they would break the JavaScript of OM SDK 1.4.1.
                "https://v.example/a%22b.js",
                "https://v.example/a%5cb.js",
                "https://v.example/a%0Ab.js"
        );
        List<String> usable = Arrays.asList(
                "http://v.example/omid.js",
                "HTTPS://v.example:8443/omid.js?a=1&x=%7Bq%7D#f",
                "https://my_vendor.example/omid.js"
        );
        JSONArray trackers = new JSONArray();
        for (int i = 0; i < unusable.size(); i++) {
            trackers.put(omTracker(unusable.get(i)));
            trackers.put(omTracker(usable.get(i % usable.size())));
        }
        trackers.put(omTracker(true)).put(omTracker(new JSONArray().put("https://v.example/omid.js")));

        List<Verification> verifications = PrebidNativeAd.parseOmVerifications(
                new JSONObject().put("eventtrackers", trackers), null).getVerifications();

        assertEquals(unusable.size(), verifications.size());
        for (int i = 0; i < unusable.size(); i++) {
            assertEquals(usable.get(i % usable.size()), verifications.get(i).getJsResource());
        }
    }

    private static JSONObject omTracker(Object url) throws Exception {
        return new JSONObject().put("event", 555).put("method", 2).put("url", url);
    }

    @Test
    public void parseOmVerifications_ignoresVendorAndParametersThatAreNotStrings() throws Exception {
        for (Object value : Arrays.asList(true, 1, new JSONArray().put("a"), new JSONObject().put("a", "b"), JSONObject.NULL, "")) {
            JSONObject tracker = omTracker("https://v.example/omid.js")
                    .put("ext", new JSONObject().put("vendorKey", value).put("verification_parameters", value));

            List<Verification> verifications = PrebidNativeAd.parseOmVerifications(
                    new JSONObject().put("eventtrackers", new JSONArray().put(tracker)), null).getVerifications();

            assertVerification(verifications.get(0), "https://v.example/omid.js", null, null);
        }
    }

    @Test
    public void parseOmVerifications_dropsVendorAndParametersUnlessBothAreUsable() throws Exception {
        // An escaped quote stops OM SDK 1.4.1, but only if the value gets there.
        String[][] incomplete = {
                {null, "%7B%22a%22%3A1%7D"}, {"", "%7B%22a%22%3A1%7D"}, {" \t\n", "%7B%22a%22%3A1%7D"},
                {"vendor%22", null}, {"vendor%22", ""}, {"vendor%22", " \t\n"},
                // Blank after the macro is replaced.
                {"vendor%22", "${AUCTION_PRICE}"}
        };
        for (String[] pair : incomplete) {
            Verification verification = parseOmVerification(pair[0], pair[1]);
            assertNotNull(Arrays.toString(pair), verification);
            assertVerification(verification, "https://v.example/omid.js", null, null);
        }

        assertVerification(parseOmVerification("v.com-omid", "%7Ba%7D"), "https://v.example/omid.js", "v.com-omid", "%7Ba%7D");
        assertNull(parseOmVerification("v.com-omid", "%7B%22a%22%3A1%7D"));
        assertNull(parseOmVerification("vendor%22", "p=1"));
    }

    @Test
    public void parseOmVerifications_blankVendorOrParametersAreTheSameAsOnIos() throws Exception {
        // All characters of CharacterSet.whitespacesAndNewlines.
        String blanks = "\t\n\u000B\f\r \u0085\u00A0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200A\u200B"
                + "\u2028\u2029\u202F\u205F\u3000";
        List<String> blankValues = new ArrayList<>(Arrays.asList(blanks, " \u00A0\t\u200B\u0085 "));
        for (char blank : blanks.toCharArray()) {
            blankValues.add(String.valueOf(blank));
        }
        for (String blank : blankValues) {
            assertVerification(parseOmVerification(blank, "p=1"), "https://v.example/omid.js", null, null);
            assertVerification(parseOmVerification("v.com-omid", blank), "https://v.example/omid.js", null, null);
        }

        // Control characters, and characters that look blank but aren't whitespace, are text on iOS.
        for (char text : "\u0000\u0008\u000E\u001B\u001C\u001D\u001E\u001F\u007F\u180E\u200C\u2060\uFEFF".toCharArray()) {
            String value = String.valueOf(text);
            assertVerification(parseOmVerification(value, "p=1"), "https://v.example/omid.js", value, "p=1");
            assertVerification(parseOmVerification("v.com-omid", value), "https://v.example/omid.js", "v.com-omid", value);
        }
    }

    @Test
    public void parseOmVerifications_keepsBlankCharactersNextToText() throws Exception {
        for (String value : Arrays.asList("\u00A0a", "a\u00A0", "a\u00A0b", " \u200B\u0085a\u202F\n")) {
            assertVerification(parseOmVerification(value, value), "https://v.example/omid.js", value, value);
        }
    }

    private static Verification parseOmVerification(String vendorKey, String parameters) throws Exception {
        JSONObject ext = new JSONObject().putOpt("vendorKey", vendorKey).putOpt("verification_parameters", parameters);
        JSONObject nativeObj = new JSONObject().put("eventtrackers", new JSONArray()
                .put(omTracker("https://v.example/omid.js").put("ext", ext)));
        AdVerifications adVerifications = PrebidNativeAd.parseOmVerifications(nativeObj, "");
        return adVerifications == null ? null : adVerifications.getVerifications().get(0);
    }

    @Test
    public void parseOmVerifications_eventAndMethodMustBeWholeNumbers() throws Exception {
        // As they come in a bid, because the parser decides on the type of a number.
        assertTrue(isOmTracker("555", "2"));
        assertTrue(isOmTracker("555.0", "2.0"));
        assertTrue(isOmTracker("5.55e2", "2"));

        assertFalse(isOmTracker("555.5", "2.9"));
        assertFalse(isOmTracker("555.5", "2"));
        assertFalse(isOmTracker("555", "2.9"));
        assertFalse(isOmTracker("554.9", "2"));
        assertFalse(isOmTracker("-555", "2"));
        // 555 and 2 after an overflow.
        assertFalse(isOmTracker("4294967851", "4294967298"));
        // Not a number in the bid. iOS doesn't accept it either.
        assertFalse(isOmTracker("\"555\"", "\"2\""));
        assertFalse(isOmTracker("\"555\"", "2"));
        assertFalse(isOmTracker("555", "\"2\""));
        assertFalse(isOmTracker("\"555.5\"", "\"2.9\""));
        assertFalse(isOmTracker("true", "true"));
        assertFalse(isOmTracker("null", "null"));
        assertFalse(isOmTracker("[555]", "[2]"));
    }

    @Test
    public void parseImpressionTrackers_verificationScriptWithBadEventOrMethodIsNotAPixel() throws Exception {
        assertNull(PrebidNativeAd.parseImpressionTrackers(nativeObjWithTracker("555.5", "2.9"), null));
        assertNull(PrebidNativeAd.parseImpressionTrackers(nativeObjWithTracker("\"555\"", "\"2\""), null));
    }

    private static boolean isOmTracker(String event, String method) throws Exception {
        return PrebidNativeAd.parseOmVerifications(nativeObjWithTracker(event, method), null) != null;
    }

    private static JSONObject nativeObjWithTracker(String event, String method) throws Exception {
        return new JSONObject("{\"eventtrackers\":[{\"event\":" + event + ",\"method\":" + method
                + ",\"url\":\"https://v.example/omid.js\"}]}");
    }

    @Test
    public void parseOmVerifications_resolvesPriceMacros() throws Exception {
        JSONObject nativeObj = new JSONObject("{\"eventtrackers\":[{\"event\":555,\"method\":2,"
                + "\"url\":\"https://v.example/omid.js?p=${AUCTION_PRICE}\","
                + "\"ext\":{\"vendorKey\":\"one.com-omid\",\"verification_parameters\":\"p=${AUCTION_PRICE}\"}}]}");

        List<Verification> verifications = PrebidNativeAd.parseOmVerifications(nativeObj, "1.25").getVerifications();

        assertVerification(verifications.get(0), "https://v.example/omid.js?p=1.25", "one.com-omid", "p=1.25");
    }

    private static void assertVerification(Verification verification, String url, String vendor, String parameters) {
        assertEquals(url, verification.getJsResource());
        assertEquals(vendor, verification.getVendor());
        assertEquals(parameters, verification.getVerificationParameters());
    }

    @Test
    public void registerView_withoutTrackers() {
        PrebidNativeAd nativeAd = PrebidNativeAdTestHelper.nativeAdFromFile("PrebidNativeAdTest/WithoutTrackers.json");

        assertNull(nativeAd.getWinEvent());
        assertNull(nativeAd.getImpEvent());
        assertNull(PrebidNativeAdTestHelper.reflectAdmImpressionTrackers(nativeAd));


        View view = PrebidNativeAdTestHelper.createViewMock();
        nativeAd.registerView(view, Collections.singletonList(view), mock(PrebidNativeAdEventListener.class));


        ArrayList<ImpressionTracker> trackerObjects = PrebidNativeAdTestHelper.reflectImpressionTrackerObjects(nativeAd);
        assertEquals(0, trackerObjects.size());
    }

    @Test
    public void nativeAdParser() {
        PrebidNativeAd nativeAd = PrebidNativeAdTestHelper.nativeAdFromFile("PrebidNativeAdTest/Full.json");

        assertNotNull(nativeAd);

        assertEquals("OpenX (Title)", nativeAd.getTitle());
        assertEquals("https://www.saashub.com/images/app/service_logos/5/1df363c9a850/large.png?1525414023", nativeAd.getIconUrl());
        assertEquals("https://ssl-i.cdn.openx.com/mobile/demo-creatives/mobile-demo-banner-640x100.png", nativeAd.getImageUrl());
        assertEquals("Click here to visit our site!", nativeAd.getCallToAction());
        assertEquals("Learn all about this awesome story of someone using out OpenX SDK.", nativeAd.getDescription());
        assertEquals("OpenX (Brand)", nativeAd.getSponsoredBy());
        assertEquals("https://www.openx.com/", nativeAd.getClickUrl());

        ArrayList<NativeData> dataList = nativeAd.getDataList();
        assertEquals(5, dataList.size());
        assertThat(dataList, hasItem(new NativeData(NativeData.Type.SPONSORED_BY, "OpenX (Brand)")));
        assertThat(dataList, hasItem(new NativeData(NativeData.Type.DESCRIPTION, "Learn all about this awesome story of someone using out OpenX SDK.")));
        assertThat(dataList, hasItem(new NativeData(NativeData.Type.CALL_TO_ACTION, "Click here to visit our site!")));
        assertThat(dataList, hasItem(new NativeData(500, "Sample value")));
        assertThat(dataList, hasItem(new NativeData(0, "Sample value 2")));

        ArrayList<NativeTitle> titlesList = nativeAd.getTitles();
        assertEquals(1, titlesList.size());
        assertThat(titlesList, hasItem(new NativeTitle("OpenX (Title)")));

        ArrayList<NativeImage> imagesList = nativeAd.getImages();
        assertEquals(4, imagesList.size());
        assertThat(imagesList, hasItem(new NativeImage(NativeImage.Type.ICON, "https://www.saashub.com/images/app/service_logos/5/1df363c9a850/large.png?1525414023")));
        assertThat(imagesList, hasItem(new NativeImage(NativeImage.Type.MAIN_IMAGE, "https://ssl-i.cdn.openx.com/mobile/demo-creatives/mobile-demo-banner-640x100.png")));
        assertThat(imagesList, hasItem(new NativeImage(500, "https://test.com/test.png")));
        assertThat(imagesList, hasItem(new NativeImage(0, "https://test2.com/test.png")));

        for (NativeImage image : imagesList) {
            if (image.getType() == NativeImage.Type.CUSTOM) {
                if (image.getUrl().equals("https://test.com/test.png")) {
                    assertEquals(500, image.getTypeNumber());
                } else if (image.getUrl().equals("https://test2.com/test.png")) {
                    assertEquals(0, image.getTypeNumber());
                }
            }
        }
    }

    @Test
    public void nativeAdWithWrapperParser() {
        PrebidNativeAd nativeAd = PrebidNativeAdTestHelper.nativeAdFromFile("PrebidNativeAdTest/FullWithNativeWrapper.json");

        assertNotNull(nativeAd);

        assertEquals("OpenX (Title)", nativeAd.getTitle());
        assertEquals("https://www.saashub.com/images/app/service_logos/5/1df363c9a850/large.png?1525414023", nativeAd.getIconUrl());
        assertEquals("https://ssl-i.cdn.openx.com/mobile/demo-creatives/mobile-demo-banner-640x100.png", nativeAd.getImageUrl());
        assertEquals("Click here to visit our site!", nativeAd.getCallToAction());
        assertEquals("Learn all about this awesome story of someone using out OpenX SDK.", nativeAd.getDescription());
        assertEquals("OpenX (Brand)", nativeAd.getSponsoredBy());
        assertEquals("https://www.openx.com/", nativeAd.getClickUrl());

        ArrayList<NativeData> dataList = nativeAd.getDataList();
        assertEquals(5, dataList.size());
        assertThat(dataList, hasItem(new NativeData(NativeData.Type.SPONSORED_BY, "OpenX (Brand)")));
        assertThat(dataList, hasItem(new NativeData(NativeData.Type.DESCRIPTION, "Learn all about this awesome story of someone using out OpenX SDK.")));
        assertThat(dataList, hasItem(new NativeData(NativeData.Type.CALL_TO_ACTION, "Click here to visit our site!")));
        assertThat(dataList, hasItem(new NativeData(500, "Sample value")));
        assertThat(dataList, hasItem(new NativeData(0, "Sample value 2")));

        ArrayList<NativeTitle> titlesList = nativeAd.getTitles();
        assertEquals(1, titlesList.size());
        assertThat(titlesList, hasItem(new NativeTitle("OpenX (Title)")));

        ArrayList<NativeImage> imagesList = nativeAd.getImages();
        assertEquals(4, imagesList.size());
        assertThat(imagesList, hasItem(new NativeImage(NativeImage.Type.ICON, "https://www.saashub.com/images/app/service_logos/5/1df363c9a850/large.png?1525414023")));
        assertThat(imagesList, hasItem(new NativeImage(NativeImage.Type.MAIN_IMAGE, "https://ssl-i.cdn.openx.com/mobile/demo-creatives/mobile-demo-banner-640x100.png")));
        assertThat(imagesList, hasItem(new NativeImage(500, "https://test.com/test.png")));
        assertThat(imagesList, hasItem(new NativeImage(0, "https://test2.com/test.png")));

        for (NativeImage image : imagesList) {
            if (image.getType() == NativeImage.Type.CUSTOM) {
                if (image.getUrl().equals("https://test.com/test.png")) {
                    assertEquals(500, image.getTypeNumber());
                } else if (image.getUrl().equals("https://test2.com/test.png")) {
                    assertEquals(0, image.getTypeNumber());
                }
            }
        }
    }

    @Test
    public void cacheManagerSaveWithExpireInterval_InvalidatesCache() {
        String cacheId = CacheManager.save("content", 1L);

        assertTrue(CacheManager.isValid(cacheId));

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertFalse(CacheManager.isValid(cacheId));
    }

    @Test
    public void cacheExpirationForNativeAdWithoutRegisteredView_NotifiesListener() {
        String resource = ResourceUtils.convertResourceToString("PrebidNativeAdTest/Full.json");
        String cacheId = CacheManager.save(resource, 1L);
        PrebidNativeAd nativeAd = PrebidNativeAd.create(cacheId);
        AtomicBoolean expired = new AtomicBoolean(false);

        nativeAd.registerPrebidNativeAdEventListener(new PrebidNativeAdEventListener() {
            @Override
            public void onAdClicked() {
            }

            @Override
            public void onAdImpression() {
            }

            @Override
            public void onAdExpired() {
                expired.set(true);
            }
        });

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertTrue(expired.get());
    }

    @Test
    public void cacheExpirationForNativeAdWithRegisteredView_DoesNotNotifyListener() {
        String resource = ResourceUtils.convertResourceToString("PrebidNativeAdTest/Full.json");
        String cacheId = CacheManager.save(resource, 1L);
        PrebidNativeAd nativeAd = PrebidNativeAd.create(cacheId);
        AtomicBoolean expired = new AtomicBoolean(false);
        PrebidNativeAdEventListener listener = new PrebidNativeAdEventListener() {
            @Override
            public void onAdClicked() {
            }

            @Override
            public void onAdImpression() {
            }

            @Override
            public void onAdExpired() {
                expired.set(true);
            }
        };
        View view = PrebidNativeAdTestHelper.createViewMock();
        ArrayList<View> clickableViews = new ArrayList<>();
        clickableViews.add(view);

        nativeAd.registerView(view, clickableViews, listener);

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertFalse(expired.get());
    }

    @Test
    public void cacheExpirationForNativeAd_RegisterViewAfterExpiryFails() {
        String resource = ResourceUtils.convertResourceToString("PrebidNativeAdTest/Full.json");
        String cacheId = CacheManager.save(resource, 1L);
        PrebidNativeAd nativeAd = PrebidNativeAd.create(cacheId);
        AtomicBoolean expired = new AtomicBoolean(false);

        nativeAd.registerPrebidNativeAdEventListener(new PrebidNativeAdTestHelper.TestNativeAdEventListener(expired::set));

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        View view = PrebidNativeAdTestHelper.createViewMock();
        ArrayList<View> clickableViews = new ArrayList<>();
        clickableViews.add(view);
        assertTrue(expired.get());
        assertFalse(nativeAd.registerView(view, clickableViews, mock(PrebidNativeAdEventListener.class)));
    }

    @Test
    public void cacheExpirationForNativeAd_DelegateCalledExactlyOnce() {
        String resource = ResourceUtils.convertResourceToString("PrebidNativeAdTest/Full.json");
        String cacheId = CacheManager.save(resource, 1L);
        PrebidNativeAd nativeAd = PrebidNativeAd.create(cacheId);
        AtomicInteger expireCallCount = new AtomicInteger(0);

        nativeAd.registerPrebidNativeAdEventListener(new PrebidNativeAdTestHelper.TestNativeAdEventListener(expired -> expireCallCount.incrementAndGet()));

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS);

        assertEquals(1, expireCallCount.get());
    }

    @Test
    public void cacheExpirationForNativeAdWithNullListener_DoesNotCrashAndPreventsRegistration() {
        String resource = ResourceUtils.convertResourceToString("PrebidNativeAdTest/Full.json");
        String cacheId = CacheManager.save(resource, 1L);
        PrebidNativeAd nativeAd = PrebidNativeAd.create(cacheId);

        nativeAd.registerPrebidNativeAdEventListener(null);

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);

        assertTrue(PrebidNativeAdTestHelper.isExpired(nativeAd));

        View view = PrebidNativeAdTestHelper.createViewMock();
        ArrayList<View> clickableViews = new ArrayList<>();
        clickableViews.add(view);
        assertFalse(nativeAd.registerView(view, clickableViews, null));
    }

    @Test
    @Config(sdk = 34)
    public void registerView_offMainThread_setsTheClickListenersOnMainThread() throws Exception {
        PrebidNativeAdEventListener listener = mock(PrebidNativeAdEventListener.class);
        View container = addLaidOutView();
        View button = addLaidOutView();

        assertTrue(registerOffMainThread(createAdWithClickUrl(), container, Collections.singletonList(button), listener));

        // The main thread hasn't got to it yet.
        assertFalse(container.hasOnClickListeners());
        assertFalse(button.hasOnClickListeners());

        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue(container.performClick());
        verify(listener, times(1)).onAdClicked();
        assertTrue(button.performClick());
        verify(listener, times(2)).onAdClicked();
    }

    @Test
    @Config(sdk = 34)
    public void registerView_offMainThread_usesTheClickableViewsOfTheCall() throws Exception {
        PrebidNativeAdEventListener listener = mock(PrebidNativeAdEventListener.class);
        View button = addLaidOutView();
        View addedLater = addLaidOutView();
        List<View> clickableViews = new ArrayList<>(Arrays.asList(null, button));

        assertTrue(registerOffMainThread(createAdWithClickUrl(), addLaidOutView(), clickableViews, listener));
        clickableViews.clear();
        clickableViews.add(addedLater);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse(addedLater.hasOnClickListeners());
        assertTrue(button.performClick());
        verify(listener).onAdClicked();
    }

    @Test
    @Config(sdk = 34)
    public void registerView_offMainThread_clicksGoToTheNextAdRegisteredOnMainThread() throws Exception {
        assertClicksGoToTheNextAd(true);
    }

    @Test
    @Config(sdk = 34)
    public void registerView_offMainThread_clicksGoToTheNextAdRegisteredOffMainThread() throws Exception {
        assertClicksGoToTheNextAd(false);
    }

    private void assertClicksGoToTheNextAd(boolean nextAdOnMainThread) throws Exception {
        PrebidNativeAdEventListener firstListener = mock(PrebidNativeAdEventListener.class);
        PrebidNativeAdEventListener nextListener = mock(PrebidNativeAdEventListener.class);
        View container = addLaidOutView();
        View button = addLaidOutView();
        List<View> clickableViews = Collections.singletonList(button);

        registerOffMainThread(createAdWithClickUrl(), container, clickableViews, firstListener);
        PrebidNativeAd nextAd = createAdWithClickUrl();
        if (nextAdOnMainThread) {
            nextAd.registerView(container, clickableViews, nextListener);
        } else {
            registerOffMainThread(nextAd, container, clickableViews, nextListener);
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        container.performClick();
        button.performClick();
        verify(nextListener, times(2)).onAdClicked();
        verify(firstListener, never()).onAdClicked();
    }

    @Test
    @Config(sdk = 34)
    public void registerView_onMainThread_setsTheClickListenersBeforeItReturns() throws Exception {
        PrebidNativeAdEventListener listener = mock(PrebidNativeAdEventListener.class);
        View container = addLaidOutView();
        View button = addLaidOutView();

        assertTrue(createAdWithClickUrl().registerView(container, Arrays.asList(null, button), listener));

        assertTrue(container.performClick());
        assertTrue(button.performClick());
        verify(listener, times(2)).onAdClicked();
    }

    private PrebidNativeAd createAdWithClickUrl() throws Exception {
        JSONObject adm = new JSONObject()
                .put("assets", new JSONArray())
                .put("link", new JSONObject().put("url", "https://example.test/landing"));
        String bid = new JSONObject().put("adm", adm.toString()).toString();
        PrebidNativeAd ad = PrebidNativeAd.create(CacheManager.save(bid));
        adsWithClickUrl.add(ad);
        return ad;
    }

    /**
     * A view that Android lets only the main thread make clickable: it is attached and laid out, and the app has
     * target SDK 26 or newer. The test manifest has an older one, so this sets what Android derives from it.
     */
    private View addLaidOutView() {
        if (root == null) {
            Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
            root = new FrameLayout(activity);
            activity.setContentView(root);
            previousThreadCheckSetting = Reflection.getStaticFieldOf(View.class, THREAD_CHECK_SETTING);
            Reflection.setStaticVariableTo(View.class, THREAD_CHECK_SETTING, false);
        }
        View view = new View(root.getContext());
        root.addView(view, new FrameLayout.LayoutParams(100, 50));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(view.isAttachedToWindow());
        assertTrue(view.isLaidOut());
        assertFalse(view.isClickable());
        return view;
    }

    /**
     * Throws what registerView() throws, and leaves the work that it posts to the main thread in its queue.
     */
    private static boolean registerOffMainThread(
            PrebidNativeAd ad, View container, List<View> clickableViews, PrebidNativeAdEventListener listener
    ) throws Exception {
        FutureTask<Boolean> registration = new FutureTask<>(() -> ad.registerView(container, clickableViews, listener));
        new Thread(registration).start();
        return registration.get(10, TimeUnit.SECONDS);
    }

}
