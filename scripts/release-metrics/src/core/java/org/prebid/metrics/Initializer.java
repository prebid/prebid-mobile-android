package org.prebid.metrics;

import android.content.Context;

import org.prebid.mobile.PrebidMobile;
import org.prebid.mobile.api.data.InitializationStatus;

import java.util.function.Consumer;

final class Initializer {
    static final String VERSION = PrebidMobile.SDK_VERSION;

    static void initialize(Context context, Consumer<Boolean> completed) {
        PrebidMobile.setDisableStatusCheck(true);
        PrebidMobile.initializeSdk(context, "https://example.invalid/openrtb2/auction",
                status -> completed.accept(status == InitializationStatus.SUCCEEDED && PrebidMobile.isSdkInitialized()));
    }
}
