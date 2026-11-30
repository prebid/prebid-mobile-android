package org.prebid.mobile.reflection.sdk;

import org.prebid.mobile.Host;
import org.prebid.mobile.PrebidMobile;
import org.prebid.mobile.reflection.Reflection;
import org.prebid.mobile.rendering.sdk.InitializationNotifier;
import org.prebid.mobile.rendering.sdk.PrebidContextHolder;
import org.robolectric.RuntimeEnvironment;

public class PrebidMobileReflection {

    public static void setHost(String host) {
        Reflection.setStaticVariableTo(PrebidMobile.class, "host", Host.createCustomHost(host));
    }

    public static void setCustomStatusEndpoint(String url) {
        Reflection.setStaticVariableTo(PrebidMobile.class, "customStatusEndpoint", url);
    }

    public static String getCustomStatusEndpoint() {
        return Reflection.getStaticFieldOf(PrebidMobile.class, "customStatusEndpoint");
    }

    public static void setFlagsThatSdkIsInitialized() {
        Reflection.setStaticVariableTo(InitializationNotifier.class, "tasksCompletedSuccessfully", true);
        Reflection.setStaticVariableTo(InitializationNotifier.class, "initializationInProgress", false);
        // Robolectric retains the application, while the SDK's context holder uses a weak reference.
        PrebidContextHolder.setContext(RuntimeEnvironment.getApplication());
    }

    public static void setFlagsThatSdkIsNotInitialized() {
        Reflection.setStaticVariableTo(InitializationNotifier.class, "tasksCompletedSuccessfully", false);
        Reflection.setStaticVariableTo(InitializationNotifier.class, "initializationInProgress", false);
        PrebidContextHolder.clearContext();
    }

    public static void setDisableStatusCheckToTrue() {
        Reflection.setStaticVariableTo(PrebidMobile.class, "disableStatusCheck", true);
    }
}
