package org.prebid.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.widget.FrameLayout;

import com.iab.omid.library.prebidorg.Omid;
import com.iab.omid.library.prebidorg.adsession.AdSession;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.prebid.mobile.reflection.Reflection;
import org.prebid.mobile.rendering.sdk.JSLibraryManager;
import org.prebid.mobile.testutils.RecordingLogger;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowWebView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs the real OM SDK. It passes every event to its service script in a WebView, so {@link RecordingWebView}
 * records what the verification scripts of the ad would be told.
 */
@RunWith(RobolectricTestRunner.class)
@Config(shadows = NativeOmSessionTest.RecordingWebView.class)
public class NativeOmSessionTest {

    private static final String SCRIPT_URL = "https://verification.example.com/omid.js";
    private static final String OTHER_SCRIPT_URL = "https://other.example.com/omid.js";
    private static final String SERVICE_SCRIPT = "/* OM SDK service script */";
    private static final Pattern OM_EVENT = Pattern.compile("omidBridge\\.(\\w+)\\(");
    private static final List<String> SESSION_EVENTS = Arrays.asList(
            "startSession", "publishLoadedEvent", "publishImpressionEvent", "finishSession", "error");
    private static final int CHECKS_FOR_IMPRESSION =
            (int) (Util.NATIVE_AD_VISIBLE_PERIOD_MILLIS / VisibilityDetector.VISIBILITY_THROTTLE_MILLIS);

    private final List<PrebidNativeAd> ads = new ArrayList<>();
    private final List<VisibilityDetector> detectors = new ArrayList<>();
    private RecordingLogger logger;
    private Object previousOmid;
    private Object previousLibraryManager;
    private JSLibraryManager libraryManager;
    private ActivityController<Activity> activityController;
    private FrameLayout root;

    @Before
    public void setUp() throws Exception {
        CacheManager.clear();
        RecordingWebView.SCRIPTS.clear();
        logger = new RecordingLogger(LogUtil.VERBOSE).install();

        // A fresh OM SDK for the test. The previous one is restored, so it doesn't stay active for other tests.
        previousOmid = Reflection.getStaticFieldOf(Omid.class, "INSTANCE");
        Constructor<?> constructor = previousOmid.getClass().getDeclaredConstructor();
        constructor.setAccessible(true);
        Reflection.setStaticVariableTo(Omid.class, "INSTANCE", constructor.newInstance());
        Omid.activate(RuntimeEnvironment.getApplication());

        previousLibraryManager = Reflection.getStaticFieldOf(JSLibraryManager.class, "sInstance");
        libraryManager = mock(JSLibraryManager.class);
        when(libraryManager.getOMSDKScript()).thenReturn(SERVICE_SCRIPT);
        Reflection.setStaticVariableTo(JSLibraryManager.class, "sInstance", libraryManager);

        activityController = Robolectric.buildActivity(Activity.class).setup();
        root = new FrameLayout(activityController.get());
        activityController.get().setContentView(root);
    }

    @After
    public void tearDown() {
        for (PrebidNativeAd ad : ads) {
            NativeOmSession session = Reflection.getFieldOf(ad, "omSession");
            if (session != null) {
                session.finish();
            }
        }
        // Stops their threads.
        for (VisibilityDetector detector : detectors) {
            detector.destroy();
        }
        Reflection.setStaticVariableTo(Omid.class, "INSTANCE", previousOmid);
        Reflection.setStaticVariableTo(JSLibraryManager.class, "sInstance", previousLibraryManager);
        logger.uninstall();
    }

    // region start

    @Test
    public void registerView_startsNativeDisplaySessionWithViewableImpression() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));

        assertTrue(register(ad, addView()));

        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());
        String configuration = scriptOf("init");
        assertTrue(configuration, configuration.contains("\"creativeType\":\"nativeDisplay\""));
        assertTrue(configuration, configuration.contains("\"impressionType\":\"viewable\""));
        assertTrue(configuration, configuration.contains("\"impressionOwner\":\"native\""));
        assertTrue(configuration, configuration.contains("\"mediaEventsOwner\":\"none\""));
        assertNoErrors();
    }

    @Test
    public void registerView_runsEveryUsableScript() throws Exception {
        PrebidNativeAd ad = createAd(
                omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"),
                omTracker("not a url", "broken.com-omid", "p=2"),
                omTracker(OTHER_SCRIPT_URL, null, null)
        );

        register(ad, addView());

        // OM SDK doesn't keep the order of the scripts.
        assertEquals(2, injectedScripts().size());
        assertTrue(injectedScripts().containsAll(Arrays.asList(SCRIPT_URL, OTHER_SCRIPT_URL)));
        String start = scriptOf("startSession");
        assertTrue(start, start.contains("\"vendorKey\":\"vendor.com-omid\""));
        assertTrue(start, start.contains("\"verificationParameters\":\"p=1\""));
        assertFalse(start, start.contains("broken.com-omid"));
    }

    @Test
    public void registerView_withoutVerificationScripts_startsNoSession() throws Exception {
        PrebidNativeAd withoutTrackers = createAd();
        PrebidNativeAd withOtherTrackers = createAd(
                new JSONObject().put("event", 1).put("method", 1).put("url", "https://t.example/imp"),
                new JSONObject().put("event", 1).put("method", 2).put("url", "https://t.example/trk.js"));

        assertTrue(register(withoutTrackers, addView()));
        assertTrue(register(withOtherTrackers, addView()));

        assertTrue(RecordingWebView.SCRIPTS.isEmpty());
        assertNoErrors();
    }

    @Test
    public void registerView_withOnlyUnusableScripts_startsNoSession() throws Exception {
        PrebidNativeAd ad = createAd(omTracker("not a url", "broken.com-omid", "p=1"));

        assertTrue(register(ad, addView()));
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);

        assertTrue(RecordingWebView.SCRIPTS.isEmpty());
    }

    @Test
    public void registerView_whenOmSdkIsNotActive_startsNoSessionAndLogsNoError() throws Exception {
        Reflection.setStaticVariableTo(Omid.class, "INSTANCE", newInactiveOmid());
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));

        assertTrue(register(ad, addView()));
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);

        assertTrue(RecordingWebView.SCRIPTS.isEmpty());
        assertNoErrors();
    }

    @Test
    public void registerView_whenServiceScriptIsNotLoaded_loadsItAndStartsNoSession() throws Exception {
        when(libraryManager.getOMSDKScript()).thenReturn("");
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));

        assertTrue(register(ad, addView()));

        verify(libraryManager).checkIfScriptsDownloadedAndStartDownloadingIfNot();
        assertTrue(RecordingWebView.SCRIPTS.isEmpty());
        assertNoErrors();
    }

    @Test
    public void registerView_whenOmSdkThrows_registersTheAd() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();

        try (MockedStatic<AdSession> adSession = mockStatic(AdSession.class)) {
            // new WebView() throws an AndroidRuntimeException on a device without a WebView package.
            adSession.when(() -> AdSession.createAdSession(any(), any())).thenThrow(new RuntimeException("no WebView"));

            assertTrue(register(ad, view));
        }
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);

        assertTrue(view.hasOnClickListeners());
        assertTrue(sessionEvents().isEmpty());
    }

    @Test
    public void registerView_offMainThread_startsTheSessionOnMainThread() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();

        Thread thread = new Thread(() -> register(ad, view));
        thread.start();
        thread.join();
        assertTrue(RecordingWebView.SCRIPTS.isEmpty());
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());
    }

    // endregion

    // region impression

    @Test
    public void impression_isSentOnceWhenVisibleForOneSecond() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        register(ad, addView());

        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION - 1);
        assertEquals(0, countEvents("publishImpressionEvent"));

        runVisibilityChecks(ad, 1);
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "publishImpressionEvent"), sessionEvents());

        runVisibilityChecks(ad, 3 * CHECKS_FOR_IMPRESSION);
        assertEquals(1, countEvents("publishImpressionEvent"));
        assertNoErrors();
    }

    @Test
    public void impression_needsOneSecondWithoutABreak() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();
        register(ad, view);

        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION - 1);
        view.setVisibility(View.INVISIBLE);
        runVisibilityChecks(ad, 1);
        view.setVisibility(View.VISIBLE);
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION - 1);
        assertEquals(0, countEvents("publishImpressionEvent"));

        runVisibilityChecks(ad, 1);
        assertEquals(1, countEvents("publishImpressionEvent"));
    }

    @Test
    public void impression_doesNotCountTheTimeItTakesToCreateTheSession() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();

        // OM SDK creates a WebView here, and the first WebView of a process can block the main thread for long.
        try (MockedStatic<AdSession> ignored = mockStatic(AdSession.class, invocation -> {
            if (invocation.getMethod().getName().equals("createAdSession")) {
                Thread.sleep(Util.NATIVE_AD_VISIBLE_PERIOD_MILLIS + 100);
            }
            return invocation.callRealMethod();
        })) {
            assertTrue(register(ad, view));
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());
    }

    // endregion

    // region end

    @Test
    public void session_endsWhenTheActivityIsDestroyed() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        register(ad, addView());
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);

        activityController.get().finish();
        activityController.pause().stop().destroy();
        // ActivityThread removes the window after onDestroy(). Robolectric doesn't.
        root.removeAllViews();

        assertEquals(
                Arrays.asList("startSession", "publishLoadedEvent", "publishImpressionEvent", "finishSession"),
                sessionEvents());
        assertNoErrors();
    }

    @Test
    public void session_continuesWhenTheViewIsDetachedAndAttachedAgain() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();
        register(ad, view);

        root.removeView(view);
        assertEquals(0, countEvents("finishSession"));

        root.addView(view);
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "publishImpressionEvent"), sessionEvents());
    }

    @Test
    public void session_endsWhenTheViewIsGarbageCollected() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        register(ad, addView());

        clearViewReferences(ad);
        runVisibilityChecks(ad, 1);

        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "finishSession"), sessionEvents());
        assertNoErrors();
    }

    @Test
    public void session_doesNotKeepTheViewInMemory() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        WeakReference<View> view = registerAndRemoveView(ad);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (view.get() != null && System.nanoTime() < deadline) {
            System.gc();
            Thread.sleep(50);
        }
        assertNull("The view is still in memory", view.get());

        runVisibilityChecks(ad, 1);
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "finishSession"), sessionEvents());
    }

    private WeakReference<View> registerAndRemoveView(PrebidNativeAd ad) {
        View view = new FrameLayout(activityController.get());
        root.addView(view);
        ad.registerView(view, Collections.singletonList(view), new PrebidNativeAdTestHelper.TestNativeAdEventListener(expired -> {}));
        detectors.add(Reflection.getFieldOf(ad, "visibilityDetector"));
        root.removeView(view);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return new WeakReference<>(view);
    }

    @Test
    public void session_endsWhenTheAdExpires() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        register(ad, addView());

        clearViewReferences(ad);
        new PrebidNativeAd.CacheExpireListenerImpl(ad).onCacheExpired();

        assertEquals(1, countEvents("finishSession"));
    }

    @Test
    public void session_endsWhenTheViewShowsAnotherAd() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        PrebidNativeAd nextAd = createAd(omTracker(OTHER_SCRIPT_URL, "other.com-omid", "p=2"));
        View view = addView();
        register(ad, view);

        register(nextAd, view);
        assertEquals(
                Arrays.asList("startSession", "publishLoadedEvent", "finishSession", "startSession", "publishLoadedEvent"),
                sessionEvents());

        runVisibilityChecks(nextAd, CHECKS_FOR_IMPRESSION);
        assertEquals(1, countEvents("publishImpressionEvent"));
        assertEquals(1, countEvents("finishSession"));
    }

    @Test
    public void session_endsWhenTheViewShowsAnotherAdWithoutVerificationScripts() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();
        register(ad, view);

        register(createAd(), view);

        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "finishSession"), sessionEvents());
    }

    // endregion

    // region registered again

    @Test
    public void registeredAgain_withTheSameView_keepsTheSession() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();
        register(ad, view);
        VisibilityDetector firstDetector = Reflection.getFieldOf(ad, "visibilityDetector");

        register(ad, view);
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);
        runVisibilityChecks(firstDetector, CHECKS_FOR_IMPRESSION);

        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "publishImpressionEvent"), sessionEvents());
    }

    @Test
    public void registeredAgain_withAnotherView_movesTheSession() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View firstView = addView();
        register(ad, firstView);
        VisibilityDetector firstDetector = Reflection.getFieldOf(ad, "visibilityDetector");

        register(ad, addView());
        runVisibilityChecks(firstDetector, CHECKS_FOR_IMPRESSION);
        assertEquals(0, countEvents("publishImpressionEvent"));

        // The first view shows another ad now, which must not end the session: it measures the second view.
        register(createAd(), firstView);
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);

        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "publishImpressionEvent"), sessionEvents());
    }

    @Test
    public void registeredAgain_afterTheSessionWithAnImpressionEnded_startsNoSession() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();
        register(ad, view);
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);
        register(createAd(), view);

        assertTrue(register(ad, addView()));
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);

        assertEquals(1, countEvents("startSession"));
        assertEquals(1, countEvents("publishImpressionEvent"));
    }

    @Test
    public void registeredAgain_afterTheSessionWithoutAnImpressionEnded_startsNewSession() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();
        register(ad, view);
        register(createAd(), view);

        register(ad, addView());
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);

        assertEquals(
                Arrays.asList("startSession", "publishLoadedEvent", "finishSession",
                              "startSession", "publishLoadedEvent", "publishImpressionEvent"),
                sessionEvents());
    }

    // endregion

    private static JSONObject omTracker(String url, String vendorKey, String parameters) throws Exception {
        JSONObject ext = new JSONObject().putOpt("vendorKey", vendorKey).putOpt("verification_parameters", parameters);
        return new JSONObject().put("event", 555).put("method", 2).put("url", url).put("ext", ext);
    }

    private PrebidNativeAd createAd(JSONObject... eventTrackers) throws Exception {
        JSONObject adm = new JSONObject()
                .put("assets", new JSONArray())
                .put("eventtrackers", new JSONArray(Arrays.asList(eventTrackers)));
        String bid = new JSONObject().put("adm", adm.toString()).toString();
        PrebidNativeAd ad = PrebidNativeAd.create(CacheManager.save(bid));
        ads.add(ad);
        return ad;
    }

    private View addView() {
        View view = new FrameLayout(activityController.get());
        root.addView(view, new FrameLayout.LayoutParams(100, 50));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return view;
    }

    private boolean register(PrebidNativeAd ad, View view) {
        boolean registered = ad.registerView(
                view, Collections.singletonList(view), mock(PrebidNativeAdEventListener.class));
        detectors.add(Reflection.getFieldOf(ad, "visibilityDetector"));
        return registered;
    }

    /**
     * Runs the checks that {@link VisibilityDetector} posts every 250 ms.
     */
    private static void runVisibilityChecks(PrebidNativeAd ad, int count) {
        runVisibilityChecks((VisibilityDetector) Reflection.getFieldOf(ad, "visibilityDetector"), count);
    }

    private static void runVisibilityChecks(VisibilityDetector detector, int count) {
        Runnable check = Reflection.getFieldOf(detector, "visibilityCheck");
        for (int i = 0; i < count; i++) {
            check.run();
        }
    }

    /**
     * What the garbage collector does to the references to a view.
     */
    private static void clearViewReferences(PrebidNativeAd ad) {
        NativeOmSession session = Reflection.getFieldOf(ad, "omSession");
        VisibilityDetector detector = Reflection.getFieldOf(ad, "visibilityDetector");
        for (WeakReference<View> reference : Arrays.<WeakReference<View>>asList(
                Reflection.getFieldOf(ad, "registeredView"),
                Reflection.getFieldOf(session, "viewReference"),
                Reflection.getFieldOf(detector, "viewReference"))) {
            reference.clear();
        }
    }

    private static Object newInactiveOmid() throws Exception {
        Object omid = Reflection.getStaticFieldOf(Omid.class, "INSTANCE");
        Constructor<?> constructor = omid.getClass().getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static List<String> sessionEvents() {
        List<String> events = new ArrayList<>();
        for (String script : RecordingWebView.SCRIPTS) {
            Matcher matcher = OM_EVENT.matcher(script);
            if (matcher.find() && SESSION_EVENTS.contains(matcher.group(1))) {
                events.add(matcher.group(1));
            }
        }
        return events;
    }

    private static int countEvents(String event) {
        return Collections.frequency(sessionEvents(), event);
    }

    private static String scriptOf(String event) {
        for (String script : RecordingWebView.SCRIPTS) {
            if (script.contains("omidBridge." + event + "(")) {
                return script;
            }
        }
        throw new AssertionError("No " + event + " in " + RecordingWebView.SCRIPTS);
    }

    private static List<String> injectedScripts() {
        List<String> urls = new ArrayList<>();
        Pattern source = Pattern.compile("setAttribute\\(\"src\",\"([^\"]+)\"\\)");
        for (String script : RecordingWebView.SCRIPTS) {
            Matcher matcher = source.matcher(script);
            if (matcher.find()) {
                urls.add(matcher.group(1));
            }
        }
        return urls;
    }

    private void assertNoErrors() {
        assertEquals(new ArrayList<String>(), logger.getMessages(LogUtil.ERROR));
    }

    /**
     * Records the JavaScript that OM SDK runs in its WebView.
     */
    @Implements(WebView.class)
    public static class RecordingWebView extends ShadowWebView {

        static final List<String> SCRIPTS = Collections.synchronizedList(new ArrayList<>());

        @Implementation
        @Override
        protected void loadUrl(String url) {
            SCRIPTS.add(url);
        }

        @Implementation
        @Override
        protected void evaluateJavascript(String script, ValueCallback<String> callback) {
            SCRIPTS.add(script);
        }

    }

}
