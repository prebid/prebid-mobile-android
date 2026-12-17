/*
 *    Copyright 2018-2026 Prebid.org, Inc.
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

package org.prebid.mobile.rendering.sdk;

import android.content.Context;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.iab.omid.library.prebidorg.Omid;

import org.prebid.mobile.LogUtil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The OM SDK service script that ships in the SDK's assets. The script has to match the release of the native
 * OM SDK, so it is bundled with it rather than downloaded.
 */
final class BundledOpenMeasurementScript {

    private static final String TAG = "BundledOMScript";

    /**
     * The folder keeps the name apart from an app's own assets, which would replace a library asset with the same path.
     */
    @VisibleForTesting
    static final String ASSET_PATH = "org.prebid.mobile/omsdk-v1.js";

    /**
     * The script reports its version as, for example, {@code serviceVersion:'1.6.14-iab699'}.
     */
    private static final Pattern SERVICE_VERSION = Pattern.compile("serviceVersion['\"]?\\s*:\\s*['\"]([^'\"]+)['\"]");

    private final Source source;
    private final String nativeVersion;

    BundledOpenMeasurementScript(Context context) {
        this(() -> context.getAssets().open(ASSET_PATH), Omid.getVersion());
    }

    @VisibleForTesting
    BundledOpenMeasurementScript(Source source, String nativeVersion) {
        this.source = source;
        this.nativeVersion = nativeVersion;
    }

    /**
     * Reads the script from the disk, so call it on a background thread.
     *
     * @return the script, or null if it is missing, empty or made for another OM SDK release.
     */
    @Nullable
    String load() {
        String script;
        try (InputStream stream = source.open()) {
            script = read(stream);
        } catch (IOException exception) {
            LogUtil.error(TAG, "Can't read the bundled OM SDK service script", exception);
            return null;
        }

        if (script.trim().isEmpty()) {
            LogUtil.error(TAG, "The bundled OM SDK service script is empty");
            return null;
        }

        String serviceVersion = findServiceVersion(script);
        if (serviceVersion == null || !releaseVersion(serviceVersion).equals(releaseVersion(nativeVersion))) {
            LogUtil.error(
                    TAG,
                    "The bundled OM SDK service script (" + serviceVersion + ") doesn't match OM SDK " + nativeVersion
            );
            return null;
        }

        return script;
    }

    @VisibleForTesting
    @Nullable
    static String findServiceVersion(String script) {
        Matcher matcher = SERVICE_VERSION.matcher(script);
        return matcher.find() ? matcher.group(1) : null;
    }

    /**
     * Drops the suffix each part of OM SDK adds to the release: {@code 1.6.14-Prebidorg} for the native SDK,
     * {@code 1.6.14-iab699} for the script.
     */
    @VisibleForTesting
    static String releaseVersion(String version) {
        int suffixStart = version.indexOf('-');
        return suffixStart < 0 ? version : version.substring(0, suffixStart);
    }

    private static String read(InputStream stream) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = stream.read(buffer)) != -1) {
            bytes.write(buffer, 0, count);
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    @VisibleForTesting
    interface Source {

        InputStream open() throws IOException;

    }

}
