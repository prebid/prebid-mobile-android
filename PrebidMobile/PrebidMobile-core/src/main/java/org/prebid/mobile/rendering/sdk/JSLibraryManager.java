/*
 *    Copyright 2018-2021 Prebid.org, Inc.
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

import org.prebid.mobile.LogUtil;
import org.prebid.mobile.rendering.sdk.scripts.JsScriptData;

import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Provides the JS scripts needed for the Prebid SDK: the OM SDK service script, which ships with the SDK,
 * and mraid.js, which is downloaded once and stored.
 * Top level class for working with JS scripts.
 * <p>
 * Every disk access runs on a background thread, so the methods can be called from the main thread.
 */
public class JSLibraryManager {

    private static final String TAG = "JSLibraryManager";

    private static JSLibraryManager sInstance;

    private volatile String MRAIDscript = "";
    private volatile String OMSDKscirpt = "";
    /**
     * Whether the bundled OM SDK script was read, whether or not it could be used. Ads don't wait for a script
     * that can't be used: they show without Open Measurement.
     */
    private volatile boolean bundledOMSDKScriptRead = false;
    /**
     * Used only on {@link #diskExecutor}.
     */
    private boolean cachedOMSDKScriptsRemoved = false;
    private final DownloaderFactory downloaderFactory;
    private final BundledScriptLoader bundledOMSDKScriptLoader;
    /**
     * Used only on {@link #diskExecutor}, see {@link #getDownloader()}.
     */
    @Nullable
    private JsScriptsDownloader scriptsDownloader;
    /**
     * Runs one task at a time, in order.
     */
    private final Executor diskExecutor;

    private JSLibraryManager(Context context) {
        Context applicationContext = context.getApplicationContext();
        Context storageContext = applicationContext != null ? applicationContext : context;
        downloaderFactory = () -> JsScriptsDownloader.createDownloader(storageContext);
        bundledOMSDKScriptLoader = () -> new BundledOpenMeasurementScript(storageContext).load();
        diskExecutor = createDiskExecutor();
    }

    @VisibleForTesting
    JSLibraryManager(
            DownloaderFactory downloaderFactory,
            BundledScriptLoader bundledOMSDKScriptLoader,
            Executor diskExecutor
    ) {
        this.downloaderFactory = downloaderFactory;
        this.bundledOMSDKScriptLoader = bundledOMSDKScriptLoader;
        this.diskExecutor = diskExecutor;
    }

    public static JSLibraryManager getInstance(Context context) {
        if (sInstance == null) {
            synchronized (JSLibraryManager.class) {
                if (sInstance == null) {
                    sInstance = new JSLibraryManager(context);
                }
            }
        }
        return sInstance;
    }

    /**
     * @return true if the scripts are loaded. Otherwise, starts reading them from the disk,
     * or downloading mraid.js if it is not there, and returns false.
     */
    public boolean checkIfScriptsDownloadedAndStartDownloadingIfNot() {
        if (areScriptsLoaded()) {
            return true;
        }

        // Queued duplicates are harmless: they return once the scripts are loaded,
        // and JsScriptsDownloader skips a file that is downloading or downloaded.
        runOnDiskThread(() -> {
            if (areScriptsLoaded()) {
                return;
            }

            JsScriptsDownloader downloader = loadBundledScriptAndGetDownloader();
            if (downloader.areScriptsDownloadedAlready()) {
                readScripts(downloader);
                return;
            }

            downloader.downloadScripts(
                    (path) -> new JsScriptsDownloader.ScriptDownloadListener(path, downloader.storage)
            );
        });
        return false;
    }

    public void startScriptReadingTask() {
        if (areScriptsLoaded()) {
            return;
        }

        runOnDiskThread(() -> {
            if (areScriptsLoaded()) {
                return;
            }

            JsScriptsDownloader downloader = loadBundledScriptAndGetDownloader();
            if (downloader.areScriptsDownloadedAlready()) {
                readScripts(downloader);
            }
        });
    }

    public String getMRAIDScript() {
        return MRAIDscript;
    }

    /**
     * @return the OM SDK service script, or an empty string if it isn't loaded or the bundled one can't be used.
     */
    public String getOMSDKScript() {
        return OMSDKscirpt;
    }

    private boolean areScriptsLoaded() {
        return bundledOMSDKScriptRead && !MRAIDscript.isEmpty();
    }

    private JsScriptsDownloader loadBundledScriptAndGetDownloader() {
        loadBundledOMSDKScript();
        JsScriptsDownloader downloader = getDownloader();
        removeCachedOMSDKScripts(downloader);
        return downloader;
    }

    private void loadBundledOMSDKScript() {
        if (bundledOMSDKScriptRead) {
            return;
        }

        String script = null;
        try {
            script = bundledOMSDKScriptLoader.load();
        } catch (Throwable throwable) {
            LogUtil.error(TAG, "Can't load the bundled OM SDK service script", throwable);
        }
        if (script != null) {
            OMSDKscirpt = script;
        } else {
            LogUtil.error(TAG, "Ads are shown without Open Measurement");
        }
        bundledOMSDKScriptRead = true;
    }

    /**
     * Earlier SDK versions downloaded the OM SDK script. Those copies are deleted once the bundled script is known
     * to work, and kept otherwise.
     */
    private void removeCachedOMSDKScripts(JsScriptsDownloader downloader) {
        if (cachedOMSDKScriptsRemoved || OMSDKscirpt.isEmpty()) {
            return;
        }

        cachedOMSDKScriptsRemoved = true;
        try {
            downloader.removeCachedOpenMeasurementScripts();
        } catch (Throwable throwable) {
            LogUtil.error(TAG, "Can't remove the cached OM SDK scripts", throwable);
        }
    }

    /**
     * Creating the downloader reads the disk (Context.getFilesDir()). If it fails,
     * the next task tries again.
     */
    private JsScriptsDownloader getDownloader() {
        if (scriptsDownloader == null) {
            scriptsDownloader = downloaderFactory.create();
        }
        return scriptsDownloader;
    }

    private void readScripts(JsScriptsDownloader downloader) {
        String mraidScript = downloader.readFile(JsScriptData.mraidData);
        if (mraidScript == null) {
            LogUtil.error(TAG, "Can't read JS scripts");
            return;
        }

        MRAIDscript = mraidScript;
    }

    private void runOnDiskThread(Runnable task) {
        diskExecutor.execute(() -> {
            try {
                task.run();
            } catch (Throwable throwable) {
                LogUtil.error(TAG, "Can't load JS scripts", throwable);
            }
        });
    }

    private static Executor createDiskExecutor() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                1,
                1,
                30,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>()
        );
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    @VisibleForTesting
    interface DownloaderFactory {

        JsScriptsDownloader create();

    }

    @VisibleForTesting
    interface BundledScriptLoader {

        /**
         * @return the script, or null if it can't be used.
         */
        @Nullable
        String load();

    }

}
