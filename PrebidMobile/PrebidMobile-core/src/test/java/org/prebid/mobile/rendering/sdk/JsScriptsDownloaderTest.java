package org.prebid.mobile.rendering.sdk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.only;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.prebid.mobile.rendering.loading.FileDownloadListener;
import org.prebid.mobile.rendering.sdk.scripts.DownloadListenerCreator;
import org.prebid.mobile.rendering.sdk.scripts.JsScriptData;
import org.prebid.mobile.rendering.sdk.scripts.JsScriptRequester;
import org.prebid.mobile.rendering.sdk.scripts.JsScriptStorage;

import java.io.File;

public class JsScriptsDownloaderTest {

    private AutoCloseable mockManager;

    @Mock
    private JsScriptStorage mockStorage;
    @Mock
    private JsScriptRequester mockRequester;
    @Mock
    private FileDownloadListener fileDownloadListener;
    @Mock
    private File mockFile;

    private final DownloadListenerCreator mockDownloadListenerCreator = filePath -> fileDownloadListener;

    private JsScriptsDownloader downloader;

    @Before
    public void setUp() throws Exception {
        mockManager = MockitoAnnotations.openMocks(this);

        downloader = new JsScriptsDownloader(
                mockStorage,
                mockRequester
        );
    }

    @After
    public void cleanUp() throws Exception {
        mockManager.close();
    }

    @Test
    public void checkPathsAndSkippingDownloadingIfFileIsAlreadyDownloaded() {
        when(
                mockStorage.getInnerFile(any())
        ).thenReturn(mockFile);

        when(
                mockStorage.isFileAlreadyDownloaded(any(), any())
        ).thenReturn(true);


        downloader.downloadScripts(mockDownloadListenerCreator);


        verify(mockStorage).getInnerFile("PBMJSLibraries/mraid.js");
        verify(mockStorage).isFileAlreadyDownloaded(
                mockFile,
                "PBMJSLibraries/mraid.js"
        );

        verify(mockStorage, never()).createParentFolders(any());
        verify(mockStorage, never()).removeCachedOpenMeasurementScripts();
        verify(mockRequester, never()).download(any(), any(), any());
    }

    @Test
    public void checkDownloading_requestsOnlyMraid() {
        when(
                mockStorage.getInnerFile(any())
        ).thenReturn(mockFile);
        when(
                mockStorage.isFileAlreadyDownloaded(any(), any())
        ).thenReturn(false);


        downloader.downloadScripts(mockDownloadListenerCreator);


        verify(mockStorage, atLeastOnce()).getInnerFile("PBMJSLibraries/mraid.js");
        verify(mockStorage).isFileAlreadyDownloaded(
                mockFile,
                "PBMJSLibraries/mraid.js"
        );
        verify(mockStorage, never()).getInnerFile(argThat(path -> path.contains("omsdk")));

        ArgumentCaptor<JsScriptData> requested = ArgumentCaptor.forClass(JsScriptData.class);
        verify(mockRequester).download(eq(mockFile), requested.capture(), eq(mockDownloadListenerCreator));
        assertEquals(JsScriptData.mraidData, requested.getValue());
        verify(mockStorage, never()).removeCachedOpenMeasurementScripts();

        // The mocked download never ends, and the downloads in progress are shared, so end it for the next tests.
        new JsScriptsDownloader.ScriptDownloadListener(JsScriptData.mraidData.getPath(), mockStorage)
                .onFileDownloadError("Not sent");
    }

    @Test
    public void areScriptsDownloadedAlready_dependsOnlyOnMraid() {
        when(mockStorage.getInnerFile(any())).thenReturn(mockFile);
        when(mockStorage.isFileAlreadyDownloaded(mockFile, "PBMJSLibraries/mraid.js")).thenReturn(true);

        assertTrue(downloader.areScriptsDownloadedAlready());
    }

    @Test
    public void removeCachedOpenMeasurementScripts_delegatesToStorage() {
        downloader.removeCachedOpenMeasurementScripts();

        verify(mockStorage, only()).removeCachedOpenMeasurementScripts();
    }

    @Test
    public void checkScriptsDownloadListener_success() {
        String testPath = "test/path.txt";
        JsScriptsDownloader.ScriptDownloadListener downloadListener = new JsScriptsDownloader.ScriptDownloadListener(testPath, mockStorage);
        downloadListener.onFileDownloaded(testPath);

        verify(mockStorage, only()).markFileAsDownloadedCompletely(testPath);

        verify(mockStorage, never()).fileDownloadingFailed(any());
    }

    @Test
    public void checkScriptsDownloadListener_failure() {
        String testPath = "test/path.txt";
        JsScriptsDownloader.ScriptDownloadListener downloadListener = new JsScriptsDownloader.ScriptDownloadListener(testPath, mockStorage);
        downloadListener.onFileDownloadError("Error");

        verify(mockStorage, only()).fileDownloadingFailed(testPath);

        verify(mockStorage, never()).markFileAsDownloadedCompletely(any());
    }

}