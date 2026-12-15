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

package org.prebid.mobile.api.mediation;

import android.app.Activity;
import android.content.Context;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.prebid.mobile.PrebidMobile;
import org.prebid.mobile.ResultCode;
import org.prebid.mobile.Signals;
import org.prebid.mobile.api.data.BidInfo;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.original.OnFetchDemandResult;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.reflection.sdk.PrebidMobileReflection;
import org.prebid.mobile.rendering.bidding.config.MockMediationUtils;
import org.prebid.mobile.rendering.bidding.loader.BidLoader;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.Imp;
import org.prebid.mobile.rendering.networking.parameters.AdRequestInput;
import org.prebid.mobile.rendering.networking.parameters.BasicParameterBuilder;
import org.prebid.mobile.test.utils.WhiteBox;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.util.EnumSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.mock;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19)
public class MediationRewardedVideoAdUnitTest {

    private Context context;
    private MediationRewardedVideoAdUnit mopubRewardedAdUnit;

    @Before
    public void setUp() throws Exception {
        context = Robolectric.buildActivity(Activity.class).create().get();
        PrebidMobile.setPrebidServerAccountId("id");
        mopubRewardedAdUnit = new MediationRewardedVideoAdUnit(context, "config", new MockMediationUtils());
        WhiteBox.setInternalState(mopubRewardedAdUnit, "bidLoader", mock(BidLoader.class));
    }

    @After
    public void cleanup() {
        PrebidMobile.setPrebidServerAccountId(null);
        // setHost changes the shared Host.CUSTOM url, so restore the default empty one
        PrebidMobileReflection.setHost("");
    }

    // #1092: it was sent with instl = 0
    @Test
    public void requestedAsAnInterstitialRewardedVideo() {
        mopubRewardedAdUnit.initAdConfig("config", null);

        Imp imp = buildImp(mopubRewardedAdUnit.adUnitConfig);

        assertEquals(Integer.valueOf(1), imp.instl);
        assertEquals(Integer.valueOf(1), imp.rewarded);
        assertNull(imp.banner);
        assertEquals(Integer.valueOf(Signals.Plcmt.Interstitial.getValue()), imp.video.plcmt);
    }

    private Imp buildImp(AdUnitConfiguration config) {
        AdRequestInput adRequestInput = new AdRequestInput();
        new BasicParameterBuilder(config, context.getResources(), true).appendBuilderParameters(adRequestInput);
        return adRequestInput.getBidRequest().getImp().get(0);
    }

    @Test
    public void whenInitAdConfig_PrepareAdConfigForInterstitial() {
        mopubRewardedAdUnit.initAdConfig("config", null);
        AdUnitConfiguration adConfiguration = mopubRewardedAdUnit.adUnitConfig;
        assertEquals("config", adConfiguration.getConfigId());
        assertEquals(EnumSet.of(AdFormat.VAST), adConfiguration.getAdFormats());
        assertTrue(adConfiguration.isFullScreen());
        assertTrue(adConfiguration.isRewarded());
    }

    @Test
    public void fetchDemandBidInfo_ResponseReceived_ReturnsBidInfo() throws IOException {
        PrebidMobileReflection.setHost("https://test.com");
        OnFetchDemandResult listener = mock(OnFetchDemandResult.class);

        mopubRewardedAdUnit.fetchDemandBidInfo(listener);
        MediationBaseAdUnitTest.bidRequesterListener(mopubRewardedAdUnit)
                .onFetchCompleted(MediationBaseAdUnitTest.createBidResponse(mopubRewardedAdUnit));

        BidInfo bidInfo = MediationBaseAdUnitTest.captureBidInfo(listener);
        assertEquals(ResultCode.SUCCESS, bidInfo.getResultCode());
        assertEquals(Double.valueOf(0.15), bidInfo.getPrice());
        assertEquals("crid", bidInfo.getCreativeId());
    }

}
