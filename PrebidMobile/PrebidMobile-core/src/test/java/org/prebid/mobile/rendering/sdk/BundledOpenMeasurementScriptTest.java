package org.prebid.mobile.rendering.sdk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.iab.omid.library.prebidorg.Omid;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.prebid.mobile.core.BuildConfig;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;

@RunWith(RobolectricTestRunner.class)
public class BundledOpenMeasurementScriptTest {

    private static final String NATIVE_VERSION = "1.6.14-Prebidorg";

    @Test
    public void load_realBundledAsset_returnsScript() {
        String script = new BundledOpenMeasurementScript(RuntimeEnvironment.getApplication()).load();

        assertNotNull(script);
        assertTrue(script.length() > 10_000);
    }

    /**
     * Both parts of OM SDK add a suffix to the release, and omSdkVersion, which names the AAR and the Maven
     * artifact, has none.
     */
    @Test
    public void nativeAndBundledScriptReleases_matchOmSdkVersion() {
        String script = new BundledOpenMeasurementScript(RuntimeEnvironment.getApplication()).load();
        String serviceVersion = BundledOpenMeasurementScript.findServiceVersion(script);

        assertNotNull(serviceVersion);
        assertEquals(BuildConfig.OMSDK_VERSION, BundledOpenMeasurementScript.releaseVersion(Omid.getVersion()));
        assertEquals(BuildConfig.OMSDK_VERSION, BundledOpenMeasurementScript.releaseVersion(serviceVersion));
    }

    @Test
    public void releaseVersion_dropsSuffix() {
        assertEquals("1.6.14", BundledOpenMeasurementScript.releaseVersion("1.6.14-Prebidorg"));
        assertEquals("1.6.14", BundledOpenMeasurementScript.releaseVersion("1.6.14-iab699"));
        assertEquals("1.6.14", BundledOpenMeasurementScript.releaseVersion("1.6.14"));
    }

    @Test
    public void findServiceVersion_readsEitherQuote() {
        assertEquals("1.6.14-iab699", BundledOpenMeasurementScript.findServiceVersion("a={serviceVersion:'1.6.14-iab699'}"));
        assertEquals("1.6.14-iab699", BundledOpenMeasurementScript.findServiceVersion("a={\"serviceVersion\": \"1.6.14-iab699\"}"));
        assertNull(BundledOpenMeasurementScript.findServiceVersion("a={version:'1.6.14-iab699'}"));
    }

    @Test
    public void load_matchingScript_returnsIt() {
        String script = "var a={serviceVersion:'1.6.14-iab699'};";

        assertEquals(script, load(script));
    }

    @Test
    public void load_missingAsset_returnsNull() {
        BundledOpenMeasurementScript bundledScript = new BundledOpenMeasurementScript(
                () -> {
                    throw new FileNotFoundException(BundledOpenMeasurementScript.ASSET_PATH);
                },
                NATIVE_VERSION
        );

        assertNull(bundledScript.load());
    }

    @Test
    public void load_emptyScript_returnsNull() {
        assertNull(load(""));
        assertNull(load(" \n"));
    }

    @Test
    public void load_scriptForAnotherRelease_returnsNull() {
        assertNull(load("var a={serviceVersion:'1.6.13-iab688'};"));
        assertNull(load("var a={serviceVersion:'1.6.1-iab100'};"));
        assertNull(load("var a={serviceVersion:'1.6.140-iab100'};"));
    }

    @Test
    public void load_scriptWithoutVersion_returnsNull() {
        assertNull(load("var a={};"));
    }

    private static String load(String script) {
        return new BundledOpenMeasurementScript(
                () -> new ByteArrayInputStream(script.getBytes(StandardCharsets.UTF_8)),
                NATIVE_VERSION
        ).load();
    }

}
