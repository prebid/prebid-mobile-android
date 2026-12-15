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
