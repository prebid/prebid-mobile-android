package org.prebid.mobile.rendering.sdk.scripts;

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
    private static final String OUTDATED_OM_PATH = "PBMJSLibraries/omsdk-1.4.1.js";
    private static final String CURRENT_OM_PATH = JsScriptData.openMeasurementData.getPath();
    private static final String MRAID_PATH = JsScriptData.mraidData.getPath();

    private SharedPreferences preferences;
    private JsScriptStorageImpl storage;

    @Before
    public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        preferences = PreferenceManager.getDefaultSharedPreferences(context);
        storage = new JsScriptStorageImpl(context);
    }

    @After
    public void tearDown() {
        preferences.edit().clear().commit();
        for (String path : new String[]{LEGACY_OM_PATH, OUTDATED_OM_PATH, CURRENT_OM_PATH, MRAID_PATH}) {
            storage.getInnerFile(path).delete();
        }
    }

    @Test
    public void removeOutdatedOpenMeasurementScripts_keepsCurrentScriptAndMraid() throws IOException {
        for (String path : new String[]{LEGACY_OM_PATH, OUTDATED_OM_PATH, CURRENT_OM_PATH, MRAID_PATH}) {
            storeDownloadedFile(path);
        }

        storage.removeOutdatedOpenMeasurementScripts(CURRENT_OM_PATH);

        assertNotStored(LEGACY_OM_PATH);
        assertNotStored(OUTDATED_OM_PATH);
        assertTrue(isStored(CURRENT_OM_PATH));
        assertTrue(isStored(MRAID_PATH));
    }

    @Test
    public void removeOutdatedOpenMeasurementScripts_withoutScriptsFolder_doesNothing() {
        storage.getInnerFile(JsScriptData.SCRIPTS_FOLDER).delete();

        storage.removeOutdatedOpenMeasurementScripts(CURRENT_OM_PATH);

        assertFalse(storage.getInnerFile(JsScriptData.SCRIPTS_FOLDER).exists());
    }

    private void storeDownloadedFile(String path) throws IOException {
        File file = storage.getInnerFile(path);
        storage.createParentFolders(file);
        try (FileWriter writer = new FileWriter(file)) {
            writer.write(path);
        }
        storage.markFileAsDownloadedCompletely(path);
    }

    private boolean isStored(String path) {
        return storage.isFileAlreadyDownloaded(storage.getInnerFile(path), path);
    }

    private void assertNotStored(String path) {
        assertFalse(storage.getInnerFile(path).exists());
        assertFalse(preferences.contains(path));
    }

}
