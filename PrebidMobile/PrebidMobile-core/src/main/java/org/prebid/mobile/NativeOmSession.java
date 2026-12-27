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

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.util.Log;
import android.view.View;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.prebid.mobile.core.R;
import org.prebid.mobile.rendering.sdk.JSLibraryManager;
import org.prebid.mobile.rendering.session.manager.OmAdSessionManager;
import org.prebid.mobile.rendering.video.vast.AdVerifications;

import java.lang.ref.WeakReference;

/**
 * Open Measurement of one {@link PrebidNativeAd}: runs the ad's verification scripts in an OM SDK native
 * display session for the view the app draws the ad in.
 * <p>
 * The events are: session start, loaded, one impression, session finish. The impression is sent on the same
 * condition as the image trackers: at least half of the view visible for
 * {@link Util#NATIVE_AD_VISIBLE_PERIOD_MILLIS}. After it, OM SDK keeps measuring the view until the session ends.
 * <p>
 * OM SDK keeps a session, and the WebView it runs the scripts in, until the session is finished, and
 * {@link PrebidNativeAd} has no destroy method. So the session ends by itself, on the first of these:
 * <ul>
 * <li>the view leaves the window because its Activity is finishing or destroyed;</li>
 * <li>the view is registered for another ad;</li>
 * <li>the view is garbage collected, which covers a view the app removed or replaced;</li>
 * <li>the ad expires, which it does only after its view is garbage collected.</li>
 * </ul>
 * A view that only leaves the window keeps its session for as long as the app keeps the view in memory, because
 * a list detaches the rows that scroll out of the screen and may attach them again, and OM SDK can't resume a
 * finished session.
 * <p>
 * Everything runs on the main thread: OM SDK creates the WebView when it creates the session.
 */
@MainThread
class NativeOmSession implements VisibilityDetector.VisibilityListener, View.OnAttachStateChangeListener {

    private static final String TAG = "NativeOmSession";

    private final AdVerifications adVerifications;

    /**
     * Null when there is no session: not started yet, or finished.
     */
    @Nullable
    private OmAdSessionManager sessionManager;
    /**
     * Weak, so that the session never keeps the view, and through it the Activity, in memory.
     */
    private WeakReference<View> viewReference = new WeakReference<>(null);
    @Nullable
    private VisibilityDetector visibilityDetector;
    private long visibleMillis;
    private boolean impressionSent;
    /**
     * Number of the last registerView() call for the ad.
     */
    private long registration;

    NativeOmSession(@NonNull AdVerifications adVerifications) {
        this.adVerifications = adVerifications;
    }

    /**
     * Ends the session of the ad that the view showed before, because it would measure the wrong ad now, and
     * starts the session of the ad that the view shows now. Must be called for every ad, with or without
     * verification scripts. Then call {@link #watchImpression}.
     * <p>
     * A registerView() call off the main thread gets here late, maybe after a newer call for the same view or for
     * the same ad. The newer one stays in force: the result is the same as if the calls got here in their order.
     *
     * @param session      session of the ad, or null if the ad has no verification scripts.
     * @param registration number of the registerView() call. A newer call has a greater number.
     */
    static void register(@NonNull View view, @Nullable NativeOmSession session, long registration) {
        Object viewRegistration = view.getTag(R.id.prebid_native_registration);
        boolean showsNewerAd = viewRegistration instanceof Long && (Long) viewRegistration > registration;
        if (!showsNewerAd) {
            view.setTag(R.id.prebid_native_registration, registration);
            Object previousSession = view.getTag(R.id.prebid_native_om_session);
            if (previousSession instanceof NativeOmSession && previousSession != session) {
                ((NativeOmSession) previousSession).finish();
            }
        }

        if (session == null || session.registration > registration) {
            return;
        }
        session.registration = registration;
        if (showsNewerAd) {
            session.finish();
        } else {
            session.measure(view);
        }
    }

    /**
     * Starts the session for the view. If the ad is registered again while its session is on, the same session
     * moves to the new view. If the session has ended, a new one starts only if the ended one didn't send its
     * impression, so an ad never sends more than one.
     */
    private void measure(View view) {
        try {
            if (sessionManager == null) {
                if (impressionSent) {
                    LogUtil.debug(TAG, "The native ad is already measured. Skipping Open Measurement session.");
                    return;
                }
                sessionManager = createSessionManager(view);
                if (sessionManager == null) {
                    return;
                }
                if (!sessionManager.initNativeDisplayAdSession(adVerifications, null)) {
                    // OM SDK may have created the session, but not its events.
                    finish();
                    return;
                }
                sessionManager.registerAdView(view);
                sessionManager.startAdSession();
                sessionManager.displayAdLoaded();
            } else if (viewReference.get() == view) {
                return;
            } else {
                stopWatchingView();
                sessionManager.registerAdView(view);
            }
            watchView(view);
        } catch (RuntimeException e) {
            // For example, the device has no WebView. The ad itself doesn't need one, so it must work without OM.
            LogUtil.error(TAG, "Can't measure the native ad: " + Log.getStackTraceString(e));
            finish();
        }
    }

    /**
     * Sends the impression when the detector reports the registered view visible for long enough. Does nothing if
     * there is no session, or if it already watches the view.
     */
    void watchImpression(@NonNull VisibilityDetector detector) {
        if (sessionManager != null && visibilityDetector == null) {
            visibilityDetector = detector;
            detector.addVisibilityListener(this);
        }
    }

    /**
     * Ends the session. Does nothing if there is none.
     */
    void finish() {
        stopWatchingView();
        OmAdSessionManager endedSessionManager = sessionManager;
        sessionManager = null;
        if (endedSessionManager == null) {
            return;
        }
        try {
            endedSessionManager.stopAdSession();
        } catch (RuntimeException e) {
            LogUtil.error(TAG, "Can't finish the Open Measurement session: " + Log.getStackTraceString(e));
        }
    }

    @Override
    public void onVisibilityChanged(boolean visible) {
        if (viewReference.get() == null) {
            // VisibilityDetector runs one last check when the view is garbage collected.
            finish();
            return;
        }
        if (impressionSent || sessionManager == null) {
            return;
        }
        // The same count as in ImpressionTracker.
        visibleMillis = visible ? visibleMillis + VisibilityDetector.VISIBILITY_THROTTLE_MILLIS : 0;
        if (visibleMillis >= Util.NATIVE_AD_VISIBLE_PERIOD_MILLIS) {
            impressionSent = true;
            try {
                sessionManager.registerImpression();
            } catch (RuntimeException e) {
                LogUtil.error(TAG, "Can't send the Open Measurement impression: " + Log.getStackTraceString(e));
            }
        }
    }

    @Override
    public void onViewAttachedToWindow(@NonNull View view) {
    }

    @Override
    public void onViewDetachedFromWindow(@NonNull View view) {
        Activity activity = findActivity(view.getContext());
        if (activity != null && (activity.isFinishing() || activity.isDestroyed())) {
            finish();
        }
    }

    @Nullable
    private static OmAdSessionManager createSessionManager(View view) {
        JSLibraryManager jsLibraryManager = JSLibraryManager.getInstance(view.getContext());
        if (jsLibraryManager.getOMSDKScript().isEmpty()) {
            // Nothing else retries a failed download in an app that shows only native ads.
            jsLibraryManager.checkIfScriptsDownloadedAndStartDownloadingIfNot();
            LogUtil.debug(TAG, "The OM SDK script is not loaded yet. Skipping Open Measurement session.");
            return null;
        }
        return OmAdSessionManager.createNewInstance(jsLibraryManager);
    }

    private void watchView(View view) {
        viewReference = new WeakReference<>(view);
        visibleMillis = 0;
        view.setTag(R.id.prebid_native_om_session, this);
        view.addOnAttachStateChangeListener(this);
    }

    private void stopWatchingView() {
        View view = viewReference.get();
        if (view != null) {
            view.setTag(R.id.prebid_native_om_session, null);
            view.removeOnAttachStateChangeListener(this);
        }
        viewReference.clear();
        if (visibilityDetector != null) {
            visibilityDetector.removeVisibilityListener(this);
            visibilityDetector = null;
        }
    }

    @Nullable
    private static Activity findActivity(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) {
                return (Activity) context;
            }
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

}
