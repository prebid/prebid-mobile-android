package org.prebid.mobile.rendering.sdk.scripts;

import java.util.regex.Pattern;

public class JsScriptData {

    static final String SCRIPTS_FOLDER = "PBMJSLibraries";

    /**
     * The OM SDK service scripts that earlier SDK versions downloaded: {@code omsdk.js}, and {@code omsdk-<version>.js}
     * from development builds. The SDK now ships its script.
     */
    private static final Pattern CACHED_OPEN_MEASUREMENT_FILE_NAME = Pattern.compile("omsdk(-\\d+(\\.\\d+)*)?\\.js");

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
     * Whether a file name in {@link #SCRIPTS_FOLDER} is that of an OM SDK service script an earlier SDK version
     * downloaded.
     */
    static boolean isCachedOpenMeasurementScript(String fileName) {
        return CACHED_OPEN_MEASUREMENT_FILE_NAME.matcher(fileName).matches();
    }

}
