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

package org.prebid.mobile.rendering.utils.helpers;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.FrameLayout;
import androidx.test.filters.Suppress;
import junit.framework.TestCase;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;
import org.prebid.mobile.PrebidMobile;
import org.prebid.mobile.api.data.Position;
import org.prebid.mobile.rendering.models.InterstitialDisplayPropertiesInternal;
import org.prebid.mobile.rendering.networking.BaseNetworkTask;
import org.prebid.mobile.test.utils.ResourceUtils;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.core.IsEqual.equalTo;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThat;
import static org.mockito.Mockito.*;
import static org.robolectric.annotation.LooperMode.Mode.LEGACY;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19, qualifiers = "w1920dp-h1080dp")
@LooperMode(LEGACY)
public class UtilsTest extends TestCase {

    @Test
    public void testIsRecognizedUrl() {
        String url = "tel:911";
        String wrongUrl = "wrong:911";

        Assert.assertTrue(Utils.isMraidActionUrl(url));

        Assert.assertFalse(Utils.isMraidActionUrl(wrongUrl));

        assertFalse(Utils.isMraidActionUrl(""));
        assertFalse(Utils.isMraidActionUrl(null));
    }

    @Suppress
    public void testIsVideoContent() {
        String url = "right.mp4";
        String wrongUrl = "wrong:mp3";

        Assert.assertTrue(Utils.isVideoContent(url));

        Assert.assertFalse(Utils.isVideoContent(wrongUrl));

        assertFalse(Utils.isMraidActionUrl(""));
        assertFalse(Utils.isMraidActionUrl(null));
    }

    @Test
    public void testSubJsonArray() {
        JSONArray inputArray = new JSONArray();
        for (int i = 0; i < 10; i++) {
            try {
                JSONObject jsonObject = new JSONObject();
                jsonObject.put(String.valueOf(i), i);
                inputArray.put(jsonObject);
            }
            catch (JSONException e) {
                e.printStackTrace();
                fail("Failed to initialize test");
            }
        }

        JSONArray resultArray;
        JSONObject resultObject;
        JSONObject expectedObject;
        int start;
        int length;

        // Zero-length subArray
        start = 0;
        length = 0;
        resultArray = Utils.subJsonArray(inputArray, start, length);
        assertEquals(0, resultArray.length());

        // One-length subArray
        try {
            start = 0;
            length = 1;
            resultArray = Utils.subJsonArray(inputArray, start, length);
            expectedObject = new JSONObject();
            expectedObject.put(String.valueOf(start), start);
            resultObject = (JSONObject) resultArray.opt(0);
            assertEquals(expectedObject.toString(), resultObject.toString());
        }
        catch (JSONException e) {
            e.printStackTrace();
            fail("One length subArray test failed");
        }

        // Middle subArray
        try {
            start = 5;
            length = 2;
            resultArray = Utils.subJsonArray(inputArray, start, length);
            for (int i = 0; i < resultArray.length(); i++) {
                expectedObject = new JSONObject();
                expectedObject.put(String.valueOf(i + start), i + start);
                resultObject = (JSONObject) resultArray.opt(i);
                assertEquals(expectedObject.toString(), resultObject.toString());
            }
        }
        catch (JSONException e) {
            e.printStackTrace();
            fail("Middle subArray test failed");
        }
    }

    @Test
    public void testParseUrl() {
        String url = "";
        BaseNetworkTask.GetUrlParams params = Utils.parseUrl(url);
        assertEquals(null, params);

        url = "http://foo.com/path/1/doc.html";
        params = Utils.parseUrl(url);
        assertEquals(null, params.queryParams);

        url = "http://foo.com/path/1/doc.html?a=1";
        params = Utils.parseUrl(url);
        assertEquals("a=1", params.queryParams);

        url = "http://foo.com/path/1/doc.html?a=1&b=2";
        params = Utils.parseUrl(url);
        assertEquals("http://foo.com/path/1/doc.html", params.url);
        assertEquals("a=1&b=2", params.queryParams);
    }

    @Test
    public void testAtLeastKitKat() throws Exception {
        setFinalStatic(Build.VERSION.class.getField("SDK_INT"), 19);
        assertEquals(true, Utils.atLeastKitKat());
        setFinalStatic(Build.VERSION.class.getField("SDK_INT"), 18);
        assertEquals(false, Utils.atLeastKitKat());
    }

    @Test
    public void testAtLeastICS() throws Exception {
        setFinalStatic(Build.VERSION.class.getField("SDK_INT"), 14);
        assertEquals(true, Utils.atLeastICS());
    }

    private static void setFinalStatic(Field field, Object newValue) throws Exception {
        field.setAccessible(true);
        field.set(null, newValue);
    }

    @Test
    public void testGetQueryMap() {
        String query = "p1=a&p2=b&p3=c&p4=d";
        Map<String, String> expected = new HashMap<>();
        expected.put("p1", "a");
        expected.put("p2", "b");
        expected.put("p3", "c");
        expected.put("p4", "d");
        assertEquals(expected, Utils.getQueryMap(query));

        Map<String, String> expectedNotEquals = new HashMap<>();
        expectedNotEquals.putAll(expected);
        expectedNotEquals.put("p5", "e");
        assertNotSame(expectedNotEquals, Utils.getQueryMap(query));
    }

    @Test(expected = ArrayIndexOutOfBoundsException.class)
    public void testGetQueryMapWithError() {
        String queryWithSyntaxError = "p1:a&p2:b&p3:c&p4:d";
        Map<String, String> expectedWithSyntaxErrorInQuery = new HashMap<>();
        assertEquals(expectedWithSyntaxErrorInQuery, Utils.getQueryMap(queryWithSyntaxError));
    }

    @Test
    public void testGetScreenWidthWithSdkIntLess17() throws Exception {
        WindowManager mockWindowManager = mock(WindowManager.class);
        Display mockDisplay = mock(Display.class);
        Context mockContext = spy(RuntimeEnvironment.application);

        when(mockContext.getSystemService(Context.WINDOW_SERVICE)).thenReturn(mockWindowManager);
        when(mockWindowManager.getDefaultDisplay()).thenReturn(mockDisplay);
        doAnswer(new Answer<Object>() {
            @Override
            public Object answer(InvocationOnMock invocation) {
                DisplayMetrics metrics = (DisplayMetrics) invocation.getArguments()[0];
                metrics.scaledDensity = 4.2f;
                metrics.widthPixels = 1100;
                metrics.heightPixels = 2001;
                return null;
            }
        }).when(mockDisplay).getMetrics(any(DisplayMetrics.class));

        setFinalStatic(Build.VERSION.class.getField("SDK_INT"), 16);

        assertThat(Utils.getScreenWidth(mockWindowManager), equalTo(1100));
    }

    @Test
    public void testGetScreenWidthWithSdkIntEquals17() throws Exception {
        WindowManager mockWindowManager = mock(WindowManager.class);
        Display mockDisplay = mock(Display.class);
        Context mockContext = spy(RuntimeEnvironment.application);

        when(mockContext.getSystemService(Context.WINDOW_SERVICE)).thenReturn(mockWindowManager);
        when(mockWindowManager.getDefaultDisplay()).thenReturn(mockDisplay);
        doAnswer(new Answer<Object>() {
            @Override
            public Object answer(InvocationOnMock invocation) {
                Point size = (Point) invocation.getArguments()[0];
                size.x = 1100;
                size.y = 2001;
                return null;
            }
        }).when(mockDisplay).getRealSize(any(Point.class));

        setFinalStatic(Build.VERSION.class.getField("SDK_INT"), 17);

        assertThat(Utils.getScreenWidth(mockWindowManager), equalTo(1100));
    }

    @Test
    public void testGetScreenHeightWithSdkIntLess17() throws Exception {
        WindowManager mockWindowManager = mock(WindowManager.class);
        Display mockDisplay = mock(Display.class);
        Context mockContext = spy(RuntimeEnvironment.application);

        when(mockContext.getSystemService(Context.WINDOW_SERVICE)).thenReturn(mockWindowManager);
        when(mockWindowManager.getDefaultDisplay()).thenReturn(mockDisplay);
        doAnswer(new Answer<Object>() {
            @Override
            public Object answer(InvocationOnMock invocation) {
                DisplayMetrics metrics = (DisplayMetrics) invocation.getArguments()[0];
                metrics.scaledDensity = 4.2f;
                metrics.widthPixels = 1100;
                metrics.heightPixels = 2001;
                return null;
            }
        }).when(mockDisplay).getMetrics(any(DisplayMetrics.class));

        setFinalStatic(Build.VERSION.class.getField("SDK_INT"), 16);

        assertThat(Utils.getScreenHeight(mockWindowManager), equalTo(2001));
    }

    @Test
    public void testGetScreenHeightWithSdkIntEquals17() throws Exception {
        WindowManager mockWindowManager = mock(WindowManager.class);
        Display mockDisplay = mock(Display.class);
        Context mockContext = spy(RuntimeEnvironment.application);

        when(mockContext.getSystemService(Context.WINDOW_SERVICE)).thenReturn(mockWindowManager);
        when(mockWindowManager.getDefaultDisplay()).thenReturn(mockDisplay);
        doAnswer(new Answer<Object>() {
            @Override
            public Object answer(InvocationOnMock invocation) {
                Point size = (Point) invocation.getArguments()[0];
                size.x = 1100;
                size.y = 2001;
                return null;
            }
        }).when(mockDisplay).getRealSize(any(Point.class));

        setFinalStatic(Build.VERSION.class.getField("SDK_INT"), 17);

        assertThat(Utils.getScreenHeight(mockWindowManager), equalTo(2001));
    }

    @Test
    @Config(sdk = 30)
    public void testGetScreenSizeUsesMaximumWindowMetricsFromSdkInt30() {
        WindowManager mockWindowManager = mock(WindowManager.class);
        WindowMetrics mockMaximumWindowMetrics = mock(WindowMetrics.class);

        when(mockMaximumWindowMetrics.getBounds()).thenReturn(new Rect(0, 0, 2200, 2001));
        when(mockWindowManager.getMaximumWindowMetrics()).thenReturn(mockMaximumWindowMetrics);

        assertThat(Utils.getScreenWidth(mockWindowManager), equalTo(2200));
        assertThat(Utils.getScreenHeight(mockWindowManager), equalTo(2001));
        verify(mockWindowManager, never()).getCurrentWindowMetrics();
        verify(mockWindowManager, never()).getDefaultDisplay();
    }

    @Test
    @Config(sdk = 30)
    public void testGetWindowSizeUsesCurrentWindowMetricsFromSdkInt30() {
        WindowManager mockWindowManager = mock(WindowManager.class);
        WindowMetrics mockCurrentWindowMetrics = mock(WindowMetrics.class);

        when(mockCurrentWindowMetrics.getBounds()).thenReturn(new Rect(0, 0, 1100, 1001));
        when(mockWindowManager.getCurrentWindowMetrics()).thenReturn(mockCurrentWindowMetrics);

        assertThat(Utils.getWindowWidth(mockWindowManager), equalTo(1100));
        assertThat(Utils.getWindowHeight(mockWindowManager), equalTo(1001));
        verify(mockWindowManager, never()).getMaximumWindowMetrics();
        verify(mockWindowManager, never()).getDefaultDisplay();
    }

    @Test
    @Config(sdk = 30)
    public void testGetScreenSizeReturnsZeroWithoutWindowManager() {
        assertThat(Utils.getScreenWidth(null), equalTo(0));
        assertThat(Utils.getScreenHeight(null), equalTo(0));
        assertThat(Utils.getWindowWidth(null), equalTo(0));
        assertThat(Utils.getWindowHeight(null), equalTo(0));
    }

    @Test
    @Config(sdk = {30, 31, 34})
    public void getWindowManager_visualContextProvidesItsOwn() {
        Activity activity = spy(Robolectric.buildActivity(Activity.class).create().get());
        Object activityWindowManager = activity.getSystemService(Context.WINDOW_SERVICE);

        assertNotNull(activityWindowManager);
        Assert.assertSame(activityWindowManager, Utils.getWindowManager(activity));
        Assert.assertSame(activityWindowManager, Utils.getWindowManager(new ContextWrapper(activity)));
        verify(activity, never()).createWindowContext(anyInt(), any());
    }

    @Test
    @Config(sdk = {30, 31, 34})
    public void getWindowManager_applicationContextSharesOneWindowContext() {
        Context applicationContext = spy(RuntimeEnvironment.getApplication());
        doReturn(applicationContext).when(applicationContext).getApplicationContext();
        doThrow(new AssertionError("WindowManager requires a visual context"))
                .when(applicationContext).getSystemService(Context.WINDOW_SERVICE);
        Context serviceContext = mock(Context.class);
        when(serviceContext.getApplicationContext()).thenReturn(applicationContext);

        WindowManager windowManager = Utils.getWindowManager(applicationContext);

        assertNotNull(windowManager);
        Assert.assertSame(windowManager, Utils.getWindowManager(applicationContext));
        Assert.assertSame(windowManager, Utils.getWindowManager(serviceContext));
        verify(applicationContext, times(1)).createDisplayContext(any(Display.class));
        verify(applicationContext, never()).getSystemService(Context.WINDOW_SERVICE);
        verify(serviceContext, never()).getSystemService(anyString());
    }

    @Test
    @Config(sdk = {30, 31, 34})
    public void getWindowManager_windowContextFailureReturnsNullAndRetries() {
        Context applicationContext = mock(Context.class);
        DisplayManager displayManager = mock(DisplayManager.class);
        Display display = mock(Display.class);
        Context displayContext = mock(Context.class);
        Context windowContext = mock(Context.class);
        WindowManager windowManager = mock(WindowManager.class);
        when(applicationContext.getApplicationContext()).thenReturn(applicationContext);
        when(applicationContext.getSystemService(Context.DISPLAY_SERVICE)).thenReturn(displayManager);
        when(displayManager.getDisplay(Display.DEFAULT_DISPLAY)).thenReturn(display);
        when(applicationContext.createDisplayContext(display)).thenReturn(displayContext);
        when(displayContext.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION, null))
                .thenThrow(new UnsupportedOperationException("Too many unused window contexts"))
                .thenReturn(windowContext);
        when(windowContext.getSystemService(Context.WINDOW_SERVICE)).thenReturn(windowManager);

        assertNull(Utils.getWindowManager(applicationContext));
        Assert.assertSame(windowManager, Utils.getWindowManager(applicationContext));
        Assert.assertSame(windowManager, Utils.getWindowManager(applicationContext));
        verify(displayContext, times(2)).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION, null);
        verify(applicationContext, never()).getSystemService(Context.WINDOW_SERVICE);
    }

    @Test
    @Config(sdk = {19, 29})
    public void getWindowManager_belowApi30UsesContext() {
        Context applicationContext = mock(Context.class);
        WindowManager windowManager = mock(WindowManager.class);
        when(applicationContext.getSystemService(Context.WINDOW_SERVICE)).thenReturn(windowManager);

        Assert.assertSame(windowManager, Utils.getWindowManager(applicationContext));
        verify(applicationContext, never()).getSystemService(Context.DISPLAY_SERVICE);
        assertNull(Utils.getWindowManager(null));
    }

    @Test
    public void generateSHA1ByteTest() {
        byte[] array = {1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 3};
        assertNotEquals(array, Utils.generateSHA1(array));
    }

    @Test
    public void generateSHA1StringTest() {
        String test = "long_test_string";
        assertNotEquals(test, Utils.generateSHA1(test));
    }

    @Test
    public void byteArrayToHexStringTest() {
        String test = "TEST";
        assertEquals("54455354", Utils.byteArrayToHexString(test.getBytes()));
    }

    @Test
    public void md5Test() {
        assertEquals("", Utils.md5(""));
        assertNotEquals("", Utils.md5("test"));
        assertNotEquals("test", Utils.md5("test"));
    }

    @Test
    public void isVastWithVastData_ReturnTrue() throws IOException {
        String vast = ResourceUtils.convertResourceToString("ad_inline_sample.xml");
        assertTrue(Utils.isVast(vast));
    }

    @Test
    public void isVastWithVastDataContainsSingleQuotes_ReturnTrue() throws IOException {
        String vast = ResourceUtils.convertResourceToString("ad_inline_contains_single_quotes.xml");
        assertTrue(Utils.isVast(vast));
    }

    @Test
    public void isVastWithSelfClosingRoot_ReturnTrue() {
        assertTrue(Utils.isVast("<VAST version=\"4.3\"/>"));
        assertTrue(Utils.isVast("<VAST version='3.0' />"));
    }

    @Test
    public void isVastWithHtmlData_ReturnFalse() throws IOException {
        String html = ResourceUtils.convertResourceToString("ad_contains_iframe");
        assertFalse(Utils.isVast(html));
    }

    @Test
    public void isVastWithEmptyData_ReturnFalse() {
        assertFalse(Utils.isVast(""));
    }

    @Test
    public void getFileExtensionWithNullOrEmptyString_ReturnEmptyString() {
        assertTrue(Utils.getFileExtension(null).isEmpty());
        assertTrue(Utils.getFileExtension("").isEmpty());
    }

    @Test
    public void getFileExtensionWithEmptyLastPathSegment_ReturnEmptyString() {
        assertTrue(Utils.getFileExtension("https://prebid.com/").isEmpty());
    }

    @Test
    public void getFileExtensionWithoutExtension_ReturnEmptyString() {
        assertTrue(Utils.getFileExtension("http://prebid.com/prebidlogo").isEmpty());
    }

    @Test
    public void getFileExtensionWithExtension_ReturnExtensionString() {
        final String sampleUrl = "http://sample.com/logo.gif?someparam=param";

        assertEquals(".gif", Utils.getFileExtension(sampleUrl));
    }

    @Test
    public void clampAutoRefresh_UserValueGraterThanMax_ReturnMaxValue() {
        int refreshDelaySec = 130;
        int clampAutoRefresh = Utils.clampAutoRefresh(refreshDelaySec);

        assertEquals(PrebidMobile.AUTO_REFRESH_DELAY_MAX, clampAutoRefresh);
    }

    @Test
    public void clampAutoRefresh_UserValueSmallerThanMin_ReturnMinValue() {
        int refreshDelaySec = 14;
        int clampAutoRefresh = Utils.clampAutoRefresh(refreshDelaySec);

        assertEquals(PrebidMobile.AUTO_REFRESH_DELAY_MIN, clampAutoRefresh);
    }

    @Test
    public void clampAutoRefresh_UserValueInRange_ReturnUserValue() {
        int refreshDelaySec = 50;
        int clampAutoRefresh = Utils.clampAutoRefresh(refreshDelaySec);

        assertEquals(refreshDelaySec * 1000, clampAutoRefresh);
    }

    @Test
    public void createCloseView_UseConstructorOnlyWithContext_CreateViewWithDefaultSize() {
        Activity activity = Robolectric.buildActivity(Activity.class).get();

        View closeView = Utils.createCloseView(activity);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) (closeView.getLayoutParams());

        assertEquals(Gravity.RIGHT | Gravity.TOP, params.gravity);
        assertEquals(FrameLayout.LayoutParams.WRAP_CONTENT, params.width);
        assertEquals(FrameLayout.LayoutParams.WRAP_CONTENT, params.height);
    }

    @Test
    public void createCloseView_UseNullCloseButtonArea_CreateViewWithDefaultSize() {
        Activity activity = Robolectric.buildActivity(Activity.class).get();

        View closeView = Utils.createCloseView(activity, null);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) (closeView.getLayoutParams());

        assertEquals(Gravity.RIGHT | Gravity.TOP, params.gravity);
        assertEquals(FrameLayout.LayoutParams.WRAP_CONTENT, params.width);
        assertEquals(FrameLayout.LayoutParams.WRAP_CONTENT, params.height);
    }

    @Test
    public void createCloseView_UseCloseButtonAreaOutOfRange_CreateViewWithDefaultSize() {
        Activity activity = Robolectric.buildActivity(Activity.class).get();

        InterstitialDisplayPropertiesInternal properties = new InterstitialDisplayPropertiesInternal();
        properties.closeButtonArea = 0.0;
        View closeView = Utils.createCloseView(activity, properties);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) (closeView.getLayoutParams());

        assertEquals(Gravity.RIGHT | Gravity.TOP, params.gravity);
        assertEquals(FrameLayout.LayoutParams.WRAP_CONTENT, params.width);
        assertEquals(FrameLayout.LayoutParams.WRAP_CONTENT, params.height);
    }

    @Test
    public void createCloseView_UseCustomCloseButtonArea_CreateViewWithCalculatedSize() {
        Activity activity = Robolectric.buildActivity(Activity.class).get();

        InterstitialDisplayPropertiesInternal properties = new InterstitialDisplayPropertiesInternal();
        properties.closeButtonArea = 0.2;
        View closeView = Utils.createCloseView(activity, properties);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) (closeView.getLayoutParams());

        assertEquals(Gravity.RIGHT | Gravity.TOP, params.gravity);
        assertEquals(216, params.width);
        assertEquals(216, params.height);
        assertEquals(43, closeView.getPaddingTop());
    }

    @Test
    public void createCloseView_UseCustomPosition_CreateViewWithSetPosition() {
        Activity activity = Robolectric.buildActivity(Activity.class).get();

        InterstitialDisplayPropertiesInternal properties = new InterstitialDisplayPropertiesInternal();
        properties.closeButtonPosition = Position.TOP_LEFT;
        View closeView = Utils.createCloseView(activity, properties);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) (closeView.getLayoutParams());

        assertEquals(Gravity.LEFT | Gravity.TOP, params.gravity);
    }

    @Test
    public void createCloseView_UseWrongPosition_CreateViewWithDefaultTopRight() {
        Activity activity = Robolectric.buildActivity(Activity.class).get();

        InterstitialDisplayPropertiesInternal properties = new InterstitialDisplayPropertiesInternal();
        properties.closeButtonPosition = Position.BOTTOM;
        View closeView = Utils.createCloseView(activity, properties);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) (closeView.getLayoutParams());

        assertEquals(Gravity.RIGHT | Gravity.TOP, params.gravity);
    }

    @Test
    public void createCloseView_UseNullProperties_CreateViewWithDefaultTopRight() {
        Activity activity = Robolectric.buildActivity(Activity.class).get();

        View closeView = Utils.createCloseView(activity, null);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) (closeView.getLayoutParams());

        assertEquals(Gravity.RIGHT | Gravity.TOP, params.gravity);
    }

    @Test
    public void createSoundView_PositionsControlAtTopRight() {
        Activity activity = Robolectric.buildActivity(Activity.class).get();

        View soundView = Utils.createSoundView(activity);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) soundView.getLayoutParams();

        assertEquals(Gravity.RIGHT | Gravity.TOP, params.gravity);
    }

    @Test
    public void test_generateUUIDTimeBasedUniqueness() {
        int numberOfUUIDsToGenerate = 1000;
        Set<String> generatedUUIDs = new HashSet<>();

        for (int i = 0; i < numberOfUUIDsToGenerate; i++) {
            String uuid = Utils.generateUUIDTimeBased();
            assertNotNull(UUID.fromString(uuid)); // valid UUID
            assertEquals(4, UUID.fromString(uuid).version()); // version 4 (random-based)
            assertFalse(generatedUUIDs.contains(uuid)); // is unique
            generatedUUIDs.add(uuid);
        }
    }

}
