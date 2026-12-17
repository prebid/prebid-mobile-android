package org.prebid.mobile.rendering.sdk.scripts;

import org.prebid.mobile.core.BuildConfig;

public class JsScriptData {

    static final String SCRIPTS_FOLDER = "PBMJSLibraries";

    /**
     * The OM SDK service script is stored under a name that includes the bundled OM SDK version. An app that updates
     * the SDK then downloads the script again rather than running the new OM SDK with a script stored for an older one.
     */
    private static final String OPEN_MEASUREMENT_FILE_PREFIX = "omsdk-";
    private static final String LEGACY_OPEN_MEASUREMENT_FILE_NAME = "omsdk.js";

    public static final JsScriptData openMeasurementData = new JsScriptData(
            SCRIPTS_FOLDER + "/" + OPEN_MEASUREMENT_FILE_PREFIX + BuildConfig.OMSDK_VERSION + ".js",
            "https://cdn.jsdelivr.net/gh/prebid/prebid-mobile-android@master/scripts/js/omsdk_v1.js"
    );
    public static final JsScriptData mraidData = new JsScriptData(
            SCRIPTS_FOLDER + "/mraid.js",
            "https://cdn.jsdelivr.net/gh/prebid/prebid-mobile-android@master/scripts/js/mraid.js"
    );

    private String path;
    private String url;

    private JsScriptData(String path, String url) {
        this.path = path;
        this.url = url;
    }

    public String getPath() {
        return path;
    }

    public String getUrl() {
        return url;
    }

    /**
     * Whether the file in {@link #SCRIPTS_FOLDER} is an OM SDK service script stored by this or any earlier SDK
     * version, including the {@code omsdk.js} stored before the name included the OM SDK version.
     */
    static boolean isOpenMeasurementScript(String fileName) {
        return fileName.equals(LEGACY_OPEN_MEASUREMENT_FILE_NAME) || fileName.startsWith(OPEN_MEASUREMENT_FILE_PREFIX);
    }

}
