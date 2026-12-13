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

package org.prebid.mobile.rendering.loading;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.MockitoAnnotations;
import org.prebid.mobile.api.exceptions.AdException;
import org.prebid.mobile.rendering.models.internal.VastExtractorResult;
import org.prebid.mobile.rendering.networking.BaseNetworkTask;
import org.prebid.mobile.rendering.networking.ResponseHandler;
import org.prebid.mobile.rendering.networking.modelcontrollers.AsyncVastLoader;
import org.prebid.mobile.rendering.networking.tracking.ServerConnection;
import org.prebid.mobile.rendering.parser.AdResponseParserBase;
import org.prebid.mobile.rendering.parser.AdResponseParserVast;
import org.prebid.mobile.test.utils.ResourceUtils;
import org.prebid.mobile.test.utils.WhiteBox;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.util.Arrays;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import static org.prebid.mobile.api.exceptions.AdException.INTERNAL_ERROR;
import static org.prebid.mobile.rendering.video.vast.VASTErrorCodes.WRAPPER_LIMIT_REACH_ERROR;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19)
public class VastParserExtractorTest {

    private VastParserExtractor vastParserExtractor;
    @Mock private VastParserExtractor.Listener mockListener;
    @Mock private AsyncVastLoader mockAsyncVastLoader;
    @Mock private AdResponseParserVast mockResponseParserVast;

    private String defaultResponseString;

    @Before
    public void setUp() throws Exception {
        MockitoAnnotations.initMocks(this);

        when(mockResponseParserVast.getVastUrl()).thenReturn("url");

        vastParserExtractor = new VastParserExtractor(mockListener);
        WhiteBox.field(VastParserExtractor.class, "asyncVastLoader").set(vastParserExtractor, mockAsyncVastLoader);
        defaultResponseString = ResourceUtils.convertResourceToString("vast.xml");
    }

    @Test
    public void whenFirstExtract_AssignRootParserAndMakeRequest()
    throws IllegalAccessException, IOException {
        String responseString = ResourceUtils.convertResourceToString("vast_wrapper_linear_nonlinear.xml");
        vastParserExtractor.extract(responseString);
        assertNotNull(WhiteBox.field(VastParserExtractor.class, "rootVastParser").get(vastParserExtractor));
        verify(mockAsyncVastLoader).loadVast(anyString(), any());
    }

    @Test
    public void extractAndRootParserNotNull_SetWrapperToLatestParser()
    throws IllegalAccessException {
        AdResponseParserVast mockParser = mock(AdResponseParserVast.class);
        WhiteBox.field(VastParserExtractor.class, "rootVastParser").set(vastParserExtractor, mockResponseParserVast);
        WhiteBox.field(VastParserExtractor.class, "latestVastWrapperParser").set(vastParserExtractor, mockParser);
        vastParserExtractor.extract(defaultResponseString);
        verify(mockParser).setWrapper(any(AdResponseParserVast.class));
    }

    @Test
    public void extractAndVastUrlIsEmpty_NotifyListener() {
        when(mockResponseParserVast.getVastUrl()).thenReturn("");
        vastParserExtractor.extract(defaultResponseString);
        verify(mockListener).onResult(any(VastExtractorResult.class));
    }

    @Test
    public void extractAndWrapperLimitReached_CallOnFailedToLoad()
    throws IllegalAccessException, IOException {
        String responseString = ResourceUtils.convertResourceToString("vast_wrapper_linear_nonlinear.xml");
        WhiteBox.field(VastParserExtractor.class, "vastWrapperCount").set(vastParserExtractor, 5);
        final AdException exception = new AdException(INTERNAL_ERROR, WRAPPER_LIMIT_REACH_ERROR.toString());

        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(responseString);

            // The fixture's Wrapper Error has no [ERRORCODE] macro, so it is requested unchanged.
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://myErrorURL/wrapper/error"));
            serverConnection.verifyNoMoreInteractions();
        }
        verify(mockAsyncVastLoader, never()).loadVast(anyString(), any());

        ArgumentCaptor<VastExtractorResult> argument = ArgumentCaptor.forClass(VastExtractorResult.class);

        verify(mockListener).onResult(argument.capture());
        final VastExtractorResult value = argument.getValue();
        assertTrue(value.hasException());
        assertEquals(exception.getMessage(), value.getAdException().getMessage());
    }

    // The [ERRORCODE] macro in the Error URI of a no-ad response is replaced with 303 before the request.
    @Test
    public void extractNoAdsResponse_FireErrorUrlWithErrorCodeAndNotifyFailure() {
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(noAdsVast("http://response1/noAds?code=[ERRORCODE]"));

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://response1/noAds?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }

        assertNoAdsFailure();
    }

    // Every Error URI up the wrapper chain gets 303, including the percent-encoded form of the macro.
    @Test
    public void extractNoAdsResponseAfterWrapper_FireErrorUrlsOfAllResponses() {
        String wrapperVast = "<VAST version=\"3.0\">"
                             + "<Error><![CDATA[http://response1/noAds?code=[ERRORCODE]]]></Error>"
                             + "<Ad id=\"1\"><Wrapper><AdSystem>test</AdSystem>"
                             + "<VASTAdTagURI><![CDATA[http://wrapper/vast]]></VASTAdTagURI>"
                             + "</Wrapper></Ad>"
                             + "</VAST>";
        BaseNetworkTask.GetUrlResult wrappedResponse = new BaseNetworkTask.GetUrlResult();
        wrappedResponse.responseString = noAdsVast("http://response2/noAds?code=%5bERRORCODE%5d&again=[ERRORCODE]");

        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(wrapperVast);

            serverConnection.verifyNoInteractions();
            verify(mockListener, never()).onResult(any());
            ArgumentCaptor<ResponseHandler> responseHandler = ArgumentCaptor.forClass(ResponseHandler.class);
            verify(mockAsyncVastLoader).loadVast(eq("http://wrapper/vast"), responseHandler.capture());

            responseHandler.getValue().onResponse(wrappedResponse);

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://response1/noAds?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://response2/noAds?code=303&again=303"));
            serverConnection.verifyNoMoreInteractions();
        }

        assertNoAdsFailure();
    }

    // An Error URI without the macro is requested unchanged.
    @Test
    public void extractNoAdsResponseWithoutErrorCodeMacro_FireErrorUrlUnchanged() {
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(noAdsVast("http://response1/noAds?code=900&cb=12345"));

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://response1/noAds?code=900&cb=12345"));
            serverConnection.verifyNoMoreInteractions();
        }

        assertNoAdsFailure();
    }

    @Test
    public void extractNoAdsResponseWithoutErrorUrl_NotifyFailure() throws IOException {
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(ResourceUtils.convertResourceToString("vast_noad.xml"));

            serverConnection.verifyNoInteractions();
        }

        assertNoAdsFailure();
    }

    @Test
    public void extractNoAdsAfterNestedWrappers_FireAllWrapperErrorsAndRootError() {
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(wrapperVast("http://wrapper/one",
                    "http://error/one?code=[ERRORCODE]", "http://error/two?code=%5berrorcode%5d", "  "));
            respondToWrapper("http://wrapper/one", wrapperVast("http://wrapper/two", "http://error/three?code=[ERRORCODE]"));
            serverConnection.verifyNoInteractions();
            verify(mockListener, never()).onResult(any());

            respondToWrapper("http://wrapper/two", noAdsVast("http://error/empty?code=[ERRORCODE]"));

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/one?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/two?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/three?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/empty?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }
        assertNoAdsFailure();
    }

    @Test
    public void extractNoAdsWithoutRootError_FireWrapperError() {
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(wrapperVast("http://wrapper/vast", "http://error/wrapper?code=[ERRORCODE]"));
            respondToWrapper("http://wrapper/vast", "<VAST version=\"4.3\"/>");

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }
        assertNoAdsFailure();
    }

    @Test
    public void extractSuccessfulWrappedResponse_DoesNotFireWrapperErrors() {
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(wrapperVast("http://wrapper/vast", "http://error/wrapper?code=[ERRORCODE]"));
            respondToWrapper("http://wrapper/vast", defaultResponseString);

            serverConnection.verifyNoInteractions();
        }
        ArgumentCaptor<VastExtractorResult> result = ArgumentCaptor.forClass(VastExtractorResult.class);
        verify(mockListener).onResult(result.capture());
        assertFalse(result.getValue().hasException());
    }

    @Test
    public void extractNoAds_FireOnlyFollowedWrapperErrors() {
        String vast = "<VAST version=\"4.3\">"
                + wrapperAd("http://wrapper/followed", "http://error/followed?code=[ERRORCODE]")
                + wrapperAd("http://wrapper/ignored", "http://error/ignored?code=[ERRORCODE]")
                + "</VAST>";
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(vast);
            respondToWrapper("http://wrapper/followed", "<VAST version=\"4.3\"/>");

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/followed?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }
        verify(mockAsyncVastLoader, never()).loadVast(eq("http://wrapper/ignored"), any());
        assertNoAdsFailure();
    }

    // VAST 4.3, section 3.2 allows several <VAST>-level Errors. Each one is requested, blank ones are skipped.
    @Test
    public void extractNoAdsWithSeveralVastErrors_FireEveryVastError() {
        String vast = "<VAST version=\"4.3\">"
                + error("http://adserver-a/noad?code=[ERRORCODE]")
                + error("http://adserver-b/noad?code=[ERRORCODE]")
                + error("  ")
                + "</VAST>";
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(vast);

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://adserver-a/noad?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://adserver-b/noad?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }
        assertNoAdsFailure();
    }

    // VAST 4.3, section 3.19: the Wrapper with fallbackOnNoAd="true" leads to no ad, so the InLine ad next to it
    // is played. The no-ad response and the Wrapper get 303. The response with the InLine ad is not reported.
    @Test
    public void extractNoAdsAfterFallbackWrapper_FireWrapperErrorAndPlayOtherAd() {
        String vast = "<VAST version=\"4.3\">"
                + error("http://error/root?code=[ERRORCODE]")
                + fallbackWrapperAd("http://wrapper/empty", "http://error/wrapper?code=[ERRORCODE]")
                + inlineAd("2")
                + "</VAST>";
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(vast);
            respondToWrapper("http://wrapper/empty", noAdsVast("http://error/empty?code=[ERRORCODE]"));

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/empty?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }

        AdResponseParserVast[] parsers = assertSuccess();
        assertSame(parsers[0], parsers[1]);
        assertInlineAdToPlay(parsers, 1, "2");
    }

    // Without fallbackOnNoAd="true" the load fails as before, and every response in the chain gets 303.
    @Test
    public void extractNoAdsAfterWrapperWithoutFallback_NotifyFailure() throws IllegalAccessException {
        for (String fallbackOnNoAd : new String[]{"", " fallbackOnNoAd=\"false\""}) {
            setUpNewExtractor();
            String vast = "<VAST version=\"4.3\">"
                    + error("http://error/root?code=[ERRORCODE]")
                    + wrapperAd("http://wrapper/empty", "http://error/wrapper?code=[ERRORCODE]")
                    .replace("<Wrapper>", "<Wrapper" + fallbackOnNoAd + ">")
                    + inlineAd("2")
                    + "</VAST>";
            try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
                vastParserExtractor.extract(vast);
                respondToWrapper("http://wrapper/empty", noAdsVast("http://error/empty?code=[ERRORCODE]"));

                serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/root?code=303"));
                serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper?code=303"));
                serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/empty?code=303"));
                serverConnection.verifyNoMoreInteractions();
            }
            assertNoAdsFailure();
        }
    }

    // A fallback Wrapper whose response has no InLine ad can't fall back, so the load fails and the whole chain
    // gets 303, as without fallbackOnNoAd.
    @Test
    public void extractNoAdsAfterFallbackWrapperWithoutOtherAd_NotifyFailure() {
        String vast = "<VAST version=\"4.3\">"
                + error("http://error/root?code=[ERRORCODE]")
                + fallbackWrapperAd("http://wrapper/empty", "http://error/wrapper?code=[ERRORCODE]")
                + "</VAST>";
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(vast);
            respondToWrapper("http://wrapper/empty", noAdsVast("http://error/empty?code=[ERRORCODE]"));

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/root?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/empty?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }
        assertNoAdsFailure();
    }

    // The response in the middle can't fall back (no InLine ad), so the no-ad failure goes on up to the root,
    // which can. Everything below the root response gets 303, the root's <VAST>-level Error does not.
    @Test
    public void extractNoAdsAfterNestedFallbackWrappers_FallBackOnClosestResponseWithInlineAd() {
        String rootVast = "<VAST version=\"4.3\">"
                + error("http://error/root?code=[ERRORCODE]")
                + fallbackWrapperAd("http://wrapper/middle", "http://error/wrapper-root?code=[ERRORCODE]")
                + inlineAd("2")
                + "</VAST>";
        String middleVast = "<VAST version=\"4.3\">"
                + error("http://error/middle-a?code=[ERRORCODE]")
                + error("http://error/middle-b?code=[ERRORCODE]")
                + fallbackWrapperAd("http://wrapper/empty", "http://error/wrapper-middle?code=[ERRORCODE]")
                + "</VAST>";
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(rootVast);
            respondToWrapper("http://wrapper/middle", middleVast);
            respondToWrapper("http://wrapper/empty", noAdsVast("http://error/empty?code=[ERRORCODE]"));

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper-root?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/middle-a?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/middle-b?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper-middle?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/empty?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }

        AdResponseParserVast[] parsers = assertSuccess();
        assertSame(parsers[0], parsers[1]);
        assertInlineAdToPlay(parsers, 1, "2");
    }

    // A fallback Wrapper below the root: the root keeps its followed Wrapper, the chain ends at the response
    // with the InLine ad, and the ad index points at that InLine.
    @Test
    public void extractNoAdsAfterFallbackWrapperBelowRoot_PlayOtherAdOfThatResponse() {
        String middleVast = "<VAST version=\"4.3\">"
                + error("http://error/middle?code=[ERRORCODE]")
                + fallbackWrapperAd("http://wrapper/empty", "http://error/wrapper-middle?code=[ERRORCODE]")
                + inlineAd("2")
                + "</VAST>";
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(wrapperVast("http://wrapper/middle", "http://error/wrapper-root?code=[ERRORCODE]"));
            respondToWrapper("http://wrapper/middle", middleVast);
            respondToWrapper("http://wrapper/empty", "<VAST version=\"4.3\"/>");

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper-middle?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }

        AdResponseParserVast[] parsers = assertSuccess();
        assertNotSame(parsers[0], parsers[1]);
        assertSame(parsers[1], parsers[0].getWrappedVASTXml());
        assertInlineAdToPlay(parsers, 1, "2");
        assertEquals(Arrays.asList("http://error/inline-2?code=[ERRORCODE]", "http://error/wrapper-root?code=[ERRORCODE]"),
                parsers[0].getErrorUrls(parsers[0], 1));
    }

    // VAST 4.3, section 3.19 falls back on stand-alone ads: the ad of a pod next to the fallback Wrapper is skipped,
    // and the stand-alone InLine ad after it is played.
    @Test
    public void extractNoAdsAfterFallbackWrapper_PlayStandAloneAdNotPodAd() {
        String vast = "<VAST version=\"4.3\">"
                + fallbackWrapperAd("http://wrapper/empty", "http://error/wrapper?code=[ERRORCODE]")
                + inlineAd("2").replace("<Ad id=\"2\">", "<Ad id=\"2\" sequence=\"1\">")
                + inlineAd("3")
                + "</VAST>";
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(vast);
            respondToWrapper("http://wrapper/empty", "<VAST version=\"4.3\"/>");

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }

        assertInlineAdToPlay(assertSuccess(), 2, "3");
    }

    // With only an ad of a pod next to it, the fallback Wrapper can't fall back, so the load fails as without
    // fallbackOnNoAd.
    @Test
    public void extractNoAdsAfterFallbackWrapperWithPodAdOnly_NotifyFailure() {
        String vast = "<VAST version=\"4.3\">"
                + error("http://error/root?code=[ERRORCODE]")
                + fallbackWrapperAd("http://wrapper/empty", "http://error/wrapper?code=[ERRORCODE]")
                + inlineAd("2").replace("<Ad id=\"2\">", "<Ad id=\"2\" sequence=\"1\">")
                + "</VAST>";
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(vast);
            respondToWrapper("http://wrapper/empty", "<VAST version=\"4.3\"/>");

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/root?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }
        assertNoAdsFailure();
    }

    // HTTP 204 to the VASTAdTagURI is a response without ads: the chain gets 303 and the load fails.
    @Test
    public void extractNoContentAfterWrapper_FireErrorUrlsAndNotifyFailure() {
        String vast = "<VAST version=\"4.3\">"
                + error("http://error/root?code=[ERRORCODE]")
                + wrapperAd("http://wrapper/empty", "http://error/wrapper?code=[ERRORCODE]")
                + "</VAST>";
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(vast);
            respondToWrapper("http://wrapper/empty", 204, "");

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/root?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }
        assertNoAdsFailure();
    }

    // HTTP 204 to the VASTAdTagURI of a fallback Wrapper: the InLine ad next to it is played.
    @Test
    public void extractNoContentAfterFallbackWrapper_PlayOtherAd() {
        String vast = "<VAST version=\"4.3\">"
                + error("http://error/root?code=[ERRORCODE]")
                + fallbackWrapperAd("http://wrapper/empty", "http://error/wrapper?code=[ERRORCODE]")
                + inlineAd("2")
                + "</VAST>";
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(vast);
            respondToWrapper("http://wrapper/empty", 204, "");

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }

        assertInlineAdToPlay(assertSuccess(), 1, "2");
    }

    // VAST 4.3, section 2.3.5.1: at the wrapper limit every Wrapper in the chain gets 302, the one that is not
    // followed included. <VAST>-level Errors are not requested. The sixth response is never requested.
    @Test
    public void extractWrapperChainOverLimit_FireEveryWrapperErrorWith302() {
        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            vastParserExtractor.extract(chainVast(1));
            for (int i = 1; i < VastParserExtractor.WRAPPER_NESTING_LIMIT; i++) {
                respondToWrapper("http://wrapper/" + i, chainVast(i + 1));
            }

            for (int i = 1; i <= VastParserExtractor.WRAPPER_NESTING_LIMIT; i++) {
                String expectedUrl = "http://error/wrapper-" + i + "?code=302";
                serverConnection.verify(() -> ServerConnection.fireAndForget(expectedUrl));
            }
            serverConnection.verifyNoMoreInteractions();
        }
        verify(mockAsyncVastLoader, never()).loadVast(eq("http://wrapper/" + VastParserExtractor.WRAPPER_NESTING_LIMIT), any());

        ArgumentCaptor<VastExtractorResult> result = ArgumentCaptor.forClass(VastExtractorResult.class);
        verify(mockListener).onResult(result.capture());
        assertTrue(result.getValue().hasException());
        assertEquals(INTERNAL_ERROR + ": " + WRAPPER_LIMIT_REACH_ERROR, result.getValue().getAdException().getMessage());
    }

    private void setUpNewExtractor() throws IllegalAccessException {
        reset(mockListener, mockAsyncVastLoader);
        vastParserExtractor = new VastParserExtractor(mockListener);
        WhiteBox.field(VastParserExtractor.class, "asyncVastLoader").set(vastParserExtractor, mockAsyncVastLoader);
    }

    private AdResponseParserVast[] assertSuccess() {
        ArgumentCaptor<VastExtractorResult> result = ArgumentCaptor.forClass(VastExtractorResult.class);
        verify(mockListener).onResult(result.capture());
        assertFalse(result.getValue().hasException());
        AdResponseParserBase[] parsers = result.getValue().getVastResponseParserArray();
        assertEquals(2, parsers.length);
        return new AdResponseParserVast[]{(AdResponseParserVast) parsers[0], (AdResponseParserVast) parsers[1]};
    }

    // The creative models are made from the last parser and its playable ad index, see CreativeModelsMakerVast.
    private static void assertInlineAdToPlay(AdResponseParserVast[] parsers, int adIndex, String adId) {
        AdResponseParserVast rootParser = parsers[0];
        AdResponseParserVast latestParser = parsers[1];
        assertNull(latestParser.getWrappedVASTXml());
        assertEquals(adIndex, latestParser.getPlayableAdIndex());
        assertEquals(adId, latestParser.getVast().getAds().get(adIndex).getId());
        assertEquals("http://media/" + adId + ".mp4", rootParser.getMediaFileUrl(rootParser, adIndex));
    }

    // Response i of a wrapper chain: a <VAST>-level Error and a Wrapper to response i + 1.
    private static String chainVast(int i) {
        return "<VAST version=\"4.3\">"
                + error("http://error/vast-" + i + "?code=[ERRORCODE]")
                + wrapperAd("http://wrapper/" + i, "http://error/wrapper-" + i + "?code=[ERRORCODE]")
                + "</VAST>";
    }

    private static String error(String url) {
        return "<Error><![CDATA[" + url + "]]></Error>";
    }

    private static String fallbackWrapperAd(String url, String... errorUrls) {
        return wrapperAd(url, errorUrls).replace("<Wrapper>", "<Wrapper fallbackOnNoAd=\"true\">");
    }

    private static String inlineAd(String id) {
        return "<Ad id=\"" + id + "\"><InLine><AdSystem>test</AdSystem><AdTitle>t</AdTitle>"
                + error("http://error/inline-" + id + "?code=[ERRORCODE]")
                + "<Impression><![CDATA[http://impression/" + id + "]]></Impression>"
                + "<Creatives><Creative><Linear><Duration>00:00:10</Duration><MediaFiles>"
                + "<MediaFile delivery=\"progressive\" type=\"video/mp4\" width=\"640\" height=\"480\">"
                + "<![CDATA[http://media/" + id + ".mp4]]></MediaFile>"
                + "</MediaFiles></Linear></Creative></Creatives>"
                + "</InLine></Ad>";
    }

    private void respondToWrapper(String url, String xml) {
        respondToWrapper(url, 200, xml);
    }

    private void respondToWrapper(String url, int statusCode, String body) {
        ArgumentCaptor<ResponseHandler> responseHandler = ArgumentCaptor.forClass(ResponseHandler.class);
        verify(mockAsyncVastLoader).loadVast(eq(url), responseHandler.capture());
        BaseNetworkTask.GetUrlResult response = new BaseNetworkTask.GetUrlResult();
        response.statusCode = statusCode;
        response.responseString = body;
        responseHandler.getValue().onResponse(response);
    }

    private static String wrapperVast(String url, String... errorUrls) {
        return "<VAST version=\"4.3\">" + wrapperAd(url, errorUrls) + "</VAST>";
    }

    private static String wrapperAd(String url, String... errorUrls) {
        StringBuilder xml = new StringBuilder("<Ad id=\"1\"><Wrapper><AdSystem>test</AdSystem>");
        for (String errorUrl : errorUrls) {
            xml.append("<Error><![CDATA[").append(errorUrl).append("]]></Error>");
        }
        return xml.append("<VASTAdTagURI><![CDATA[").append(url)
                .append("]]></VASTAdTagURI></Wrapper></Ad>").toString();
    }

    @Test
    public void cancel_CancelRunningTask() {
        vastParserExtractor.cancel();

        verify(mockAsyncVastLoader).cancelTask();
    }

    private static String noAdsVast(String errorUrl) {
        return "<VAST version=\"3.0\"><Error><![CDATA[" + errorUrl + "]]></Error></VAST>";
    }

    private void assertNoAdsFailure() {
        ArgumentCaptor<VastExtractorResult> result = ArgumentCaptor.forClass(VastExtractorResult.class);
        verify(mockListener).onResult(result.capture());
        assertTrue(result.getValue().hasException());
        assertEquals(INTERNAL_ERROR + ": " + VastParserExtractor.NO_ADS_MESSAGE, result.getValue().getAdException().getMessage());
    }
}