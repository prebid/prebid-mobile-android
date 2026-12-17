package org.prebid.mobile.rendering.sdk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import com.iab.omid.library.prebidorg.Omid;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.prebid.mobile.rendering.sdk.scripts.DownloadListenerCreator;
import org.prebid.mobile.rendering.sdk.scripts.JsScriptData;
import org.prebid.mobile.rendering.sdk.scripts.JsScriptRequester;
import org.prebid.mobile.rendering.sdk.scripts.JsScriptStorageImpl;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The manager with the real storage and the real bundled script. Only the network is replaced: the requester
 * records the downloads and never sends them.
 */
@RunWith(RobolectricTestRunner.class)
public class JSLibraryManagerStorageTest {

    private static final String LEGACY_OM_PATH = "PBMJSLibraries/omsdk.js";
    private static final String VERSIONED_OM_PATH = "PBMJSLibraries/omsdk-1.6.14.js";
    private static final String MRAID_PATH = JsScriptData.mraidData.getPath();

    private Context context;
    private SharedPreferences preferences;
    private JsScriptStorageImpl storage;
    private JsScriptRequester requester;
    private final List<Runnable> diskTasks = new ArrayList<>();

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        preferences = PreferenceManager.getDefaultSharedPreferences(context);
        storage = new JsScriptStorageImpl(context);
        requester = mock(JsScriptRequester.class);
    }

    @After
    public void tearDown() {
        preferences.edit().clear().commit();
        for (String path : new String[]{LEGACY_OM_PATH, VERSIONED_OM_PATH, MRAID_PATH}) {
            storage.getInnerFile(path).delete();
        }
    }

    @Test
    public void sdkUpgrade_withCachedMraidAndNoNetwork_loadsScriptsAndRemovesCachedOMSDKScripts() throws IOException {
        storeDownloadedFile(LEGACY_OM_PATH, "var a={serviceVersion:'1.3.5-iab2135'};");
        storeDownloadedFile(VERSIONED_OM_PATH, "var a={serviceVersion:'1.6.14-iab699'};");
        storeDownloadedFile(MRAID_PATH, "mraid");
        JSLibraryManager manager = createManager(new BundledOpenMeasurementScript(context)::load);

        assertFalse(manager.checkIfScriptsDownloadedAndStartDownloadingIfNot());
        runDiskTasks();

        assertTrue(manager.checkIfScriptsDownloadedAndStartDownloadingIfNot());
        assertEquals(new BundledOpenMeasurementScript(context).load(), manager.getOMSDKScript());
        assertEquals("mraid", manager.getMRAIDScript().trim());
        assertNotStored(LEGACY_OM_PATH);
        assertNotStored(VERSIONED_OM_PATH);
        assertTrue(isStored(MRAID_PATH));
        verifyNoInteractions(requester);
    }

    @Test
    public void freshInstall_downloadsOnlyMraid() {
        JSLibraryManager manager = createManager(new BundledOpenMeasurementScript(context)::load);

        manager.checkIfScriptsDownloadedAndStartDownloadingIfNot();
        runDiskTasks();

        ArgumentCaptor<DownloadListenerCreator> listenerCreator = ArgumentCaptor.forClass(DownloadListenerCreator.class);
        verify(requester).download(any(File.class), eq(JsScriptData.mraidData), listenerCreator.capture());
        verifyNoMoreInteractions(requester);
        assertNotNull(BundledOpenMeasurementScript.findServiceVersion(manager.getOMSDKScript()));

        // No network: the download fails, which also ends it for the next tests.
        listenerCreator.getValue().create(MRAID_PATH).onFileDownloadError("No network");
        assertFalse(manager.checkIfScriptsDownloadedAndStartDownloadingIfNot());
    }

    @Test
    public void bundledScriptMissing_keepsCachedOMSDKScriptAndLoadsMraid() throws IOException {
        assertBundledScriptUnusableKeepsCachedScript(() -> {
            throw new FileNotFoundException(BundledOpenMeasurementScript.ASSET_PATH);
        });
    }

    @Test
    public void bundledScriptEmpty_keepsCachedOMSDKScriptAndLoadsMraid() throws IOException {
        assertBundledScriptUnusableKeepsCachedScript(() -> new ByteArrayInputStream(new byte[0]));
    }

    @Test
    public void bundledScriptMismatched_keepsCachedOMSDKScriptAndLoadsMraid() throws IOException {
        assertBundledScriptUnusableKeepsCachedScript(() -> new ByteArrayInputStream(
                "var a={serviceVersion:'1.6.13-iab688'};".getBytes(StandardCharsets.UTF_8)
        ));
    }

    private void assertBundledScriptUnusableKeepsCachedScript(BundledOpenMeasurementScript.Source source)
            throws IOException {
        storeDownloadedFile(LEGACY_OM_PATH, "var a={serviceVersion:'1.3.5-iab2135'};");
        storeDownloadedFile(MRAID_PATH, "mraid");
        JSLibraryManager manager = createManager(new BundledOpenMeasurementScript(source, Omid.getVersion())::load);

        manager.checkIfScriptsDownloadedAndStartDownloadingIfNot();
        runDiskTasks();

        assertTrue(manager.checkIfScriptsDownloadedAndStartDownloadingIfNot());
        assertEquals("", manager.getOMSDKScript());
        assertEquals("mraid", manager.getMRAIDScript().trim());
        assertTrue(isStored(LEGACY_OM_PATH));
        verifyNoInteractions(requester);
    }

    private JSLibraryManager createManager(JSLibraryManager.BundledScriptLoader bundledScriptLoader) {
        return new JSLibraryManager(
                () -> new JsScriptsDownloader(storage, requester),
                bundledScriptLoader,
                diskTasks::add
        );
    }

    private void runDiskTasks() {
        List<Runnable> tasks = new ArrayList<>(diskTasks);
        diskTasks.clear();
        for (Runnable task : tasks) {
            task.run();
        }
    }

    private void storeDownloadedFile(String path, String content) throws IOException {
        File file = storage.getInnerFile(path);
        storage.createParentFolders(file);
        try (FileWriter writer = new FileWriter(file)) {
            writer.write(content);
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
