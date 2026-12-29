package org.prebid.metrics;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

public final class StartupProbe extends Instrumentation {
    private static final long CHECK_DELAY_MILLIS = 1000;

    private final Handler mainThread = new Handler(Looper.getMainLooper());

    // Used only on the main thread.
    private long elapsedNanos;
    private long responseMillis;
    private boolean succeeded;
    private int pendingChecks = 2;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        runOnMainSync(() -> {
            long start = SystemClock.elapsedRealtimeNanos();
            Initializer.initialize(getTargetContext(), success -> {
                succeeded = success;
                checkMainThread();
            });
            elapsedNanos = SystemClock.elapsedRealtimeNanos() - start;
            checkMainThread();
        });
    }

    /**
     * Asks for a main-thread turn in one second and records how long it really took. This runs after
     * initializeSdk returns and again after its callback; the later of the two finishes the probe.
     */
    private void checkMainThread() {
        long asked = SystemClock.uptimeMillis();
        mainThread.postDelayed(() -> {
            responseMillis = Math.max(responseMillis, SystemClock.uptimeMillis() - asked);
            pendingChecks--;
            if (pendingChecks == 0) {
                Bundle result = new Bundle();
                result.putString("probe", Initializer.VERSION + " " + elapsedNanos + " " + responseMillis);
                finish(succeeded ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
            }
        }, CHECK_DELAY_MILLIS);
    }
}
