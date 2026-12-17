package org.prebid.mobile.rendering.sdk.scripts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

@RunWith(RobolectricTestRunner.class)
public class JsScriptStorageImplTest {

    private static final String LEGACY_OM_PATH = "PBMJSLibraries/omsdk.js";
    private static final String VERSIONED_OM_PATH = "PBMJSLibraries/omsdk-1.6.14.js";
    private static final String OTHER_VERSIONED_OM_PATH = "PBMJSLibraries/omsdk-1.4.1.js";
    private static final String MRAID_PATH = JsScriptData.mraidData.getPath();

    private Context context;
    private SharedPreferences preferences;
    private JsScriptStorageImpl storage;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        preferences = PreferenceManager.getDefaultSharedPreferences(context);
        storage = new JsScriptStorageImpl(context);
    }

    @After
    public void tearDown() {
        preferences.edit().clear().commit();
        deleteRecursively(storage.getInnerFile(JsScriptData.SCRIPTS_FOLDER));
        storage.getInnerFile("omsdk.js").delete();
    }

    @Test
    public void removeCachedOpenMeasurementScripts_removesLegacyAndVersionedScriptsWithKeys() throws IOException {
        for (String path : new String[]{LEGACY_OM_PATH, VERSIONED_OM_PATH, OTHER_VERSIONED_OM_PATH, MRAID_PATH}) {
            storeDownloadedFile(path);
        }

        storage.removeCachedOpenMeasurementScripts();

        assertNotStored(LEGACY_OM_PATH);
        assertNotStored(VERSIONED_OM_PATH);
        assertNotStored(OTHER_VERSIONED_OM_PATH);
        assertTrue(isStored(MRAID_PATH));
    }

    @Test
    public void removeCachedOpenMeasurementScripts_keepsUnrelatedFilesFoldersAndKeys() throws IOException {
        String[] unrelatedPaths = {
                "PBMJSLibraries/omsdk-custom.js",
                "PBMJSLibraries/omsdk.js.tmp",
                "PBMJSLibraries/my-omsdk.js",
                "PBMJSLibraries/other.js",
                "omsdk.js"
        };
        for (String path : unrelatedPaths) {
            storeDownloadedFile(path);
        }
        File folder = storage.getInnerFile("PBMJSLibraries/omsdk-1.5.5.js");
        assertTrue(folder.mkdirs());
        preferences.edit().putString("unrelated", "value").putBoolean("omsdk.js", true).commit();

        storage.removeCachedOpenMeasurementScripts();

        for (String path : unrelatedPaths) {
            assertTrue(path, isStored(path));
        }
        assertTrue(folder.isDirectory());
        assertEquals("value", preferences.getString("unrelated", null));
        assertTrue(preferences.contains("omsdk.js"));
    }

    @Test
    public void removeCachedOpenMeasurementScripts_removesKeyWithoutFile() {
        preferences.edit().putBoolean(LEGACY_OM_PATH, true).putBoolean(VERSIONED_OM_PATH, true).commit();

        storage.removeCachedOpenMeasurementScripts();

        assertFalse(preferences.contains(LEGACY_OM_PATH));
        assertFalse(preferences.contains(VERSIONED_OM_PATH));
    }

    @Test
    public void removeCachedOpenMeasurementScripts_withoutScriptsFolder_doesNothing() {
        storage.getInnerFile(JsScriptData.SCRIPTS_FOLDER).delete();

        storage.removeCachedOpenMeasurementScripts();

        assertFalse(storage.getInnerFile(JsScriptData.SCRIPTS_FOLDER).exists());
    }

    @Test
    public void removeCachedOpenMeasurementScripts_nothingToRemove_doesNotWritePreferences() throws IOException {
        storeDownloadedFile(MRAID_PATH);
        int[] changes = {0};
        SharedPreferences.OnSharedPreferenceChangeListener listener = (changedPreferences, key) -> changes[0]++;
        preferences.registerOnSharedPreferenceChangeListener(listener);

        storage.removeCachedOpenMeasurementScripts();

        preferences.unregisterOnSharedPreferenceChangeListener(listener);
        assertEquals(0, changes[0]);
        assertTrue(isStored(MRAID_PATH));
    }

    @Test
    public void isCachedOpenMeasurementScript_matchesOnlyOMSDKScriptNames() {
        assertTrue(JsScriptData.isCachedOpenMeasurementScript("omsdk.js"));
        assertTrue(JsScriptData.isCachedOpenMeasurementScript("omsdk-1.6.14.js"));
        assertTrue(JsScriptData.isCachedOpenMeasurementScript("omsdk-2.js"));
        assertFalse(JsScriptData.isCachedOpenMeasurementScript("mraid.js"));
        assertFalse(JsScriptData.isCachedOpenMeasurementScript("omsdk-.js"));
        assertFalse(JsScriptData.isCachedOpenMeasurementScript("omsdk-custom.js"));
        assertFalse(JsScriptData.isCachedOpenMeasurementScript("omsdk-1.6.14.js.tmp"));
        assertFalse(JsScriptData.isCachedOpenMeasurementScript("omsdk_v1.js"));
    }

    private void storeDownloadedFile(String path) throws IOException {
        File file = storage.getInnerFile(path);
        storage.createParentFolders(file);
        try (FileWriter writer = new FileWriter(file)) {
            writer.write(path);
        }
        preferences.edit().putBoolean(path, true).commit();
    }

    private boolean isStored(String path) {
        return storage.isFileAlreadyDownloaded(storage.getInnerFile(path), path);
    }

    private void assertNotStored(String path) {
        assertFalse(storage.getInnerFile(path).exists());
        assertFalse(preferences.contains(path));
    }

    private static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }

}
