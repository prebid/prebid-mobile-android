/*
 *    Copyright 2020-2026 Prebid.org, Inc.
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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.prebid.mobile.reflection.Reflection;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class VisibilityDetectorTest {

    private static final long CHECK_INTERVAL = VisibilityDetector.VISIBILITY_THROTTLE_MILLIS;
    /**
     * More than an impression needs.
     */
    private static final long LONG_ENOUGH = Util.NATIVE_AD_VISIBLE_PERIOD_MILLIS + 2 * CHECK_INTERVAL;

    private final MockWebServer server = new MockWebServer();
    private final List<Boolean> checks = new ArrayList<>();
    private Activity activity;
    private FrameLayout root;
    private VisibilityDetector detector;

    @Before
    public void setUp() throws Exception {
        server.enqueue(new MockResponse());
        server.start();

        activity = Robolectric.buildActivity(Activity.class).setup().get();
        root = new FrameLayout(activity);
        activity.setContentView(root);
        runMainThread(0);
    }

    @After
    public void tearDown() throws Exception {
        if (detector != null) {
            detector.destroy();
        }
        server.shutdown();
    }

    // region impression

    @Test
    public void impression_viewAttachedLongAfterRegistration_needsASecondOfVisibility() throws Exception {
        View view = new FrameLayout(activity);
        ImpressionTracker tracker = track(view);
        // The time passes for the main thread and for any background thread.
        Thread.sleep(LONG_ENOUGH);
        runMainThread(LONG_ENOUGH);

        attach(view);
        assertFalse("The impression is sent at the moment of attach", isFired(tracker));

        runMainThread(CHECK_INTERVAL);
        assertFalse("The impression is sent too early", isFired(tracker));

        runMainThread(Util.NATIVE_AD_VISIBLE_PERIOD_MILLIS);
        assertTrue(isFired(tracker));
    }

    @Test
    public void impression_viewInADetachedRow_isNotVisible() {
        // A list keeps the size of the rows that it detaches, so the view in the row has a visible rect.
        FrameLayout row = new FrameLayout(activity);
        View view = new FrameLayout(activity);
        row.addView(view);
        attach(row);
        root.removeView(row);
        assertNotNull(view.getParent());
        assertTrue(view.getGlobalVisibleRect(new Rect()));

        ImpressionTracker tracker = track(view);
        runMainThread(LONG_ENOUGH);
        assertFalse("The impression is sent for a view that isn't on the screen", isFired(tracker));

        attach(row);
        assertFalse("The impression is sent at the moment of attach", isFired(tracker));

        runMainThread(LONG_ENOUGH);
        assertTrue(isFired(tracker));
    }

    @Test
    public void impression_detachStartsTheSecondAgain() {
        View view = new FrameLayout(activity);
        attach(view);
        ImpressionTracker tracker = track(view);
        runMainThread(2 * CHECK_INTERVAL);

        root.removeView(view);
        runMainThread(CHECK_INTERVAL);
        attach(view);
        runMainThread(2 * CHECK_INTERVAL);
        assertFalse(isFired(tracker));

        runMainThread(2 * CHECK_INTERVAL);
        assertTrue(isFired(tracker));
    }

    @Test
    public void impression_checksDoNotPileUpWhileTheMainThreadIsBusy() throws Exception {
        View view = new FrameLayout(activity);
        attach(view);
        ImpressionTracker tracker = track(view);

        // Nothing is drawn during this time, so it isn't a time when the user sees the ad.
        Thread.sleep(LONG_ENOUGH);
        ShadowSystemClock.advanceBy(Duration.ofMillis(LONG_ENOUGH));
        runMainThread(0);
        assertFalse(isFired(tracker));

        runMainThread(LONG_ENOUGH);
        assertTrue(isFired(tracker));
    }

    @Test
    public void impression_isSentOnTheFourthCheckInARowAndOnce() throws Exception {
        View view = new FrameLayout(activity);
        attach(view);
        ImpressionTracker tracker = track(view);

        runMainThread(2 * CHECK_INTERVAL);
        assertEquals(3, checks.size());
        assertFalse(isFired(tracker));

        runMainThread(CHECK_INTERVAL);
        assertEquals(4, checks.size());
        assertTrue(isFired(tracker));
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));

        runMainThread(3 * LONG_ENOUGH);
        assertNull(server.takeRequest(CHECK_INTERVAL, TimeUnit.MILLISECONDS));
    }

    // endregion

    // region isVisible

    @Test
    public void isVisible_needsHalfOfTheView() {
        View view = new FrameLayout(activity);
        attach(view);
        track(view);
        assertTrue(detector.isVisible());

        moveLeft(view, 50);
        assertTrue(detector.isVisible());

        moveLeft(view, 51);
        assertFalse(detector.isVisible());

        moveLeft(view, 0);
        view.setVisibility(View.INVISIBLE);
        assertFalse(detector.isVisible());
    }

    // endregion

    // region end of the checks

    @Test
    public void destroy_cancelsPendingChecks() {
        View view = new FrameLayout(activity);
        attach(view);
        track(view);
        runMainThread(CHECK_INTERVAL);
        assertEquals(2, checks.size());

        detector.destroy();
        assertNoPendingChecks();

        runMainThread(LONG_ENOUGH);
        assertEquals(2, checks.size());
    }

    @Test
    public void destroy_duringACheckStopsTheChecks() {
        View view = new FrameLayout(activity);
        attach(view);
        track(view);
        detector.addVisibilityListener(visible -> detector.destroy());

        runMainThread(LONG_ENOUGH);

        assertEquals(1, checks.size());
        assertNoPendingChecks();
    }

    @Test
    public void viewIsGarbageCollected_runsOneLastCheck() {
        View view = new FrameLayout(activity);
        attach(view);
        track(view);
        runMainThread(0);
        assertEquals(Collections.singletonList(true), checks);

        // What the garbage collector does.
        WeakReference<View> reference = Reflection.getFieldOf(detector, "viewReference");
        reference.clear();
        checks.clear();
        runMainThread(LONG_ENOUGH);

        assertEquals(Collections.singletonList(false), checks);
        assertNoPendingChecks();
    }

    // endregion

    private ImpressionTracker track(View view) {
        detector = VisibilityDetector.create(view);
        detector.addVisibilityListener(checks::add);
        return ImpressionTracker.create(server.url("/impression").toString(), detector, activity, null);
    }

    private static boolean isFired(ImpressionTracker tracker) {
        return Reflection.getFieldOf(tracker, "fired");
    }

    /**
     * Adds the view to the window, lays it out and runs what is waiting for the main thread.
     */
    private void attach(View view) {
        root.addView(view, new FrameLayout.LayoutParams(100, 50));
        runMainThread(0);
        assertTrue(view.isAttachedToWindow());
        assertEquals(100, view.getWidth());
    }

    private static void moveLeft(View view, int pixels) {
        ((ViewGroup.MarginLayoutParams) view.getLayoutParams()).leftMargin = -pixels;
        view.requestLayout();
        runMainThread(0);
    }

    private static void runMainThread(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS);
    }

    private void assertNoPendingChecks() {
        Handler handler = Reflection.getFieldOf(detector, "handler");
        Runnable check = Reflection.getFieldOf(detector, "visibilityCheck");
        assertFalse(handler.hasCallbacks(check));
    }

}
