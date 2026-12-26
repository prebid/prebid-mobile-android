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

package org.prebid.mobile.rendering.bidding.loader;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;

import org.json.JSONObject;
import org.prebid.mobile.LogUtil;
import org.prebid.mobile.PrebidEventDelegate;
import org.prebid.mobile.PrebidMobile;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.data.FetchDemandResult;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.rendering.bidding.data.bid.BidResponse;
import org.prebid.mobile.rendering.bidding.listeners.BidRequesterListener;
import org.prebid.mobile.rendering.networking.BaseNetworkTask;
import org.prebid.mobile.rendering.networking.ResponseHandler;
import org.prebid.mobile.rendering.networking.modelcontrollers.BidRequester;
import org.prebid.mobile.rendering.networking.parameters.AdRequestInput;
import org.prebid.mobile.rendering.sdk.InitializationNotifier;
import org.prebid.mobile.rendering.utils.helpers.RefreshTimerTask;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.lang.Math.max;

public class BidLoader {

    private final static String TAG = BidLoader.class.getSimpleName();

    private final static String TMAX_REQUEST_KEY = "tmaxrequest";
    private static boolean sTimeoutHasChanged = false;

    /**
     * Time on top of the connect and read timeouts before a bid request that has not finished is
     * reported as a timeout. Covers building the request, the DNS lookup (no timeout of its own)
     * and handing the result to the main thread.
     */
    private final static int REQUEST_DEADLINE_MARGIN_MILLIS = 1000;

    private AdUnitConfiguration adConfiguration;
    private BidRequester bidRequester;
    private AtomicBoolean currentlyLoading;

    private BidRequesterListener requestListener;
    private BidRefreshListener bidRefreshListener;
    private boolean isRefreshStopped;

    private final Handler requestDeadlineHandler = new Handler(Looper.getMainLooper());
    private final Runnable requestDeadlineTask = this::onRequestDeadline;
    private int requestDeadlineMillis;

    private final ResponseHandler responseHandler = new ResponseHandler() {
        @Override
        public void onResponse(BaseNetworkTask.GetUrlResult response) {
            if (!finishRequest()) {
                return;
            }
            BidResponse bidResponse = new BidResponse(response.responseString, adConfiguration);
            if (bidResponse.hasParseError()) {
                failedToLoadBid(new AdException(AdException.FAILED_TO_PARSE_RESPONSE, bidResponse.getParseError()));
                return;
            }
            if (bidResponse.isFilteringUncachedBids()) {
                int removedBids = bidResponse.getBidsWithoutSuccessfulCacheCount();
                if (removedBids > 0) {
                    LogUtil.warning(TAG, "Ignored " + removedBids + " bids without successful Prebid Cache entries.");
                }
                if (bidResponse.isTopBidFiltered()) {
                    LogUtil.warning(TAG, "Top bid was filtered for a failed Prebid Cache entry; promoted the next best cached bid.");
                }
                if (bidResponse.getWinningBid() == null) {
                    String errorMessage = removedBids > 0 && bidResponse.getSeatbids().isEmpty()
                            ? FetchDemandResult.NO_CACHED_BIDS_MESSAGE
                            : FetchDemandResult.NO_BIDS_MESSAGE;
                    failedToLoadBid(new AdException(
                            AdException.NO_BIDS,
                            errorMessage
                    ));
                    callEventDelegate(bidResponse);
                    return;
                }
            }
            checkTmax(response, bidResponse);
            if (requestListener != null) {
                setupRefreshTimer();
                requestListener.onFetchCompleted(bidResponse);
            } else {
                cancelRefresh();
            }
            callEventDelegate(bidResponse);
        }

        @Override
        public void onError(
                String msg,
                long responseTime
        ) {
            if (!finishRequest()) {
                return;
            }
            failedToLoadBid(new AdException(AdException.FAILED_TO_LOAD_BIDS, msg));
        }

        @Override
        public void onErrorWithException(
                Exception e,
                long responseTime
        ) {
            if (!finishRequest()) {
                return;
            }
            if (e instanceof AdException) {
                failedToLoadBid((AdException) e);
            } else {
                failedToLoadBid(new AdException(AdException.FAILED_TO_LOAD_BIDS, e.getMessage()));
            }
        }
    };

    private final RefreshTimerTask refreshTimerTask = new RefreshTimerTask(() -> {
        if (adConfiguration == null) {
            LogUtil.error(TAG, "handleRefresh(): Failure. AdConfiguration is null");
            return;
        }

        if (bidRefreshListener == null) {
            LogUtil.error(TAG, "RefreshListener is null. No refresh or load will be performed.");
            return;
        }

        if (!bidRefreshListener.canPerformRefresh()) {
            LogUtil.debug(TAG, "handleRefresh(): Loading skipped, rescheduling timer. View is not visible.");
            setupRefreshTimer();
            return;
        }

        LogUtil.debug(TAG, "refresh triggered: load() being called ");
        load();
    });

    public BidLoader(AdUnitConfiguration adConfiguration, BidRequesterListener requestListener) {
        this.adConfiguration = adConfiguration;
        this.requestListener = requestListener;
        currentlyLoading = new AtomicBoolean();
    }

    public void setBidRefreshListener(BidRefreshListener bidRefreshListener) {
        this.bidRefreshListener = bidRefreshListener;
    }

    public void load() {
        if (requestListener == null) {
            LogUtil.error(TAG, "Listener is null");
            return;
        }
        if (adConfiguration == null) {
            LogUtil.error(TAG, "No ad request configuration to load");
            return;
        }

        // The refresh timer never calls load() while refresh is stopped, so this is a load
        // requested by the app. As before, it re-enables auto refresh, also when a request is
        // already in flight: that request's response then schedules the next refresh.
        isRefreshStopped = false;

        // If currentlyLoading == false, set it to true and return true; else return false
        // If compareAndSet returns false, it means currentlyLoading was already true and therefore we should skip loading
        if (!currentlyLoading.compareAndSet(false, true)) {
            LogUtil.error(TAG, "Previous load is in progress. Load() ignored.");
            return;
        }

        if (!PrebidMobile.isSdkInitialized()) {
            String reason = InitializationNotifier.isInitializationInProgress()
                    ? "Initialization is still in progress."
                    : "Call PrebidMobile.initializeSdk() first.";
            failedToLoadBid(new AdException(
                    AdException.FAILED_TO_LOAD_BIDS,
                    FetchDemandResult.SDK_NOT_INITIALIZED_MESSAGE + " " + reason
                            + " Wait for SdkInitializationListener.onInitializationComplete() before loading."
            ));
            return;
        }

        sendBidRequest(adConfiguration);
    }

    public void setupRefreshTimer() {
        LogUtil.debug(TAG, "Schedule refresh timer");

        boolean isRefreshAvailable = adConfiguration != null && adConfiguration.isAdType(AdFormat.BANNER);
        if (!isRefreshAvailable) {
            return;
        }

        if (isRefreshStopped) {
            LogUtil.debug(TAG, "setupRefreshTimer(): refresh is stopped. Skipping refresh timer initialization");
            return;
        }

        int refreshTimeMillis = adConfiguration.getAutoRefreshDelay();
        //for user or server values <= 0, no refreshtask should be created.
        //for such invalid values, refreshTimeMillis has been set to Integer.MAX_VALUE already.
        //So, check it against it to stop it from creating a refreshtask

        if (refreshTimeMillis == Integer.MAX_VALUE || refreshTimeMillis <= 0) {
            LogUtil.debug(TAG, "setupRefreshTimer(): refreshTimeMillis is: "
                    + refreshTimeMillis + ". Skipping refresh timer initialization");
            return;
        }

        int reloadTime = max(refreshTimeMillis, 1000);

        refreshTimerTask.scheduleRefreshTask(reloadTime);
    }

    public void cancelRefresh() {
        LogUtil.debug(TAG, "Cancel refresh timer");
        refreshTimerTask.cancelRefreshTimer();
    }

    /**
     * Stops auto refresh until {@link #resumeRefresh()} or the next {@link #load()}.
     * Unlike {@link #cancelRefresh()}, a response that is still in flight does not schedule a new refresh.
     */
    public void stopRefresh() {
        isRefreshStopped = true;
        cancelRefresh();
    }

    /**
     * Resumes auto refresh stopped by {@link #stopRefresh()}.
     */
    public void resumeRefresh() {
        isRefreshStopped = false;
        setupRefreshTimer();
    }

    /**
     * Whether a bid request is in flight: its response or error has not been delivered yet.
     */
    public boolean isLoading() {
        return currentlyLoading.get();
    }

    public void destroy() {
        cancelRefresh();
        refreshTimerTask.destroy();
        requestDeadlineHandler.removeCallbacks(requestDeadlineTask);

        if (bidRequester != null) {
            bidRequester.destroy();
        }
        // The request in flight, if any, is cancelled and never finishes.
        currentlyLoading.set(false);
        requestListener = null;
        bidRefreshListener = null;
    }

    private void sendBidRequest(AdUnitConfiguration config) {
        currentlyLoading.set(true);
        if (bidRequester == null) {
            bidRequester = new BidRequester(config, new AdRequestInput(), responseHandler);
        }
        requestDeadlineMillis = getRequestDeadlineMillis();
        requestDeadlineHandler.removeCallbacks(requestDeadlineTask);
        requestDeadlineHandler.postDelayed(requestDeadlineTask, requestDeadlineMillis);
        bidRequester.startAdRequest();
    }

    /**
     * The longest a bid request can take on its connect and read timeouts, plus a margin. Past it
     * the request is cancelled and reported as a timeout, so the listener is always called.
     */
    @VisibleForTesting
    static int getRequestDeadlineMillis() {
        return PrebidMobile.getTimeoutMillis() + BaseNetworkTask.getReadTimeoutMillis() + REQUEST_DEADLINE_MARGIN_MILLIS;
    }

    /**
     * Ends the request in flight. Returns false if there is none: the deadline already reported
     * it as a timeout, so its late result must be dropped.
     */
    private boolean finishRequest() {
        requestDeadlineHandler.removeCallbacks(requestDeadlineTask);
        if (!currentlyLoading.compareAndSet(true, false)) {
            LogUtil.debug(TAG, "Ignoring the result of a bid request that is no longer in progress.");
            return false;
        }
        return true;
    }

    private void onRequestDeadline() {
        if (!currentlyLoading.compareAndSet(true, false)) {
            return;
        }
        // Drops the request's callback; the next load creates a new requester.
        if (bidRequester != null) {
            bidRequester.destroy();
            bidRequester = null;
        }
        failedToLoadBid(new AdException(
                AdException.FAILED_TO_LOAD_BIDS,
                "Timeout: the bid request did not finish within " + requestDeadlineMillis + " ms."
        ));
    }

    private void failedToLoadBid(AdException exception) {
        LogUtil.error(TAG, exception.getMessage());
        currentlyLoading.set(false);

        if (requestListener == null) {
            LogUtil.warning(TAG, "onFailedToLoad: Listener is null.");
            cancelRefresh();
            return;
        }

        setupRefreshTimer();
        requestListener.onError(exception);
    }

    private void checkTmax(
            BaseNetworkTask.GetUrlResult response,
            BidResponse parsedResponse
    ) {
        Map<String, Object> extMap = parsedResponse.getExt().getMap();
        if (!sTimeoutHasChanged && extMap.containsKey(TMAX_REQUEST_KEY)) {
            int tmaxRequest = (int) extMap.get(TMAX_REQUEST_KEY);
            // adding 200ms as safe time
            int timeout = (int) Math.min(response.responseTime + tmaxRequest + 200, BaseNetworkTask.TIMEOUT_DEFAULT);
            PrebidMobile.setTimeoutMillis(timeout);
            sTimeoutHasChanged = true;
        }
    }

    private void callEventDelegate(BidResponse response) {
        PrebidEventDelegate eventDelegate = PrebidMobile.getEventDelegate();
        if (eventDelegate == null) return;

        // Read now: a later request timeout replaces the requester.
        JSONObject request = bidRequester != null ? bidRequester.getBuiltRequest() : new JSONObject();
        new Thread(() -> eventDelegate.onBidResponse(request, response.getResponseJson())).start();
    }

    public interface BidRefreshListener {

        boolean canPerformRefresh();

    }

}
