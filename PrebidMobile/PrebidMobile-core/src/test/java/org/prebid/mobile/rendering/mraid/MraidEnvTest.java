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

package org.prebid.mobile.rendering.mraid;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.prebid.mobile.PrebidMobile;
import org.prebid.mobile.reflection.Reflection;
import org.prebid.mobile.rendering.sdk.ManagersResolver;
import org.prebid.mobile.rendering.sdk.deviceData.managers.UserConsentManager;
import org.prebid.mobile.rendering.utils.helpers.AdvertisingIdManager;

import static junit.framework.TestCase.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@RunWith(JUnit4.class)
public class MraidEnvTest {

    private static final String ADVERTISING_ID = "38400000-8cf0-11bd-b23e-10b96e40000d";

    @Before
    @After
    public void resetState() {
        Reflection.setVariableTo(ManagersResolver.getInstance(), "userConsentManager", null);
        Reflection.setStaticVariableTo(AdvertisingIdManager.class, "advertisingId", null);
    }

    @Test
    public void getWindowMraidEnv_ReturnProperlyFormedMraid() {
        String expectedValue = "window.MRAID_ENV = {"
                + "version: \"" + PrebidMobile.MRAID_VERSION + "\","
                + "sdk: \"" + PrebidMobile.SDK_NAME + "\","
                + "sdkVersion: \"" + PrebidMobile.SDK_VERSION + "\","
                + "appId: \"\","
                + "ifa: \"\","
                + "limitAdTracking: false,"
                + "};";

        assertEquals(expectedValue, MraidEnv.getWindowMraidEnv());
    }

    @Test
    public void getWindowMraidEnv_WithDeviceAccessConsent_ContainsAdvertisingId() {
        setAdvertisingIdAndConsent(true);

        assertTrue(MraidEnv.getWindowMraidEnv().contains("ifa: \"" + ADVERTISING_ID + "\","));
    }

    @Test
    public void getWindowMraidEnv_WithoutDeviceAccessConsent_HasEmptyAdvertisingId() {
        setAdvertisingIdAndConsent(false);

        String env = MraidEnv.getWindowMraidEnv();

        assertFalse(env.contains(ADVERTISING_ID));
        assertTrue(env, env.contains("ifa: \"\","));
    }

    private void setAdvertisingIdAndConsent(boolean canAccessDeviceData) {
        UserConsentManager consentManager = mock(UserConsentManager.class);
        when(consentManager.canAccessDeviceData()).thenReturn(canAccessDeviceData);
        Reflection.setVariableTo(ManagersResolver.getInstance(), "userConsentManager", consentManager);
        Reflection.setStaticVariableTo(
                AdvertisingIdManager.class,
                "advertisingId",
                new AdvertisingIdManager.AdvertisingId(ADVERTISING_ID, false)
        );
    }
}
