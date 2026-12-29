package org.prebid.metrics;

import android.content.Context;

import java.util.function.Consumer;

final class Initializer {
    static final String VERSION = "baseline";

    static void initialize(Context context, Consumer<Boolean> completed) {
        completed.accept(true);
    }
}
