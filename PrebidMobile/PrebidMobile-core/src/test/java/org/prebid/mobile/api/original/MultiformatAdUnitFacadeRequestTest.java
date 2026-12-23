/*
 *    Copyright 2018-2026 Prebid.org, Inc.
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

package org.prebid.mobile.api.original;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.app.Activity;
import android.content.Context;

import org.assertj.core.util.Lists;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.prebid.mobile.VideoParameters;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.Imp;
import org.prebid.mobile.rendering.networking.parameters.AdRequestInput;
import org.prebid.mobile.rendering.networking.parameters.BasicParameterBuilder;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * The request a {@link PrebidAdUnit} sends for its {@link PrebidRequest}.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19)
public class MultiformatAdUnitFacadeRequestTest {

    private Context context;

    @Before
    public void setUp() {
        context = Robolectric.buildActivity(Activity.class).create().get();
    }

    // #1092: a rewarded video request was sent with instl = 0
    @Test
    public void rewardedVideoOnly_RequestedAsAnInterstitialRewardedVideo() {
        PrebidRequest request = new PrebidRequest();
        request.setRewarded(true);
        request.setVideoParameters(new VideoParameters(Lists.newArrayList("video/mp4")));

        Imp imp = buildImp(new MultiformatAdUnitFacade("configId", request));

        assertEquals(Integer.valueOf(1), imp.instl);
        assertEquals(Integer.valueOf(1), imp.rewarded);
        assertNull(imp.banner);
    }

    @Test
    public void videoOnly_NotInterstitial_RequestedWithInstl0() {
        PrebidRequest request = new PrebidRequest();
        request.setVideoParameters(new VideoParameters(Lists.newArrayList("video/mp4")));

        Imp imp = buildImp(new MultiformatAdUnitFacade("configId", request));

        assertEquals(Integer.valueOf(0), imp.instl);
    }

    private Imp buildImp(MultiformatAdUnitFacade adUnit) {
        AdRequestInput adRequestInput = new AdRequestInput();
        new BasicParameterBuilder(adUnit.getConfiguration(), context.getResources(), true)
                .appendBuilderParameters(adRequestInput);
        return adRequestInput.getBidRequest().getImp().get(0);
    }
}
