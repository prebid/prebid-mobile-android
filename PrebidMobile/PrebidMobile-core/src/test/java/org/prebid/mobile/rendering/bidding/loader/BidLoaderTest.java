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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.prebid.mobile.PrebidEventDelegate;
import org.prebid.mobile.PrebidMobile;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.data.FetchDemandResult;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.reflection.Reflection;
import org.prebid.mobile.reflection.sdk.PrebidMobileReflection;
import org.prebid.mobile.rendering.bidding.data.bid.BidResponse;
import org.prebid.mobile.rendering.bidding.listeners.BidRequesterListener;
import org.prebid.mobile.rendering.networking.BaseNetworkTask;
import org.prebid.mobile.rendering.networking.ResponseHandler;
import org.prebid.mobile.rendering.networking.modelcontrollers.BidRequester;
import org.prebid.mobile.rendering.sdk.InitializationNotifier;
import org.prebid.mobile.rendering.sdk.PrebidContextHolder;
import org.prebid.mobile.rendering.utils.helpers.RefreshTimerTask;
import org.prebid.mobile.test.utils.ResourceUtils;
import org.prebid.mobile.test.utils.WhiteBox;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19)
public class BidLoaderTest {

    private BidLoader bidLoader;
    @Mock
    private AdUnitConfiguration mockAdConfiguration;
    @Mock
    private BidRequesterListener bidRequesterListener;
    @Mock
    private BidRequester mockRequester;
    @Mock
    private RefreshTimerTask mockTimerTask;

    @Before
    public void setup() {
        MockitoAnnotations.initMocks(this);

        when(mockAdConfiguration.isAdType(any(AdFormat.class))).thenReturn(true);
        when(mockAdConfiguration.getAutoRefreshDelay()).thenReturn(60000);
        bidLoader = createBidLoader(mockAdConfiguration, bidRequesterListener);
    }

    @After
    public void clean() {
        PrebidMobile.setFilterOutUncachedBids(false);
        PrebidMobile.setEventDelegate(null);
        // The fixtures carry tmaxrequest, which the real handler folds into these statics.
        WhiteBox.setStaticVariableTo(BidLoader.class, "sTimeoutHasChanged", false);
        WhiteBox.setStaticVariableTo(PrebidMobile.class, "timeoutMillis", 2_000);
        WhiteBox.setStaticVariableTo(PrebidMobile.class, "isTimeoutModified", false);
    }

    @Test
    public void whenLoadAndNoContext_NoStartAdRequestCall() {
        bidLoader = createBidLoader(null, bidRequesterListener);
        bidLoader.load();
        verify(mockRequester, never()).startAdRequest();
    }

    @Test
    public void whenLoadAndNoAdConfiguration_NoStartAdRequestCall() {
        PrebidContextHolder.clearContext();

        bidLoader = createBidLoader(mockAdConfiguration, bidRequesterListener);
        bidLoader.load();
        verify(mockRequester, never()).startAdRequest();
    }

    @Test
    public void whenLoadAndNoListener_NoStartAdRequestCall() {
        bidLoader = createBidLoader(mockAdConfiguration, null);
        bidLoader.load();
        verify(mockRequester, never()).startAdRequest();
    }

    @Test
    public void whenFreshLoadAndAdUnitConfigPassed_CallStartAdRequest() {
        PrebidMobileReflection.setFlagsThatSdkIsInitialized();

        bidLoader.load();
        verify(mockRequester).startAdRequest();
    }

    @Test
    public void whenFreshLoadButSdkIsNotInitialized_DoNotStartAdRequest() {
        PrebidMobileReflection.setFlagsThatSdkIsNotInitialized();

        bidLoader.load();
        verify(mockRequester, never()).startAdRequest();
    }

    @Test
    public void whenLoadAndSdkIsNotInitialized_CallSdkNotInitializedError() {
        PrebidMobileReflection.setFlagsThatSdkIsNotInitialized();

        bidLoader.load();

        assertErrorResult(FetchDemandResult.SDK_NOT_INITIALIZED);
        assertFalse(isLoading(bidLoader));
    }

    @Test
    public void whenLoadAndSdkInitializationInProgress_CallSdkNotInitializedError() {
        // The context is set at the start of initialization, before it completes.
        PrebidMobileReflection.setFlagsThatSdkIsNotInitialized();
        PrebidContextHolder.setContext(mock(Context.class));
        Reflection.setStaticVariableTo(InitializationNotifier.class, "initializationInProgress", true);

        try {
            bidLoader.load();
        } finally {
            PrebidMobileReflection.setFlagsThatSdkIsNotInitialized();
        }

        verify(mockRequester, never()).startAdRequest();
        assertErrorResult(FetchDemandResult.SDK_NOT_INITIALIZED);
    }

    @Test
    public void whenRequestDoesNotFinishBeforeDeadline_CancelRequestAndCallTimeoutError() {
        PrebidMobileReflection.setFlagsThatSdkIsInitialized();

        bidLoader.load();
        ShadowLooper.idleMainLooper(BidLoader.getRequestDeadlineMillis() - 1, TimeUnit.MILLISECONDS);
        verify(bidRequesterListener, never()).onError(any());

        ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS);

        verify(mockRequester).destroy();
        assertErrorResult(FetchDemandResult.TIMEOUT);
        assertFalse(isLoading(bidLoader));
    }

    @Test
    public void whenResponseArrivesAfterDeadline_IgnoreResponse() throws Exception {
        PrebidMobileReflection.setFlagsThatSdkIsInitialized();
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");

        bidLoader.load();
        ShadowLooper.idleMainLooper(BidLoader.getRequestDeadlineMillis(), TimeUnit.MILLISECONDS);
        responseHandler.onResponse(successfulResponse());
        responseHandler.onError("Late error", 0);

        verify(bidRequesterListener, times(1)).onError(any());
        verify(bidRequesterListener, never()).onFetchCompleted(any());
    }

    @Test
    public void whenResponseArrivesBeforeDeadline_DeadlineDoesNotFire() throws Exception {
        PrebidMobileReflection.setFlagsThatSdkIsInitialized();
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");

        bidLoader.load();
        responseHandler.onResponse(successfulResponse());
        ShadowLooper.idleMainLooper(BidLoader.getRequestDeadlineMillis(), TimeUnit.MILLISECONDS);

        verify(bidRequesterListener).onFetchCompleted(any());
        verify(bidRequesterListener, never()).onError(any());
        verify(mockRequester, never()).destroy();
    }

    @Test
    public void whenDestroyedWhileLoading_DeadlineDoesNotFire() {
        PrebidMobileReflection.setFlagsThatSdkIsInitialized();

        bidLoader.load();
        bidLoader.destroy();
        ShadowLooper.idleMainLooper(BidLoader.getRequestDeadlineMillis(), TimeUnit.MILLISECONDS);

        verify(bidRequesterListener, never()).onError(any());
    }

    @Test
    public void whenDestroyedWhileLoading_NoLongerLoading() {
        startRequest(bidLoader);
        assertTrue(bidLoader.isLoading());

        bidLoader.destroy();

        assertFalse(bidLoader.isLoading());
    }

    @Test
    public void whenLoadAndCurrentlyLoading_NoStartAdRequestCall() {
        WhiteBox.setInternalState(bidLoader, "currentlyLoading", new AtomicBoolean(true));
        bidLoader.load();
        verify(mockRequester, never()).startAdRequest();
    }

    @Test
    public void whenDestroy_RequesterAndTimerTaskDestroyed() throws IllegalAccessException {
        WhiteBox.field(BidLoader.class, "bidRequester").set(bidLoader, mockRequester);
        bidLoader.destroy();
        verify(mockRequester).destroy();
        verify(mockTimerTask).cancelRefreshTimer();
        verify(mockTimerTask).destroy();
    }

    @Test
    public void whenCancelRefresh_CancelRefreshTimerTask() {
        bidLoader.cancelRefresh();
        verify(mockTimerTask).cancelRefreshTimer();
    }

    @Test
    public void whenSetupRefreshTimer_ScheduleRefreshTask() {
        bidLoader.setupRefreshTimer();
        verify(mockTimerTask).scheduleRefreshTask(60000);
    }

    @Test
    public void whenStopRefresh_CancelRefreshTimerTaskAndDoNotScheduleAgain() {
        bidLoader.stopRefresh();
        verify(mockTimerTask).cancelRefreshTimer();

        bidLoader.setupRefreshTimer();
        verify(mockTimerTask, never()).scheduleRefreshTask(anyInt());
    }

    @Test
    public void whenStopRefreshDuringRequest_ResponseStillDeliveredButDoesNotScheduleRefresh() throws Exception {
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        BaseNetworkTask.GetUrlResult responseResult = new BaseNetworkTask.GetUrlResult();
        responseResult.responseString = ResourceUtils.convertResourceToString("BidResponseTest/keywords_all_with_cache_id.json");
        startRequest(bidLoader);

        bidLoader.stopRefresh();
        responseHandler.onResponse(responseResult);

        verify(bidRequesterListener).onFetchCompleted(any());
        verify(mockTimerTask, never()).scheduleRefreshTask(anyInt());
    }

    @Test
    public void whenStopRefreshDuringRequest_ErrorStillDeliveredButDoesNotScheduleRefresh() {
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        startRequest(bidLoader);

        bidLoader.stopRefresh();
        responseHandler.onError("error", 0);

        verify(bidRequesterListener).onError(any());
        verify(mockTimerTask, never()).scheduleRefreshTask(anyInt());
    }

    @Test
    public void whenResumeRefresh_ScheduleRefreshTask() {
        bidLoader.stopRefresh();
        bidLoader.resumeRefresh();
        verify(mockTimerTask).scheduleRefreshTask(60000);
    }

    @Test
    public void whenLoadAfterStopRefresh_RefreshIsEnabledAgain() {
        PrebidMobileReflection.setFlagsThatSdkIsInitialized();
        bidLoader.stopRefresh();

        bidLoader.load();
        bidLoader.setupRefreshTimer();

        verify(mockTimerTask).scheduleRefreshTask(60000);
    }

    @Test
    public void whenLoadAfterStopRefreshDuringRequest_ResponseSchedulesRefresh() throws Exception {
        PrebidMobileReflection.setFlagsThatSdkIsInitialized();
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        bidLoader.load();

        bidLoader.stopRefresh();
        bidLoader.load();
        responseHandler.onResponse(successfulResponse());

        verify(mockRequester, times(1)).startAdRequest();
        verify(bidRequesterListener).onFetchCompleted(any());
        verify(mockTimerTask).scheduleRefreshTask(60000);
    }

    @Test
    public void responseHandler_callEventHandlerOnSuccess() throws JSONException {
        AdUnitConfiguration config = new AdUnitConfiguration();
        BidLoader bidLoader = new BidLoader(null, null);
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        Reflection.setVariableTo(bidLoader, "adConfiguration", config);
        Reflection.setVariableTo(bidLoader, "bidRequester", mockRequester);
        startRequest(bidLoader);

        String responseString = ResourceUtils.convertResourceToString("PrebidServerOneBidFromRubiconResponse.json");
        JSONObject testRequest = new JSONObject("{\"test\":\"test\"}");
        JSONObject testResponse = new JSONObject(responseString);
        when(mockRequester.getBuiltRequest()).thenReturn(testRequest);

        PrebidEventDelegate mockEventDelegate = mock(PrebidEventDelegate.class);
        PrebidMobile.setEventDelegate(mockEventDelegate);

        BaseNetworkTask.GetUrlResult responseResult = new BaseNetworkTask.GetUrlResult();
        responseResult.responseString = responseString;
        responseHandler.onResponse(responseResult);

        ArgumentCaptor<JSONObject> requestCaptor = ArgumentCaptor.forClass(JSONObject.class);
        ArgumentCaptor<JSONObject> responseCaptor = ArgumentCaptor.forClass(JSONObject.class);
        // wait (up to 1000 ms) for async call from background thread to call the mock
        verify(mockEventDelegate, timeout(1000))
                .onBidResponse(requestCaptor.capture(), responseCaptor.capture());
        String request = requestCaptor.getValue().toString();
        assertEquals(testRequest.toString(), request);
        String response = responseCaptor.getValue().toString();
        assertEquals(testResponse.toString(), response);
    }

    @Test
    public void responseHandler_filterUncachedBidsAndNoCachedBids_callNoCachedBidsError() throws Exception {
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        startRequest(bidLoader);
        String responseString = removePrebidCache(
                ResourceUtils.convertResourceToString("BidResponseTest/keywords_all_with_cache_id.json")
        );
        when(mockAdConfiguration.isOriginalAdUnit()).thenReturn(true);
        PrebidMobile.setFilterOutUncachedBids(true);

        BaseNetworkTask.GetUrlResult responseResult = new BaseNetworkTask.GetUrlResult();
        responseResult.responseString = responseString;
        responseHandler.onResponse(responseResult);

        ArgumentCaptor<AdException> exceptionCaptor = ArgumentCaptor.forClass(AdException.class);
        verify(bidRequesterListener).onError(exceptionCaptor.capture());
        assertEquals(
                FetchDemandResult.NO_CACHED_BIDS,
                FetchDemandResult.parseErrorMessage(exceptionCaptor.getValue().getMessage())
        );
        verify(bidRequesterListener, never()).onFetchCompleted(any());
    }

    @Test
    public void responseHandler_filterUncachedBidsAndNoCachedBids_callEventDelegateWithRawResponse() throws Exception {
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        startRequest(bidLoader);
        String responseString = removePrebidCache(
                ResourceUtils.convertResourceToString("BidResponseTest/keywords_all_with_cache_id.json")
        );
        when(mockAdConfiguration.isOriginalAdUnit()).thenReturn(true);
        when(mockRequester.getBuiltRequest()).thenReturn(new JSONObject("{\"test\":\"test\"}"));
        PrebidEventDelegate mockEventDelegate = mock(PrebidEventDelegate.class);
        PrebidMobile.setEventDelegate(mockEventDelegate);
        PrebidMobile.setFilterOutUncachedBids(true);

        BaseNetworkTask.GetUrlResult responseResult = new BaseNetworkTask.GetUrlResult();
        responseResult.responseString = responseString;
        responseHandler.onResponse(responseResult);

        // The delegate still receives the server response even though every bid was filtered out.
        ArgumentCaptor<JSONObject> responseCaptor = ArgumentCaptor.forClass(JSONObject.class);
        verify(mockEventDelegate, timeout(1000)).onBidResponse(any(), responseCaptor.capture());
        assertEquals(new JSONObject(responseString).toString(), responseCaptor.getValue().toString());
    }

    @Test
    public void responseHandler_filterUncachedBidsAndNoBids_callNoBidsError() throws Exception {
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        startRequest(bidLoader);
        String responseString = ResourceUtils.convertResourceToString("bidding_response_no_bids_obj.json");
        when(mockAdConfiguration.isOriginalAdUnit()).thenReturn(true);
        PrebidMobile.setFilterOutUncachedBids(true);

        BaseNetworkTask.GetUrlResult responseResult = new BaseNetworkTask.GetUrlResult();
        responseResult.responseString = responseString;
        responseHandler.onResponse(responseResult);

        ArgumentCaptor<AdException> exceptionCaptor = ArgumentCaptor.forClass(AdException.class);
        verify(bidRequesterListener).onError(exceptionCaptor.capture());
        assertEquals(
                FetchDemandResult.NO_BIDS,
                FetchDemandResult.parseErrorMessage(exceptionCaptor.getValue().getMessage())
        );
        verify(bidRequesterListener, never()).onFetchCompleted(any());
    }

    @Test
    public void responseHandler_filterUncachedBidsDisabledAndUncachedBid_callSuccess() throws Exception {
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        startRequest(bidLoader);
        String responseString = removePrebidCache(
                ResourceUtils.convertResourceToString("BidResponseTest/keywords_all_with_cache_id.json")
        );

        BaseNetworkTask.GetUrlResult responseResult = new BaseNetworkTask.GetUrlResult();
        responseResult.responseString = responseString;
        responseHandler.onResponse(responseResult);

        verify(bidRequesterListener).onFetchCompleted(any());
        verify(bidRequesterListener, never()).onError(any());
    }

    @Test
    public void responseHandler_filterUncachedBidsWithRenderingApi_callSuccess() throws Exception {
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        startRequest(bidLoader);
        String responseString = removePrebidCache(
                ResourceUtils.convertResourceToString("BidResponseTest/keywords_all_with_cache_id.json")
        );
        when(mockAdConfiguration.isOriginalAdUnit()).thenReturn(false);
        PrebidMobile.setFilterOutUncachedBids(true);

        BaseNetworkTask.GetUrlResult responseResult = new BaseNetworkTask.GetUrlResult();
        responseResult.responseString = responseString;
        responseHandler.onResponse(responseResult);

        ArgumentCaptor<BidResponse> responseCaptor = ArgumentCaptor.forClass(BidResponse.class);
        verify(bidRequesterListener).onFetchCompleted(responseCaptor.capture());
        assertEquals(0, responseCaptor.getValue().getBidsWithoutSuccessfulCacheCount());
        verify(bidRequesterListener, never()).onError(any());
    }

    @Test
    public void responseHandler_filterUncachedBidsAndMixedBids_callSuccessWithCachedBidOnly() throws Exception {
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        startRequest(bidLoader);
        JSONObject response = new JSONObject(ResourceUtils.convertResourceToString("BidResponseTest/keywords_all_with_cache_id.json"));
        JSONArray bids = response.getJSONArray("seatbid").getJSONObject(0).getJSONArray("bid");
        JSONObject uncachedBid = new JSONObject(bids.getJSONObject(0).toString());
        uncachedBid.getJSONObject("ext").getJSONObject("prebid").remove("cache");
        uncachedBid.getJSONObject("ext").getJSONObject("prebid").getJSONObject("targeting").put("hb_bidder", "uncached_bidder");
        bids.put(uncachedBid);
        when(mockAdConfiguration.isOriginalAdUnit()).thenReturn(true);
        PrebidMobile.setFilterOutUncachedBids(true);

        BaseNetworkTask.GetUrlResult responseResult = new BaseNetworkTask.GetUrlResult();
        responseResult.responseString = response.toString();
        responseHandler.onResponse(responseResult);

        ArgumentCaptor<BidResponse> responseCaptor = ArgumentCaptor.forClass(BidResponse.class);
        verify(bidRequesterListener).onFetchCompleted(responseCaptor.capture());
        assertEquals(1, responseCaptor.getValue().getSeatbids().get(0).getBids().size());
        assertEquals("value2", responseCaptor.getValue().getTargeting().get("hb_bidder"));
        verify(bidRequesterListener, never()).onError(any());
    }

    @Test
    public void responseHandler_filterUncachedBidsAndTopBidFiltered_callSuccessWithPromotedBid() throws Exception {
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        startRequest(bidLoader);
        String responseString = ResourceUtils.convertResourceToString("BidResponseTest/top_bid_uncached_runner_up_cached.json");
        when(mockAdConfiguration.isOriginalAdUnit()).thenReturn(true);
        PrebidMobile.setFilterOutUncachedBids(true);

        BaseNetworkTask.GetUrlResult responseResult = new BaseNetworkTask.GetUrlResult();
        responseResult.responseString = responseString;
        responseHandler.onResponse(responseResult);

        ArgumentCaptor<BidResponse> responseCaptor = ArgumentCaptor.forClass(BidResponse.class);
        verify(bidRequesterListener).onFetchCompleted(responseCaptor.capture());
        assertTrue(responseCaptor.getValue().isTopBidFiltered());
        assertEquals("runnerUpBid", responseCaptor.getValue().getWinningBid().getId());
        verify(bidRequesterListener, never()).onError(any());
    }

    // The response carries only what the server sent. Renderers work on a copy of the ad unit's
    // configuration taken at render time, so its own settings never travel in the passthrough.
    @Test
    public void responseHandler_noServerPassThrough_leavesTheResponseWithoutOne() throws Exception {
        AdUnitConfiguration config = new AdUnitConfiguration();
        config.setIsMuted(true);
        bidLoader = createBidLoader(config, bidRequesterListener);

        BidResponse response = handleResponse("PrebidServerOneBidFromRubiconResponse.json");

        assertNull(response.getMobileSdkPassThrough());
        assertTrue(config.isMuted());
    }

    @Test
    public void responseHandler_serverIsMuted_staysOnTheResponse() throws Exception {
        AdUnitConfiguration config = new AdUnitConfiguration();
        config.setIsMuted(false);
        bidLoader = createBidLoader(config, bidRequesterListener);

        BidResponse response = handleResponse("BidResponseTest/mobile_sdk_pass_through.json");

        assertEquals(Boolean.TRUE, response.getMobileSdkPassThrough().isMuted);
        assertFalse("The server value must not be written back into the ad unit", config.isMuted());
    }

    // A refreshing banner: the first bid asks for muted, the next one says nothing.
    @Test
    public void responseHandler_serverIsMuted_doesNotStickToTheNextResponse() throws Exception {
        AdUnitConfiguration config = new AdUnitConfiguration();
        config.setIsMuted(false);
        bidLoader = createBidLoader(config, bidRequesterListener);

        BidResponse muted = handleResponse("BidResponseTest/mobile_sdk_pass_through.json");
        BidResponse next = handleResponse("PrebidServerOneBidFromRubiconResponse.json");

        assertEquals(Boolean.TRUE, muted.getMobileSdkPassThrough().isMuted);
        assertNull(next.getMobileSdkPassThrough());
    }

    private BidResponse handleResponse(String resourceName) throws Exception {
        ResponseHandler responseHandler = Reflection.getFieldOf(bidLoader, "responseHandler");
        startRequest(bidLoader);
        BaseNetworkTask.GetUrlResult responseResult = new BaseNetworkTask.GetUrlResult();
        responseResult.responseString = ResourceUtils.convertResourceToString(resourceName);
        responseHandler.onResponse(responseResult);

        ArgumentCaptor<BidResponse> responseCaptor = ArgumentCaptor.forClass(BidResponse.class);
        verify(bidRequesterListener, atLeastOnce()).onFetchCompleted(responseCaptor.capture());
        return responseCaptor.getValue();
    }

    // The response handler only accepts the result of a request in flight.
    private static void startRequest(BidLoader bidLoader) {
        WhiteBox.setInternalState(bidLoader, "currentlyLoading", new AtomicBoolean(true));
    }

    private static boolean isLoading(BidLoader bidLoader) {
        AtomicBoolean currentlyLoading = WhiteBox.getInternalState(bidLoader, "currentlyLoading");
        return currentlyLoading.get();
    }

    private void assertErrorResult(FetchDemandResult expected) {
        ArgumentCaptor<AdException> exceptionCaptor = ArgumentCaptor.forClass(AdException.class);
        verify(bidRequesterListener).onError(exceptionCaptor.capture());
        assertEquals(expected, FetchDemandResult.parseErrorMessage(exceptionCaptor.getValue().getMessage()));
    }

    private static BaseNetworkTask.GetUrlResult successfulResponse() throws Exception {
        BaseNetworkTask.GetUrlResult result = new BaseNetworkTask.GetUrlResult();
        result.responseString = ResourceUtils.convertResourceToString("BidResponseTest/keywords_all_with_cache_id.json");
        return result;
    }

    private BidLoader createBidLoader(AdUnitConfiguration adConfiguration, BidRequesterListener requestListener) {
        BidLoader bidLoader = new BidLoader(adConfiguration, requestListener);
        WhiteBox.setInternalState(bidLoader, "bidRequester", mockRequester);
        WhiteBox.setInternalState(bidLoader, "refreshTimerTask", mockTimerTask);
        return bidLoader;
    }

    private String removePrebidCache(String responseString) throws Exception {
        JSONObject response = new JSONObject(responseString);
        response
                .getJSONArray("seatbid")
                .getJSONObject(0)
                .getJSONArray("bid")
                .getJSONObject(0)
                .getJSONObject("ext")
                .getJSONObject("prebid")
                .remove("cache");
        return response.toString();
    }
}