package org.prebid.mobile.rendering.loading;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.prebid.mobile.api.exceptions.AdException.INTERNAL_ERROR;
import static org.robolectric.annotation.LooperMode.Mode.LEGACY;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.prebid.mobile.rendering.models.internal.VastExtractorResult;
import org.prebid.mobile.rendering.networking.MyShadowAsyncTask;
import org.prebid.mobile.rendering.networking.tracking.ServerConnection;
import org.prebid.mobile.rendering.networking.tracking.TrackingManager;
import org.prebid.mobile.rendering.parser.AdResponseParserVast;
import org.prebid.mobile.rendering.utils.helpers.AppInfoManager;
import org.prebid.mobile.test.utils.WhiteBox;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.io.IOException;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

/**
 * Loads the VASTAdTagURI through the real AsyncVastLoader and BaseNetworkTask, so the HTTP answer of the ad server
 * reaches VastParserExtractor the way it does in the app. VastParserExtractorTest hands responses to it directly.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 21, shadows = {MyShadowAsyncTask.class})
@LooperMode(LEGACY)
public class VastParserExtractorNetworkTest {

    private MockWebServer server;
    private VastParserExtractor.Listener listener;
    private VastParserExtractor extractor;

    @Before
    public void setUp() throws IOException {
        AppInfoManager.setUserAgent("user-agent");
        server = new MockWebServer();
        server.start();
        listener = mock(VastParserExtractor.Listener.class);
        extractor = new VastParserExtractor(listener);
    }

    @After
    public void tearDown() throws IOException {
        server.shutdown();
        WhiteBox.setStaticVariableTo(TrackingManager.class, "sInstance", null);
    }

    // <VAST version="4.3"/> is shorter than 100 characters, which BaseNetworkTask used to turn into an error.
    // It is a response without ads, so the fallback Wrapper's Error URI gets 303 and the InLine ad next to it plays.
    @Test
    public void shortNoAdsResponse_FallBackOnInlineAd() {
        server.enqueue(new MockResponse().setResponseCode(200).setBody("<VAST version=\"4.3\"/>"));

        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            extractor.extract(rootVast(" fallbackOnNoAd=\"true\""));

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }

        assertEquals(1, server.getRequestCount());
        VastExtractorResult result = captureResult();
        assertFalse(result.hasException());
        AdResponseParserVast latestParser = (AdResponseParserVast) result.getVastResponseParserArray()[1];
        assertEquals("2", latestParser.getVast().getAds().get(latestParser.getPlayableAdIndex()).getId());
    }

    // HTTP 204 has no VAST at all. It is handled as a response without ads: every Error URI in the chain gets 303.
    @Test
    public void noContentResponse_FireErrorUrlsAndFail() {
        server.enqueue(new MockResponse().setResponseCode(204));

        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            extractor.extract(rootVast(""));

            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/root?code=303"));
            serverConnection.verify(() -> ServerConnection.fireAndForget("http://error/wrapper?code=303"));
            serverConnection.verifyNoMoreInteractions();
        }

        assertNoAdsFailure(captureResult());
    }

    // Any other failed request still fails the load without Error URIs, as before.
    @Test
    public void serverError_FailWithoutErrorUrls() {
        server.enqueue(new MockResponse().setResponseCode(500));

        try (MockedStatic<ServerConnection> serverConnection = mockStatic(ServerConnection.class)) {
            extractor.extract(rootVast(""));

            serverConnection.verifyNoInteractions();
        }

        VastExtractorResult result = captureResult();
        assertTrue(result.hasException());
        assertTrue(result.getAdException().getMessage().contains("Invalid ad response: Code 500"));
    }

    private VastExtractorResult captureResult() {
        ArgumentCaptor<VastExtractorResult> result = ArgumentCaptor.forClass(VastExtractorResult.class);
        verify(listener).onResult(result.capture());
        return result.getValue();
    }

    private static void assertNoAdsFailure(VastExtractorResult result) {
        assertTrue(result.hasException());
        assertEquals(INTERNAL_ERROR + ": " + VastParserExtractor.NO_ADS_MESSAGE, result.getAdException().getMessage());
    }

    // A root response with a <VAST>-level Error, a Wrapper to the mock server and an InLine ad.
    private String rootVast(String wrapperAttributes) {
        return "<VAST version=\"4.3\">"
               + "<Error><![CDATA[http://error/root?code=[ERRORCODE]]]></Error>"
               + "<Ad id=\"1\"><Wrapper" + wrapperAttributes + "><AdSystem>test</AdSystem>"
               + "<Error><![CDATA[http://error/wrapper?code=[ERRORCODE]]]></Error>"
               + "<VASTAdTagURI><![CDATA[" + server.url("/vast") + "]]></VASTAdTagURI>"
               + "</Wrapper></Ad>"
               + "<Ad id=\"2\"><InLine><AdSystem>test</AdSystem><AdTitle>t</AdTitle>"
               + "<Creatives><Creative><Linear><Duration>00:00:10</Duration><MediaFiles>"
               + "<MediaFile delivery=\"progressive\" type=\"video/mp4\" width=\"640\" height=\"480\">"
               + "<![CDATA[http://media/2.mp4]]></MediaFile>"
               + "</MediaFiles></Linear></Creative></Creatives>"
               + "</InLine></Ad>"
               + "</VAST>";
    }
}
