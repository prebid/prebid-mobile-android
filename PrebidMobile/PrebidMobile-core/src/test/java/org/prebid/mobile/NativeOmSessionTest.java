package org.prebid.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.widget.FrameLayout;

import com.iab.omid.library.prebidorg.Omid;
import com.iab.omid.library.prebidorg.adsession.AdEvents;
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
import org.prebid.mobile.rendering.session.manager.OmAdSessionManager;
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
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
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
        // A test that failed may leave registrations in the queue, and the queue is static.
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        for (PrebidNativeAd ad : ads) {
            NativeOmSession session = Reflection.getFieldOf(ad, "omSession");
            if (session != null) {
                session.finish();
            }
            detectors.add(Reflection.getFieldOf(ad, "visibilityDetector"));
        }
        // Stops their checks.
        for (VisibilityDetector detector : detectors) {
            if (detector != null) {
                detector.destroy();
            }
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
    public void registerView_unusableTrackersDontBreakTheOthers() throws Exception {
        PrebidNativeAd ad = createAd(
                omTracker("https://quote.example/a\"b.js", "quote.com-omid", "p=1"),
                omTracker("https://backslash.example/a\\", "backslash.com-omid", "p=1"),
                omTracker("https://escaped-quote.example/a%22b.js", "escaped.com-omid", "p=1"),
                omTracker("https://parameters.example/omid.js", "parameters.com-omid", "{%22p%22:1}"),
                omTracker("https://vendor.example/omid.js", "vendor%5C", "p=1"),
                omTracker("file:///sdcard/omid.js", "file.com-omid", "p=1"),
                omTracker(SCRIPT_URL, "vendor.com-omid", "{\"p\":\"50% \\ \"}")
        );

        assertTrue(register(ad, addView()));

        assertEquals(Collections.singletonList(SCRIPT_URL), injectedScripts());
        JSONObject parameters = startSessionArguments().getJSONObject(2);
        assertEquals("{\"p\":\"50% \\ \"}", parameters.getString("vendor.com-omid"));
        assertEquals(1, parameters.length());
    }

    @Test
    public void registerView_withoutAVendor_runsTheScriptWithoutItsParameters() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, null, "%7B%22a%22%3A1%7D"));

        assertTrue(register(ad, addView()));

        assertEquals(Collections.singletonList(SCRIPT_URL), injectedScripts());
        assertEquals(0, startSessionArguments().getJSONObject(2).length());
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());
    }

    @Test
    public void registerView_withABlankVendorOrBlankParameters_runsTheScriptWithoutBoth() throws Exception {
        PrebidNativeAd ad = createAd(
                omTracker(SCRIPT_URL, "\u00A0", "%7B%22a%22%3A1%7D"),
                omTracker(OTHER_SCRIPT_URL, "vendor.com-omid", "\u200B\u00A0 "));

        assertTrue(register(ad, addView()));

        assertEquals(2, injectedScripts().size());
        assertTrue(injectedScripts().containsAll(Arrays.asList(SCRIPT_URL, OTHER_SCRIPT_URL)));
        assertEquals(0, startSessionArguments().getJSONObject(2).length());
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());
    }

    @Test
    public void registerView_withControlAndBlankCharactersInText_sendsThemUnchanged() throws Exception {
        PrebidNativeAd ad = createAd(
                omTracker(SCRIPT_URL, "\u001C", "\u0000\u001F"),
                omTracker(OTHER_SCRIPT_URL, "vendor\u00A0key", "\u00A0p=1\u2028"));

        assertTrue(register(ad, addView()));

        assertEquals(2, injectedScripts().size());
        assertTrue(injectedScripts().containsAll(Arrays.asList(SCRIPT_URL, OTHER_SCRIPT_URL)));
        JSONObject parameters = startSessionArguments().getJSONObject(2);
        assertEquals("\u0000\u001F", parameters.getString("\u001C"));
        assertEquals("\u00A0p=1\u2028", parameters.getString("vendor\u00A0key"));
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());
    }

    @Test
    public void registerView_withFractionalEventOrMethod_runsNoScript() throws Exception {
        PrebidNativeAd ad = createAd(
                omTracker(SCRIPT_URL, "vendor.com-omid", "p=1").put("event", 555.5).put("method", 2.9),
                omTracker(OTHER_SCRIPT_URL, "other.com-omid", "p=2").put("method", 2.9));

        assertTrue(register(ad, addView()));

        assertTrue(RecordingWebView.SCRIPTS.isEmpty());
    }

    @Test
    public void registerView_logsNoPrivateValuesOfTheScripts() throws Exception {
        PrebidNativeAd ad = createAdWithPrice("7.31",
                omTracker("https://user:password@one.example/${AUCTION_PRICE}/omid.js?token=1#secret", "one.com-omid", "secret=1"),
                omTracker("https://user:password@two.example/a%22/${AUCTION_PRICE}.js?token=1#secret", "two.com-omid", "secret=1"),
                omTracker("https://user:password@three.example/omid.js?token=1#secret", "three.com-omid", "secret=1")
                        .put("event", "555"));

        register(ad, addView());

        assertEquals(1, injectedScripts().size());
        StringBuilder log = new StringBuilder();
        for (int priority = LogUtil.VERBOSE; priority <= LogUtil.ASSERT; priority++) {
            log.append(logger.getMessages(priority)).append('\n');
        }
        for (String logged : Arrays.asList("one.example", "two.example", "three.example")) {
            assertTrue(log.toString(), log.toString().contains(logged));
        }
        for (String secret : Arrays.asList("user", "password", "token", "secret", "7.31")) {
            assertFalse(log.toString(), log.toString().contains(secret));
        }
    }

    @Test
    public void createAd_logsAnUnusableTrackerWithoutItsPrivateValues() throws Exception {
        createAd(omTracker("https://user:password@broken.example/a b.js?token=1#2", "broken.com-omid", "secret=1"));

        List<String> warnings = logger.getMessages(LogUtil.WARN);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).endsWith("broken.com-omid, https://broken.example/a b.js"));
    }

    @Test
    public void registerView_vendorOrParametersThatAreNotStrings_runsTheScriptWithoutBoth() throws Exception {
        JSONObject booleanParameters = omTracker(SCRIPT_URL, "vendor.com-omid", null);
        booleanParameters.getJSONObject("ext").put("verification_parameters", true);
        JSONObject arrayVendor = omTracker(OTHER_SCRIPT_URL, null, "p=1");
        arrayVendor.getJSONObject("ext").put("vendorKey", new JSONArray().put("vendor.com-omid"));

        register(createAd(booleanParameters, arrayVendor), addView());

        assertEquals(2, injectedScripts().size());
        String start = scriptOf("startSession");
        assertFalse(start, start.contains("vendorKey"));
        assertFalse(start, start.contains("verificationParameters"));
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
    public void registerView_whenOmSdkIsNotActive_startsNoSession() throws Exception {
        Reflection.setStaticVariableTo(Omid.class, "INSTANCE", newInactiveOmid());
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));

        assertTrue(register(ad, addView()));
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);

        assertTrue(RecordingWebView.SCRIPTS.isEmpty());
        assertEquals(1, logger.getMessages(LogUtil.ERROR).size());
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
    public void registerView_whenOmSdkRejectsTheEvents_endsTheCreatedSession() throws Exception {
        assertCreatedSessionEndsWhenEventsFail(new IllegalArgumentException("rejected"));
    }

    @Test
    public void registerView_whenOmSdkThrowsForTheEvents_endsTheCreatedSession() throws Exception {
        assertCreatedSessionEndsWhenEventsFail(new IllegalStateException("unexpected"));
    }

    private void assertCreatedSessionEndsWhenEventsFail(RuntimeException failure) throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();

        try (MockedStatic<AdEvents> adEvents = mockStatic(AdEvents.class)) {
            adEvents.when(() -> AdEvents.createAdEvents(any())).thenThrow(failure);

            assertTrue(register(ad, view));
        }

        assertTrue(view.hasOnClickListeners());
        assertEquals(Collections.singletonList("finishSession"), sessionEvents());
        assertNull(sessionManagerOf(ad));
    }

    // endregion

    // region off the main thread

    @Test
    public void registerView_offMainThread_startsTheSessionOnMainThread() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));

        registerOffMainThread(ad, addView());
        assertTrue(RecordingWebView.SCRIPTS.isEmpty());
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());
    }

    @Test
    public void registerView_offMainThread_doesNotTakeTheViewFromTheNextAd() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        PrebidNativeAd nextAd = createAd(omTracker(OTHER_SCRIPT_URL, "other.com-omid", "p=2"));
        View view = addView();

        registerOffMainThread(ad, view);
        register(nextAd, view);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        // As on the main thread: the session of the first ad ends when the view shows the next one.
        assertEquals(
                Arrays.asList("startSession", "publishLoadedEvent", "finishSession", "startSession", "publishLoadedEvent"),
                sessionEvents());
        assertNull(sessionManagerOf(ad));
        assertSame(view, viewMeasuredByOmSdk(nextAd));
    }

    @Test
    public void registerView_offMainThread_withoutVerificationScripts_keepsTheSessionOfTheNextAd() throws Exception {
        PrebidNativeAd nextAd = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();

        registerOffMainThread(createAd(), view);
        register(nextAd, view);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());
        assertSame(view, viewMeasuredByOmSdk(nextAd));
    }

    @Test
    public void registerView_offMainThread_endsTheSessionWhenTheNextAdHasNoVerificationScripts() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();

        registerOffMainThread(ad, view);
        register(createAd(), view);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "finishSession"), sessionEvents());
        assertNull(sessionManagerOf(ad));
    }

    @Test
    public void registerView_offMainThread_endsTheSessionThatTheAdHadInAnotherView() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        register(ad, addView());
        View view = addView();

        // As on the main thread: the ad moves to the view, and then the view shows another ad.
        registerOffMainThread(ad, view);
        register(createAd(), view);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "finishSession"), sessionEvents());
    }

    @Test
    public void registerView_offMainThread_doesNotMoveTheSessionBackFromTheNextView() throws Exception {
        PrebidNativeAd previousAd = createAd(omTracker(OTHER_SCRIPT_URL, "other.com-omid", "p=2"));
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();
        View nextView = addView();
        register(previousAd, view);

        registerOffMainThread(ad, view);
        register(ad, nextView);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertSame(nextView, viewMeasuredByOmSdk(ad));
        assertNull(sessionManagerOf(previousAd));
        assertEquals(2, countEvents("startSession"));
        assertEquals(1, countEvents("finishSession"));
    }

    @Test
    public void registerView_offMainThread_movesTheSessionBeforeTheFirstViewShowsTheNextAd() throws Exception {
        assertSessionMovesBeforeTheFirstViewShowsTheNextAd(true, false);
    }

    @Test
    public void registerView_offMainThread_movesTheSessionWithAnImpressionBeforeTheFirstViewShowsTheNextAd() throws Exception {
        assertSessionMovesBeforeTheFirstViewShowsTheNextAd(true, true);
    }

    @Test
    public void registerView_movesTheSessionBeforeTheFirstViewShowsTheNextAd() throws Exception {
        assertSessionMovesBeforeTheFirstViewShowsTheNextAd(false, false);
    }

    @Test
    public void registerView_movesTheSessionWithAnImpressionBeforeTheFirstViewShowsTheNextAd() throws Exception {
        assertSessionMovesBeforeTheFirstViewShowsTheNextAd(false, true);
    }

    private void assertSessionMovesBeforeTheFirstViewShowsTheNextAd(boolean moveOffMainThread, boolean afterImpression)
            throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        PrebidNativeAd nextAd = createAd(omTracker(OTHER_SCRIPT_URL, "other.com-omid", "p=2"));
        View firstView = addView();
        View secondView = addView();
        register(ad, firstView);
        if (afterImpression) {
            runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);
        }
        OmAdSessionManager session = sessionManagerOf(ad);

        if (moveOffMainThread) {
            registerOffMainThread(ad, secondView);
        } else {
            register(ad, secondView);
        }
        register(nextAd, firstView);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertSame(session, sessionManagerOf(ad));
        assertSame(secondView, viewMeasuredByOmSdk(ad));
        assertSame(firstView, viewMeasuredByOmSdk(nextAd));
        // One session for each ad.
        assertEquals(2, countEvents("startSession"));
        assertEquals(0, countEvents("finishSession"));

        runVisibilityChecks(ad, 2 * CHECKS_FOR_IMPRESSION);
        assertEquals(1, countEvents("publishImpressionEvent"));
        runVisibilityChecks(nextAd, CHECKS_FOR_IMPRESSION);
        assertEquals(2, countEvents("publishImpressionEvent"));

        // The moved session still ends together with its new view.
        register(createAd(), secondView);
        assertNull(sessionManagerOf(ad));
        assertEquals(1, countEvents("finishSession"));
        assertNoErrors();
    }

    @Test
    public void registerView_offMainThread_endsTheMovedSessionWhenItsNewViewShowsTheNextAd() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View firstView = addView();
        View secondView = addView();
        register(ad, firstView);

        registerOffMainThread(ad, secondView);
        register(createAd(), firstView);
        register(createAd(), secondView);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertNull(sessionManagerOf(ad));
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "finishSession"), sessionEvents());
    }

    @Test
    public void registerView_offMainThread_withTheSameView_endsTheSessionWhenTheViewShowsTheNextAd() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();
        register(ad, view);

        registerOffMainThread(ad, view);
        register(createAd(), view);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertNull(sessionManagerOf(ad));
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "finishSession"), sessionEvents());
    }

    @Test
    public void registerView_offMainThread_endsTheMovedSessionWhenItsNewViewIsGarbageCollected() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View firstView = addView();
        register(ad, firstView);

        // The queued work keeps the view until it runs, so the session always gets to the view.
        WeakReference<View> secondView = registerNewViewOffMainThread(ad);
        collectGarbage(() -> false, 500);
        assertNotNull(secondView.get());
        register(createAd(), firstView);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());

        assertTrue("The view is still in memory", collectGarbage(() -> secondView.get() == null, 10_000));
        runVisibilityChecks(ad, 1);
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "finishSession"), sessionEvents());
    }

    private WeakReference<View> registerNewViewOffMainThread(PrebidNativeAd ad) throws Exception {
        View view = new FrameLayout(activityController.get());
        Thread thread = new Thread(() -> ad.registerView(view, Collections.singletonList(view),
                new PrebidNativeAdTestHelper.TestNativeAdEventListener(expired -> {})));
        thread.start();
        thread.join();
        return new WeakReference<>(view);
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

    @Test
    public void impression_whenOmSdkThrows_doesNotBreakTheVisibilityChecks() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        register(ad, addView());
        AdEvents adEvents = mock(AdEvents.class);
        doThrow(new NullPointerException("OM SDK")).when(adEvents).impressionOccurred();
        Reflection.setVariableTo(sessionManagerOf(ad), "adEvents", adEvents);

        runVisibilityChecks(ad, 2 * CHECKS_FOR_IMPRESSION);

        verify(adEvents, times(1)).impressionOccurred();
    }

    @Test
    public void impression_isSentByTheScheduledChecks() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();
        view.setVisibility(View.INVISIBLE);
        register(ad, view);
        assertFalse(waitOnMainThread(() -> countEvents("publishImpressionEvent") > 0, 1500));

        view.setVisibility(View.VISIBLE);
        long start = System.nanoTime();
        assertTrue(waitOnMainThread(() -> countEvents("publishImpressionEvent") > 0, 10_000));

        // The first of the four checks may run right away, so the last one runs about 750 ms later.
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertTrue("Sent after " + elapsedMillis + " ms", elapsedMillis > 500);
    }

    @Test
    public void impression_offMainThread_isSentTogetherWithTheImageTracker() throws Exception {
        PrebidNativeAd ad = createAd(
                omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"),
                new JSONObject().put("event", 1).put("method", 1).put("url", "http://127.0.0.1:1/imp"));
        // Leaves time for a visibility check between the steps of a registration off the main thread.
        View view = new FrameLayout(new ContextWrapper(activityController.get()) {
            @Override
            public Context getApplicationContext() {
                if (Looper.myLooper() != Looper.getMainLooper()) {
                    sleep(100);
                }
                return super.getApplicationContext();
            }
        });
        root.addView(view, new FrameLayout.LayoutParams(100, 50));
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        registerOffMainThread(ad, view);

        assertTrue(waitOnMainThread(() -> isImageTrackerFired(ad) || countEvents("publishImpressionEvent") > 0, 10_000));
        assertTrue("The image tracker is late", isImageTrackerFired(ad));
        assertEquals("The OM impression is late", 1, countEvents("publishImpressionEvent"));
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

        assertTrue("The view is still in memory", collectGarbage(() -> view.get() == null, 10_000));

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

    @Test
    public void session_whenOmSdkCantFinishIt_doesNotBreakTheNextAd() throws Exception {
        PrebidNativeAd ad = createAd(omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"));
        View view = addView();
        register(ad, view);
        AdSession brokenSession = mock(AdSession.class);
        doThrow(new IllegalStateException("OM SDK")).when(brokenSession).finish();
        Reflection.setVariableTo(sessionManagerOf(ad), "adSession", brokenSession);

        PrebidNativeAd nextAd = createAd();
        assertTrue(register(nextAd, view));

        verify(brokenSession).finish();
        assertNotNull(Reflection.getFieldOf(nextAd, "visibilityDetector"));
        assertNull(sessionManagerOf(ad));
        // The ad can still be measured in another view.
        register(ad, addView());
        assertEquals(2, countEvents("startSession"));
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
        View secondView = addView();
        register(ad, firstView);
        assertSame(firstView, viewMeasuredByOmSdk(ad));
        VisibilityDetector firstDetector = Reflection.getFieldOf(ad, "visibilityDetector");

        register(ad, secondView);
        assertSame(secondView, viewMeasuredByOmSdk(ad));
        runVisibilityChecks(firstDetector, CHECKS_FOR_IMPRESSION);
        assertEquals(0, countEvents("publishImpressionEvent"));

        // The first view shows another ad now, which must not end the session: it measures the second view.
        register(createAd(), firstView);
        runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);

        assertSame(secondView, viewMeasuredByOmSdk(ad));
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

    // region registered by two threads at once

    @Test
    public void registeredByTwoThreads_lastOffMainThread_usesOnlyTheLastCall() throws Exception {
        assertOnlyTheLastCallIsUsed(false);
    }

    @Test
    public void registeredByTwoThreads_lastOnMainThread_usesOnlyTheLastCall() throws Exception {
        assertOnlyTheLastCallIsUsed(true);
    }

    private void assertOnlyTheLastCallIsUsed(boolean lastOnMainThread) throws Exception {
        PrebidNativeAd ad = createAdWithImageTracker();
        View otherView = addView();
        View view = addView();
        View button = addView();
        PrebidNativeAdEventListener otherListener = mock(PrebidNativeAdEventListener.class);
        PrebidNativeAdEventListener listener = mock(PrebidNativeAdEventListener.class);

        registerByTwoThreads(ad, lastOnMainThread, otherView, otherListener, view, listener, button);

        assertRegistered(ad, view, listener);
        view.performClick();
        button.performClick();
        verify(listener, times(2)).onAdClicked();
        trackerListenerOf(ad).onImpressionTrackerFired();
        verify(listener).onAdImpression();
        verify(otherListener, never()).onAdClicked();
        verify(otherListener, never()).onAdImpression();

        runVisibilityChecks(ad, 2 * CHECKS_FOR_IMPRESSION);
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "publishImpressionEvent"), sessionEvents());
        assertNoErrors();
    }

    @Test
    public void registeredByTwoThreads_bothOffMainThread_usesOnlyTheLastCall() throws Exception {
        PrebidNativeAd ad = createAdWithImageTracker();
        View otherView = addView();
        View view = addView();
        PrebidNativeAdEventListener listener = mock(PrebidNativeAdEventListener.class);

        assertTrue(registerOffMainThreadDuring(ad, view, view, listener, () -> {
            registerOffMainThread(ad, otherView);
            return null;
        }));
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertRegistered(ad, view, listener);
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());
    }

    @Test
    public void registeredByTwoThreads_lastWithoutAListener_notifiesNobody() throws Exception {
        for (boolean lastOnMainThread : new boolean[]{true, false}) {
            PrebidNativeAd ad = createAdWithImageTracker();
            View view = addView();
            View button = addView();
            PrebidNativeAdEventListener otherListener = mock(PrebidNativeAdEventListener.class);

            registerByTwoThreads(ad, lastOnMainThread, addView(), otherListener, view, null, button);

            assertRegistered(ad, view, null);
            view.performClick();
            button.performClick();
            trackerListenerOf(ad).onImpressionTrackerFired();
            verify(otherListener, never()).onAdClicked();
            verify(otherListener, never()).onAdImpression();
        }
    }

    @Test
    public void registeredByTwoThreads_movesTheSessionToTheViewOfTheLastCall() throws Exception {
        for (boolean lastOnMainThread : new boolean[]{true, false}) {
            RecordingWebView.SCRIPTS.clear();
            PrebidNativeAd ad = createAdWithImageTracker();
            register(ad, addView());
            runVisibilityChecks(ad, CHECKS_FOR_IMPRESSION);
            OmAdSessionManager session = sessionManagerOf(ad);
            View view = addView();
            PrebidNativeAdEventListener listener = mock(PrebidNativeAdEventListener.class);

            registerByTwoThreads(ad, lastOnMainThread, addView(), null, view, listener, view);

            assertSame(session, sessionManagerOf(ad));
            assertRegistered(ad, view, listener);
            runVisibilityChecks(ad, 2 * CHECKS_FOR_IMPRESSION);
            assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "publishImpressionEvent"), sessionEvents());
        }
    }

    @Test
    public void registeredByTwoThreads_lastOffMainThread_expiresOnlyWithTheViewOfTheLastCall() throws Exception {
        assertExpiresOnlyWithTheViewOfTheLastCall(false);
    }

    @Test
    public void registeredByTwoThreads_lastOnMainThread_expiresOnlyWithTheViewOfTheLastCall() throws Exception {
        assertExpiresOnlyWithTheViewOfTheLastCall(true);
    }

    private void assertExpiresOnlyWithTheViewOfTheLastCall(boolean lastOnMainThread) throws Exception {
        PrebidNativeAd ad = createAdWithImageTracker();
        View otherView = addView();
        View view = addView();
        PrebidNativeAdEventListener otherListener = mock(PrebidNativeAdEventListener.class);
        PrebidNativeAdEventListener listener = mock(PrebidNativeAdEventListener.class);
        registerByTwoThreads(ad, lastOnMainThread, otherView, otherListener, view, listener, view);

        clearReferencesTo(otherView, ad);
        new PrebidNativeAd.CacheExpireListenerImpl(ad).onCacheExpired();

        assertFalse(PrebidNativeAdTestHelper.isExpired(ad));
        assertRegistered(ad, view, listener);
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());

        clearReferencesTo(view, ad);
        new PrebidNativeAd.CacheExpireListenerImpl(ad).onCacheExpired();

        assertTrue(PrebidNativeAdTestHelper.isExpired(ad));
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "finishSession"), sessionEvents());
        verify(listener).onAdExpired();
        verify(otherListener, never()).onAdExpired();
    }

    /**
     * Calls registerView() on the main thread and on another one. The call that starts first finishes last: it waits
     * in the list of the app until the other call is done.
     */
    private void registerByTwoThreads(
            PrebidNativeAd ad, boolean lastOnMainThread, View otherView, PrebidNativeAdEventListener otherListener,
            View lastView, PrebidNativeAdEventListener lastListener, View button
    ) throws Exception {
        List<View> otherClickableViews = Collections.singletonList(button);
        if (lastOnMainThread) {
            FutureTask<Boolean> other = new FutureTask<>(() -> ad.registerView(otherView, otherClickableViews, otherListener));
            assertTrue(ad.registerView(lastView, listThatRuns(button, () -> {
                new Thread(other).start();
                return other.get(10, TimeUnit.SECONDS);
            }), lastListener));
            assertTrue(other.get());
        } else {
            assertTrue(registerOffMainThreadDuring(ad, lastView, button, lastListener, () -> {
                assertTrue(ad.registerView(otherView, otherClickableViews, otherListener));
                detectors.add(Reflection.getFieldOf(ad, "visibilityDetector"));
                return null;
            }));
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    /**
     * Stops a registerView() call of another thread while it reads the list of the app, runs the action on this
     * thread, and lets the call finish. Leaves the work that it posts to the main thread in its queue.
     *
     * @return the result of registerView().
     */
    private static boolean registerOffMainThreadDuring(
            PrebidNativeAd ad, View view, View button, PrebidNativeAdEventListener listener, Callable<Void> action
    ) throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch actionDone = new CountDownLatch(1);
        List<View> clickableViews = listThatRuns(button, () -> {
            reading.countDown();
            return actionDone.await(10, TimeUnit.SECONDS);
        });
        FutureTask<Boolean> registration = new FutureTask<>(() -> ad.registerView(view, clickableViews, listener));
        new Thread(registration).start();
        try {
            assertTrue(reading.await(10, TimeUnit.SECONDS));
            action.call();
        } finally {
            actionDone.countDown();
        }
        return registration.get(10, TimeUnit.SECONDS);
    }

    private static List<View> listThatRuns(View view, Callable<?> whenItIsRead) {
        return new AbstractList<View>() {
            @Override
            public View get(int index) {
                try {
                    whenItIsRead.call();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
                return view;
            }

            @Override
            public int size() {
                return 1;
            }
        };
    }

    /**
     * Everything that the ad keeps from a registerView() call must come from the same one.
     */
    private static void assertRegistered(PrebidNativeAd ad, View view, PrebidNativeAdEventListener listener) throws Exception {
        assertSame(view, viewMeasuredByOmSdk(ad));
        NativeOmSession session = Reflection.getFieldOf(ad, "omSession");
        assertSame(view, viewIn(session, "viewReference"));
        assertSame(view, viewIn(ad, "registeredView"));
        assertSame(listener, Reflection.getFieldOf(ad, "listener"));
        VisibilityDetector detector = Reflection.getFieldOf(ad, "visibilityDetector");
        assertSame(view, viewIn(detector, "viewReference"));
        assertSame(detector, Reflection.getFieldOf(session, "visibilityDetector"));
        assertSame(detector, Reflection.getFieldOf(imageTrackerOf(ad), "visibilityDetector"));
    }

    private static View viewIn(Object object, String weakReferenceField) {
        WeakReference<View> reference = Reflection.getFieldOf(object, weakReferenceField);
        return reference.get();
    }

    private static ImpressionTracker imageTrackerOf(PrebidNativeAd ad) {
        List<ImpressionTracker> trackers = Reflection.getFieldOf(ad, "impressionTrackers");
        assertEquals(1, trackers.size());
        return trackers.get(0);
    }

    private static ImpressionTrackerListener trackerListenerOf(PrebidNativeAd ad) {
        return Reflection.getFieldOf(imageTrackerOf(ad), "impressionTrackerListener");
    }

    private PrebidNativeAd createAdWithImageTracker() throws Exception {
        return createAd(
                omTracker(SCRIPT_URL, "vendor.com-omid", "p=1"),
                new JSONObject().put("event", 1).put("method", 1).put("url", "http://127.0.0.1:1/imp"));
    }

    // endregion

    // region expiry during a registration

    @Test
    public void expiry_whileARegistrationWaitsForTheMainThread_keepsTheAd() throws Exception {
        PrebidNativeAd ad = createAdWithImageTracker();
        View view = addView();
        PrebidNativeAdEventListener listener = mock(PrebidNativeAdEventListener.class);
        assertTrue(registerOffMainThreadDuring(ad, view, view, listener, () -> null));

        new PrebidNativeAd.CacheExpireListenerImpl(ad).onCacheExpired();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse(PrebidNativeAdTestHelper.isExpired(ad));
        assertRegistered(ad, view, listener);
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());
        view.performClick();
        verify(listener).onAdClicked();
        verify(listener, never()).onAdExpired();
    }

    @Test
    public void expiry_whileARegistrationReadsTheListOfTheApp_rejectsTheRegistration() throws Exception {
        PrebidNativeAd ad = createAdWithImageTracker();
        PrebidNativeAd previousAd = createAdWithImageTracker();
        View view = addView();
        PrebidNativeAdEventListener previousListener = mock(PrebidNativeAdEventListener.class);
        PrebidNativeAdEventListener listener = mock(PrebidNativeAdEventListener.class);
        previousAd.registerView(view, Collections.singletonList(view), previousListener);

        assertFalse(registerOffMainThreadDuring(ad, view, view, listener, () -> {
            new PrebidNativeAd.CacheExpireListenerImpl(ad).onCacheExpired();
            return null;
        }));
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        // Nothing of the expired ad is set up, so the view still belongs to the ad that it showed before.
        assertTrue(PrebidNativeAdTestHelper.isExpired(ad));
        assertNull(sessionManagerOf(ad));
        assertNull(Reflection.getFieldOf(ad, "registeredView"));
        assertNull(Reflection.getFieldOf(ad, "visibilityDetector"));
        assertRegistered(previousAd, view, previousListener);
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent"), sessionEvents());
        view.performClick();
        verify(previousListener).onAdClicked();
        verify(listener, never()).onAdClicked();
    }

    @Test
    public void expiry_whileARegistrationReadsTheListOfTheApp_notifiesThePreviousListener() throws Exception {
        PrebidNativeAd ad = createAdWithImageTracker();
        View previousView = addView();
        View view = addView();
        PrebidNativeAdEventListener previousListener = mock(PrebidNativeAdEventListener.class);
        PrebidNativeAdEventListener listener = mock(PrebidNativeAdEventListener.class);
        ad.registerView(previousView, Collections.singletonList(previousView), previousListener);
        clearReferencesTo(previousView, ad);

        assertFalse(registerOffMainThreadDuring(ad, view, view, listener, () -> {
            new PrebidNativeAd.CacheExpireListenerImpl(ad).onCacheExpired();
            return null;
        }));
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        verify(previousListener).onAdExpired();
        verify(listener, never()).onAdExpired();
        assertFalse(view.hasOnClickListeners());
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "finishSession"), sessionEvents());
    }

    @Test
    public void expiry_whenTheListenerRegistersTheAdAgain_rejectsTheRegistration() throws Exception {
        PrebidNativeAd ad = createAdWithImageTracker();
        View previousView = addView();
        View view = addView();
        AtomicReference<Boolean> registered = new AtomicReference<>();
        ad.registerView(previousView, Collections.singletonList(previousView), new PrebidNativeAdTestHelper.TestNativeAdEventListener(
                expired -> registered.set(ad.registerView(view, Collections.singletonList(view), null))));
        clearReferencesTo(previousView, ad);

        new PrebidNativeAd.CacheExpireListenerImpl(ad).onCacheExpired();

        assertEquals(false, registered.get());
        assertFalse(view.hasOnClickListeners());
        assertEquals(Arrays.asList("startSession", "publishLoadedEvent", "finishSession"), sessionEvents());
    }

    // endregion

    private static JSONObject omTracker(String url, String vendorKey, String parameters) throws Exception {
        JSONObject ext = new JSONObject().putOpt("vendorKey", vendorKey).putOpt("verification_parameters", parameters);
        return new JSONObject().put("event", 555).put("method", 2).put("url", url).put("ext", ext);
    }

    private PrebidNativeAd createAd(JSONObject... eventTrackers) throws Exception {
        return createAdWithPrice(null, eventTrackers);
    }

    private PrebidNativeAd createAdWithPrice(String price, JSONObject... eventTrackers) throws Exception {
        JSONObject adm = new JSONObject()
                .put("assets", new JSONArray())
                .put("link", new JSONObject().put("url", "https://example.test/landing"))
                .put("eventtrackers", new JSONArray(Arrays.asList(eventTrackers)));
        String bid = new JSONObject().put("adm", adm.toString()).putOpt("price", price).toString();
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
     * Leaves the work that the registration posts to the main thread in its queue.
     */
    private void registerOffMainThread(PrebidNativeAd ad, View view) throws Exception {
        Thread thread = new Thread(() -> register(ad, view));
        thread.start();
        thread.join();
    }

    /**
     * Runs the main thread, and with it the real visibility checks, until the condition is met.
     *
     * @return false if it isn't met in time.
     */
    private static boolean waitOnMainThread(BooleanSupplier condition, long timeoutMillis) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            sleep(10);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10));
        }
        return true;
    }

    /**
     * @return false if the condition isn't met in time.
     */
    private static boolean collectGarbage(BooleanSupplier condition, long timeoutMillis) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            System.gc();
            sleep(50);
        }
        return true;
    }

    /**
     * Unlike SystemClock.sleep(), which only moves the clock in Robolectric.
     */
    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    private static boolean isImageTrackerFired(PrebidNativeAd ad) {
        List<ImpressionTracker> trackers = Reflection.getFieldOf(ad, "impressionTrackers");
        return trackers != null && (boolean) Reflection.getFieldOf(trackers.get(0), "fired");
    }

    private static OmAdSessionManager sessionManagerOf(PrebidNativeAd ad) {
        return Reflection.getFieldOf(Reflection.getFieldOf(ad, "omSession"), "sessionManager");
    }

    /**
     * The view that OM SDK has registered for the session of the ad.
     */
    private static View viewMeasuredByOmSdk(PrebidNativeAd ad) throws Exception {
        AdSession session = Reflection.getFieldOf(sessionManagerOf(ad), "adSession");
        for (Field field : session.getClass().getDeclaredFields()) {
            if (WeakReference.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                return (View) ((WeakReference<?>) field.get(session)).get();
            }
        }
        throw new AssertionError("OM SDK keeps the view in another way now");
    }

    /**
     * Fails if the script isn't valid.
     */
    private static JSONArray startSessionArguments() throws Exception {
        String script = scriptOf("startSession");
        String call = "startSession(";
        return new JSONArray("[" + script.substring(script.indexOf(call) + call.length(), script.lastIndexOf(")}")) + "]");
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

    private static void clearViewReferences(PrebidNativeAd ad) {
        clearReferencesTo(viewIn(ad, "registeredView"), ad);
    }

    /**
     * What the garbage collector does to the references that the ad has to a view.
     */
    private static void clearReferencesTo(View view, PrebidNativeAd ad) {
        NativeOmSession session = Reflection.getFieldOf(ad, "omSession");
        VisibilityDetector detector = Reflection.getFieldOf(ad, "visibilityDetector");
        for (WeakReference<View> reference : Arrays.<WeakReference<View>>asList(
                Reflection.getFieldOf(ad, "registeredView"),
                Reflection.getFieldOf(session, "viewReference"),
                Reflection.getFieldOf(detector, "viewReference"))) {
            if (reference.get() == view) {
                reference.clear();
            }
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
            // A real WebView percent-decodes a javascript: URL before it runs it. An invalid escape stays as it is.
            Matcher escapes = Pattern.compile("(%\\p{XDigit}{2})+").matcher(url);
            StringBuffer script = new StringBuffer();
            while (escapes.find()) {
                escapes.appendReplacement(script, Matcher.quoteReplacement(Uri.decode(escapes.group())));
            }
            SCRIPTS.add(escapes.appendTail(script).toString());
        }

        @Implementation
        @Override
        protected void evaluateJavascript(String script, ValueCallback<String> callback) {
            SCRIPTS.add(script);
        }

    }

}
