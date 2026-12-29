package org.prebid.metrics;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

public final class StartupProbe extends Instrumentation {
    private long elapsedNanos;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        runOnMainSync(() -> {
            long start = SystemClock.elapsedRealtimeNanos();
            Initializer.initialize(getTargetContext(), this::completed);
            elapsedNanos = SystemClock.elapsedRealtimeNanos() - start;
        });
    }

    private void completed(boolean success) {
        // Wait for a main-thread turn one second after the initialization callback.
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            Bundle result = new Bundle();
            result.putString("probe", Initializer.VERSION + " " + elapsedNanos);
            finish(success ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        }, 1000);
    }
}
