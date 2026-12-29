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

package org.prebid.mobile.rendering.networking.parameters;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.prebid.mobile.rendering.networking.parameters.BasicParameterBuilder.KEY_OM_PARTNER_NAME;
import static org.prebid.mobile.rendering.networking.parameters.BasicParameterBuilder.KEY_OM_PARTNER_VERSION;
import static org.prebid.mobile.rendering.networking.parameters.BasicParameterBuilder.VIDEO_INTERSTITIAL_PLAYBACK_END;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;

import androidx.annotation.NonNull;

import com.google.common.collect.Sets;

import org.assertj.core.util.Lists;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.prebid.mobile.AdSize;
import org.prebid.mobile.BannerAdUnit;
import org.prebid.mobile.BannerParameters;
import org.prebid.mobile.InterstitialAdUnit;
import org.prebid.mobile.LogUtil;
import org.prebid.mobile.EidsPlacement;
import org.prebid.mobile.api.eid.ExtendedId;
import org.prebid.mobile.ExternalUserId;
import org.prebid.mobile.NativeTitleAsset;
import org.prebid.mobile.PrebidMobile;
import org.prebid.mobile.RewardedVideoAdUnit;
import org.prebid.mobile.Signals;
import org.prebid.mobile.TargetingParams;
import org.prebid.mobile.VideoParameters;
import org.prebid.mobile.api.rendering.PrebidRenderer;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.data.AdUnitFormat;
import org.prebid.mobile.api.eid.ExtendedIdProvider;
import org.prebid.mobile.api.plugin.PluginCapability;
import org.prebid.mobile.api.rendering.pluginrenderer.PrebidMobilePluginRegister;
import org.prebid.mobile.api.rendering.pluginrenderer.PrebidMobilePluginRenderer;
import org.prebid.mobile.configuration.AdUnitConfiguration;
import org.prebid.mobile.configuration.NativeAdUnitConfiguration;
import org.prebid.mobile.rendering.bidding.data.bid.Prebid;
import org.prebid.mobile.rendering.models.AdPosition;
import org.prebid.mobile.rendering.models.PlacementType;
import org.prebid.mobile.rendering.models.openrtb.BidRequest;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.Ext;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.Imp;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.Native;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.PluginRendererList;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.User;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.devices.Geo;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.imps.Banner;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.imps.Video;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.source.Source;
import org.prebid.mobile.rendering.sdk.ManagersResolver;
import org.prebid.mobile.rendering.session.manager.OmAdSessionManager;
import org.prebid.mobile.rendering.utils.helpers.Utils;
import org.prebid.mobile.rendering.video.vast.Ad;
import org.prebid.mobile.testutils.FakePrebidMobilePluginRenderer;
import org.prebid.mobile.testutils.RecordingLogger;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 19, qualifiers = "w1920dp-h1080dp")
public class BasicParameterBuilderTest {

    private static final int VIDEO_INTERSTITIAL_PLACEMENT = 5;
    private static final float USER_LAT = 1;
    private static final float USER_LON = 0;
    private static final String USER_ID = "id";
    private static final String USER_KEYWORDS = "keywords";
    private static final String USER_CUSTOM = "custom";
    private static final String USER_BUYER_ID = "bid";
    /**
     * What master (before extended ID providers) sends in {@code user.ext.eids} and {@code user.eids}
     * for the input of the test that uses it, with SharedID replaced by a placeholder.
     */
    private static final String EXPECTED_EIDS_WITHOUT_PROVIDERS = "["
            + "{\"ext\":{\"rtiPartner\":\"TDID\"},\"uids\":[{\"atype\":1,\"id\":\"111111111111\"}],\"source\":\"adserver.org\"},"
            + "{\"uids\":[{\"atype\":2,\"id\":\"222\"}],\"source\":\"netid.de\"},"
            + "{\"mm\":3,\"uids\":[{\"atype\":3,\"id\":\"_fl7bV96WjZsbiUyQnJlQ3g4ckh5a1N\"}],\"source\":\"criteo.com\",\"matcher\":\"criteo.com\",\"inserter\":\"prebid.org\"},"
            + "{\"uids\":[{\"atype\":3,\"id\":\"AjfowMv4ZHZQJFM8TpiUnYEyA81Vdgg\"}],\"source\":\"liveramp.com\"},"
            + "SHARED_ID_JSON"
            + "]";
    private static final String EXPECTED_USER_WITHOUT_PROVIDERS =
            "{\"ext\":{\"eids\":" + EXPECTED_EIDS_WITHOUT_PROVIDERS + "},\"eids\":" + EXPECTED_EIDS_WITHOUT_PROVIDERS + "}";
    private PrebidMobilePluginRenderer otherPlugin = FakePrebidMobilePluginRenderer.getFakePrebidRenderer(null, null, true, "FakePlugin", "1.0");

    private Context context;

    private final boolean browserActivityAvailable = true;

    @Before
    public void setUp() throws Exception {
        context = Robolectric.buildActivity(Activity.class).create().get();
        ManagersResolver.getInstance().prepare(context);
        TargetingParams.setExternalUserIds(null);

        PrebidMobilePluginRegister.getInstance().unregisterAllPlugins();
        PrebidMobile.registerPluginRenderer(new PrebidRenderer());
    }

    @After
    public void cleanup() throws Exception {
        TargetingParams.clearUserKeywords();
        TargetingParams.setUserLatLng(null, null);
        TargetingParams.setExternalUserIds(null);
        TargetingParams.setOmidPartnerName(null);
        TargetingParams.setOmidPartnerVersion(null);
        TargetingParams.setGlobalOrtbConfig(null);
        TargetingParams.setUserExt(null);
        TargetingParams.setExternalUserIds(null);

        PrebidMobile.clearStoredBidResponses();
        PrebidMobile.setStoredAuctionResponse(null);
        PrebidMobile.setPrebidServerAccountId("");
        PrebidMobile.setAuctionSettingsId(null);

        PrebidMobilePluginRegister.getInstance().unregisterAllPlugins();
        TargetingParams.setSendSharedId(false);
        PluginCapability.EXTENDED_IDS.getRegistry().removeAll();
    }

    @Test
    public void banner_videoDimensionsNotSet_allImpsHaveDimensions() throws JSONException {
        final BannerAdUnit adUnit = new BannerAdUnit(
                "unitId",
                300,
                250,
                EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO)
        );
        final VideoParameters videoParameters = new VideoParameters(Lists.newArrayList("video/mp4"));
        adUnit.setVideoParameters(videoParameters);

        final BidRequest bidRequest = configIntoBidRequest(adUnit.getConfiguration());

        Imp imp = bidRequest.getImp().get(0);
        assertNotNull(imp);
        Banner banner = imp.banner;
        assertNotNull(banner);
        assertEquals("{\"format\":[{\"w\":300,\"h\":250}]}", banner.getJsonObject().toString());

        Video video = imp.video;
        assertNotNull(video);
        assertEquals("{\"delivery\":[3],\"w\":300,\"h\":250,\"mimes\":[\"video\\/mp4\"]}", video.getJsonObject().toString());
    }

    @Test
    public void multiformat_setAllParameterTypes_allTypesInRequestObject() throws JSONException {
        AdUnitConfiguration config = new AdUnitConfiguration();
        config.setIsOriginalAdUnit(true);

        BannerParameters bannerParams = new BannerParameters();
        bannerParams.setAdSizes(Sets.newHashSet(new AdSize(300, 250)));
        bannerParams.setApi(Lists.newArrayList(Signals.Api.MRAID_2, Signals.Api.MRAID_3));
        config.setBannerParameters(bannerParams);

        VideoParameters videoParameters = new VideoParameters(Lists.newArrayList("video/mp4"));
        videoParameters.setAdSize(new AdSize(320, 480));
        videoParameters.setApi(Lists.newArrayList(Signals.Api.OMID_1, Signals.Api.VPAID_1));
        videoParameters.setBattr(Lists.newArrayList(Signals.CreativeAttribute.Flashing, Signals.CreativeAttribute.Flickering));

        config.setVideoParameters(videoParameters);

        NativeAdUnitConfiguration nativeConfiguration = new NativeAdUnitConfiguration();
        NativeTitleAsset titleAsset = new NativeTitleAsset();
        titleAsset.setRequired(true);
        nativeConfiguration.addAsset(titleAsset);
        config.setNativeConfiguration(nativeConfiguration);

        config.setAdFormats(EnumSet.of(AdFormat.BANNER, AdFormat.VAST, AdFormat.NATIVE));


        BidRequest bidRequest = configIntoBidRequest(config);


        Imp imp = bidRequest.getImp().get(0);
        assertNotNull(imp);
        Banner banner = imp.banner;
        assertNotNull(banner);
        assertEquals("{\"format\":[{\"w\":300,\"h\":250}],\"api\":[5,6]}", banner.getJsonObject().toString());

        Video video = imp.video;
        assertNotNull(video);
        assertEquals("{\"delivery\":[3],\"battr\":[10],\"w\":320,\"h\":480,\"api\":[7,1],\"mimes\":[\"video\\/mp4\"]}", video.getJsonObject().toString());

        Native nativeObj = imp.nativeObj;
        assertNotNull(nativeObj);
        assertEquals("[7]", nativeObj.getJsonObject().getJSONArray("api").toString());
        assertFalse(new JSONObject(nativeObj.getJsonObject().getString("request")).has("api"));
    }

    @Test
    public void multiformat_globalAdPosition() {
        AdUnitConfiguration config = new AdUnitConfiguration();
        config.setAdPosition(AdPosition.FOOTER);

        BannerParameters bannerParams = new BannerParameters();
        config.setBannerParameters(bannerParams);

        VideoParameters videoParameters = new VideoParameters(Lists.newArrayList("video/mp4"));
        config.setVideoParameters(videoParameters);

        config.setAdFormats(EnumSet.of(AdFormat.BANNER, AdFormat.VAST));

        BidRequest bidRequest = configIntoBidRequest(config);
        Imp imp = bidRequest.getImp().get(0);
        assertNotNull(imp);
        Banner banner = imp.banner;
        assertNotNull(banner);
        assertEquals(Integer.valueOf(AdPosition.FOOTER.getValue()), banner.pos);

        Video video = imp.video;
        assertNotNull(video);
        assertEquals(Integer.valueOf(AdPosition.FOOTER.getValue()), video.pos);
    }

    private BidRequest configIntoBidRequest(AdUnitConfiguration config) {
        BasicParameterBuilder builder = new BasicParameterBuilder(
                config,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        return adRequestInput.getBidRequest();
    }

    @Test
    public void sourceOmidValues_originalApi_customValues() throws JSONException {
        AdUnitConfiguration config = new AdUnitConfiguration();
        config.setAdFormat(AdFormat.BANNER);
        config.setIsOriginalAdUnit(true);

        TargetingParams.setOmidPartnerName("testOmidValue");
        TargetingParams.setOmidPartnerVersion("testOmidVersion");

        BasicParameterBuilder builder = new BasicParameterBuilder(config,
            context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        Source source = adRequestInput.getBidRequest().getSource();
        assertEquals(adRequestInput.getBidRequest().getId(), source.getTid());

        JSONObject sourceExtJson = source.getJsonObject().getJSONObject("ext");
        assertEquals("testOmidValue", sourceExtJson.getString("omidpn"));
        assertEquals("testOmidVersion", sourceExtJson.getString("omidpv"));
    }

    @Test
    public void sourceOmidValues_originalApi_emptyValues() throws JSONException {
        AdUnitConfiguration config = new AdUnitConfiguration();
        config.setAdFormat(AdFormat.BANNER);
        config.setIsOriginalAdUnit(true);

        BasicParameterBuilder builder = new BasicParameterBuilder(config,
            context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        Source source = adRequestInput.getBidRequest().getSource();
        assertEquals(adRequestInput.getBidRequest().getId(), source.getTid());

        assertFalse(source.getJsonObject().has("ext"));
    }

    @Test
    public void sourceOmidValues_renderingApi_customValues() throws JSONException {
        AdUnitConfiguration config = new AdUnitConfiguration();
        config.setAdFormat(AdFormat.BANNER);
        config.setIsOriginalAdUnit(false);

        TargetingParams.setOmidPartnerName("testOmidValue");
        TargetingParams.setOmidPartnerVersion("testOmidVersion");

        BasicParameterBuilder builder = new BasicParameterBuilder(config,
            context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        Source source = adRequestInput.getBidRequest().getSource();
        assertEquals(adRequestInput.getBidRequest().getId(), source.getTid());

        JSONObject sourceExtJson = source.getJsonObject().getJSONObject("ext");
        assertEquals("testOmidValue", sourceExtJson.getString("omidpn"));
        assertEquals("testOmidVersion", sourceExtJson.getString("omidpv"));
    }

    @Test
    public void sourceOmidValues_renderingApi_defaultValues() throws JSONException {
        AdUnitConfiguration config = new AdUnitConfiguration();
        config.setAdFormat(AdFormat.BANNER);
        config.setIsOriginalAdUnit(false);

        BasicParameterBuilder builder = new BasicParameterBuilder(config,
            context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        Source source = adRequestInput.getBidRequest().getSource();
        assertEquals(adRequestInput.getBidRequest().getId(), source.getTid());

        JSONObject sourceExtJson = source.getJsonObject().getJSONObject("ext");
        assertEquals("Prebid", sourceExtJson.getString("omidpn"));
        assertEquals(PrebidMobile.SDK_VERSION, sourceExtJson.getString("omidpv"));
    }

    @Test
    public void whenAppendParametersAndBannerType_ImpWithValidBannerObject() throws JSONException {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.BANNER);
        adConfiguration.addSize(new AdSize(320, 50));
        adConfiguration.setPbAdSlot("12345");
        PrebidMobile.addStoredBidResponse("bidderTest", "123456");
        PrebidMobile.setStoredAuctionResponse("storedResponse");

        BasicParameterBuilder builder = new BasicParameterBuilder(
                adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        BidRequest actualBidRequest = adRequestInput.getBidRequest();
        BidRequest expectedBidRequest = getExpectedBidRequest(adConfiguration, actualBidRequest.getId());

        assertEquals(expectedBidRequest.getJsonObject().toString(), actualBidRequest.getJsonObject().toString());
        Imp actualImp = actualBidRequest.getImp().get(0);
        assertNotNull(actualImp.banner);
        assertTrue(actualImp.banner.getFormats().containsAll(expectedBidRequest.getImp().get(0).banner.getFormats()));
        assertNull(actualImp.video);
        assertEquals(1, actualImp.secure.intValue());
        assertEquals(0, actualImp.instl.intValue());
    }

    @Test
    public void setGpid_gpidPresentInRequest() {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        String expectedGpid = "/12345/home_screen#identifier";
        adConfiguration.setGpid(expectedGpid);

        BasicParameterBuilder builder = new BasicParameterBuilder(
                adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest actualBidRequest = adRequestInput.getBidRequest();
        Imp imp = actualBidRequest.getImp().get(0);
        String gpid = (String) imp.getExt().getMap().get("gpid");
        assertEquals(expectedGpid, gpid);
    }

    @Test
    public void setImpOrtbConfig_configPresentInRequest() {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        String ortbConfig = "{\"arbitraryparamkey1\":\"arbitraryparamvalue1\",\"ext\":{\"otherExtParam\":\"otherParam\"}}";
        TargetingParams.setGlobalOrtbConfig(ortbConfig);

        BasicParameterBuilder builder = new BasicParameterBuilder(
                adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest actualBidRequest = adRequestInput.getBidRequest();
        try {
            assertEquals("arbitraryparamvalue1", actualBidRequest.getJsonObject().getString("arbitraryparamkey1"));
            assertEquals("otherParam", actualBidRequest.getJsonObject().getJSONObject("ext").getString("otherExtParam"));
        } catch (Exception e) {
            fail();
        }
    }

    @Test
    public void setImpOrtbConfig_invalidJSONInRequest() {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        String ortbConfig = "\"arbitraryparamkey1\":\"arbitraryparamvalue1\"}";
        adConfiguration.setImpOrtbConfig(ortbConfig);

        BasicParameterBuilder builder = new BasicParameterBuilder(
                adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest actualBidRequest = adRequestInput.getBidRequest();
        try {
            assertFalse(actualBidRequest.getJsonObject().has("arbitraryparamkey1"));;
        } catch (Exception e) {
            fail();
        }
    }

    @Test
    public void setImpOrtbConfig_illegalParametersPresentInRequest() {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        String ortbConfig = "{\"arbitraryparamkey1\":\"arbitraryparamvalue1\", \"ext\":{\"otherExtParam\":\"otherParam\"}}";
        TargetingParams.setGlobalOrtbConfig(ortbConfig);

        BasicParameterBuilder builder = new BasicParameterBuilder(
                adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest actualBidRequest = adRequestInput.getBidRequest();
        try {
            assertEquals("arbitraryparamvalue1", actualBidRequest.getJsonObject().getString("arbitraryparamkey1"));
            assertEquals("otherParam", actualBidRequest.getJsonObject().getJSONObject("ext").getString("otherExtParam"));
        } catch (Exception e) {
            fail();
        }
    }

    @Test
    public void setOrtbConfigForAllLevels_mergedInRequest() throws JSONException {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        String impORTB = """
        {
           "id": "imp1",
           "native": { "request": "placeholder" }
        }
        """;
        String globalAdUnitORTB = """
        {
           "imp": [{"id": "global_ad_unit_imp", "banner": {"format": [{"w": 300, "h": 250}]}}]
        }
        """;
        String globalORTB = """
        {
           "imp": [{"id": "global_imp", "banner": {"format": [{"w": 320, "h": 50}]}}]
        }
        """;

        adConfiguration.setImpOrtbConfig(impORTB);
        adConfiguration.setGlobalOrtbConfig(globalAdUnitORTB);
        TargetingParams.setGlobalOrtbConfig(globalORTB);

        BasicParameterBuilder builder = new BasicParameterBuilder(
                adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest actualBidRequest = adRequestInput.getBidRequest();

        try {
            JSONArray imps = actualBidRequest.getJsonObject().getJSONArray("imp");

            int bannersCount = 0;
            int nativeCount = 0;

            for (int i = 0; i < imps.length(); i++) {
                JSONObject imp = imps.getJSONObject(i);

                if (imp.has("banner")) bannersCount++;
                if (imp.has("native")) {
                    nativeCount++;
                    assertEquals("imp1", imp.get("id"));
                }
            }

            assertEquals(3, imps.length());
            assertEquals(2, bannersCount);
            assertEquals(1, nativeCount);
        } catch (Exception e) {
            fail();
        }
    }

    @Test
    public void setGlobalOrtbConfigs_adUnitLevelTakesPrecedence() throws JSONException {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();

        String globalORTB = """
        {
            "user": {
                "id": "12345",
                "ext": {
                    "otherField": "globalValue"
                }
            },
            "ext": {
                "prebid": {
                    "sharedField": "globalSharedValue",
                    "globalConfig": "globalValue"
                }
            }
        }
        """;

        String globalAdUnitORTB = """
        {
            "user": {
                "id": "98765",
                "ext": {
                    "otherField": "adUnitValue"
                }
            },
            "ext": {
                "prebid": {
                    "sharedField": "adUnitSharedValue"
                }
            }
        }
        """;

        adConfiguration.setGlobalOrtbConfig(globalAdUnitORTB);
        TargetingParams.setGlobalOrtbConfig(globalORTB);

        BasicParameterBuilder builder = new BasicParameterBuilder(
                adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest actualBidRequest = adRequestInput.getBidRequest();

        try {
            JSONObject object = actualBidRequest.getJsonObject();
            JSONObject prebid = object.getJSONObject("ext").getJSONObject("prebid");
            assertEquals("adUnitSharedValue", prebid.getString("sharedField"));
            assertEquals("globalValue", prebid.getString("globalConfig"));

            JSONObject user = object.getJSONObject("user");
            JSONObject userExt = user.getJSONObject("ext");
            assertEquals("98765", user.get("id"));
            assertEquals("adUnitValue", userExt.get("otherField"));
        } catch (Exception e) {
            fail();
        }
    }

    @Test
    public void whenAppendParametersAndBInterstitialType_ImpWithValidBannerObject()
    throws JSONException {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.INTERSTITIAL);
        adConfiguration.setAdPosition(AdPosition.FULLSCREEN);

        BasicParameterBuilder builder = new BasicParameterBuilder(adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest actualBidRequest = adRequestInput.getBidRequest();
        BidRequest expectedBidRequest = getExpectedBidRequest(adConfiguration, actualBidRequest.getId());

        assertEquals(expectedBidRequest.getJsonObject().toString(), actualBidRequest.getJsonObject().toString());
        Imp actualImp = actualBidRequest.getImp().get(0);
        assertNotNull(actualImp.banner);

        assertTrue(actualImp.banner.getFormats().isEmpty());
        assertNull(actualImp.video);
        assertEquals(1, actualImp.secure.intValue());
        assertEquals(1, actualImp.instl.intValue());
    }

    @Test
    public void whenAppendParametersAndVastWithoutPlacementType_ImpWithValidVideoObject()
    throws JSONException {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.VAST);
        adConfiguration.setAdPosition(AdPosition.FULLSCREEN);

        BasicParameterBuilder builder = new BasicParameterBuilder(adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest actualBidRequest = adRequestInput.getBidRequest();

        Imp actualImp = actualBidRequest.getImp().get(0);
        assertNotNull(actualImp.video);
        assertNull(actualImp.banner);
        assertNull(actualImp.secure);
        assertNull(actualImp.video.w);
        assertNull(actualImp.video.h);
        assertEquals(VIDEO_INTERSTITIAL_PLACEMENT, actualImp.video.placement.intValue());
        assertEquals(0, actualImp.instl.intValue());
    }

    @Test
    public void whenAppendParametersAndVastWithPlacementType_ImpWithValidVideoObject()
    throws JSONException {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.VAST);
        adConfiguration.setPlacementType(PlacementType.IN_BANNER);
        adConfiguration.setAdPosition(AdPosition.FULLSCREEN);
        adConfiguration.addSize(new AdSize(300, 250));

        BasicParameterBuilder builder = new BasicParameterBuilder(adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest actualBidRequest = adRequestInput.getBidRequest();
        BidRequest expectedBidRequest = getExpectedBidRequest(adConfiguration, actualBidRequest.getId());

        assertEquals(expectedBidRequest.getJsonObject().toString(), actualBidRequest.getJsonObject().toString());
        Imp actualImp = actualBidRequest.getImp().get(0);
        assertNotNull(actualImp.video);
        assertNull(actualImp.banner);
        assertNull(actualImp.secure);
        assertEquals(0, actualImp.instl.intValue());
        assertEquals(300, actualImp.video.w.intValue());
        assertEquals(250, actualImp.video.h.intValue());
        assertNotEquals(VIDEO_INTERSTITIAL_PLACEMENT, actualImp.video.placement.intValue());
    }

    @Test
    public void whenAppendParametersAndCoppaTrue_CoppaEqualsOne() {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.BANNER);
        adConfiguration.addSize(new AdSize(320, 50));

        BasicParameterBuilder builder = new BasicParameterBuilder(adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest actualBidRequest = adRequestInput.getBidRequest();
        assertNull(actualBidRequest.getRegs().coppa);
    }

    @Test
    public void whenAppendParametersAndCoppaFalse_CoppaNull() {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.BANNER);
        adConfiguration.addSize(new AdSize(320, 50));

        BasicParameterBuilder builder = new BasicParameterBuilder(adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest actualBidRequest = adRequestInput.getBidRequest();
        assertNull(actualBidRequest.getRegs().coppa);
    }

    @Test
    public void whenAppendParametersAndTargetingParamsWereSet_TargetingParamsWereAppend()
    throws JSONException {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.BANNER);
        adConfiguration.addSize(new AdSize(320, 50));

        TargetingParams.addUserKeyword(USER_KEYWORDS);
        TargetingParams.setUserExt(new Ext());
        TargetingParams.setUserLatLng(USER_LAT, USER_LON);


        ExternalUserId.UniqueId uid1 = new ExternalUserId.UniqueId("11", 111);
        uid1.setExt(new HashMap() {{
            put("category", "shopping");
        }});
        ExternalUserId.UniqueId uid2 = new ExternalUserId.UniqueId("12", 222);
        ExternalUserId id1 = new ExternalUserId("adserver1.com", Arrays.asList(uid1, uid2));
        id1.setExt(new HashMap() {{
            put("user", "1000");
        }});

        ExternalUserId.UniqueId uid3 = new ExternalUserId.UniqueId("22", 333);
        ExternalUserId id2 = new ExternalUserId("adserver2.com", List.of(uid3));

        // With empty unique ids, must be ignored
        ExternalUserId id3 = new ExternalUserId("adserver3.com", List.of());

        TargetingParams.setExternalUserIds(Arrays.asList(id1, id2, id3));

        BasicParameterBuilder builder = new BasicParameterBuilder(adConfiguration,
                context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        User actualUser = adRequestInput.getBidRequest().getUser();
        User expectedUser = getExpectedUser();
        assertEquals(expectedUser.getJsonObject().toString(), actualUser.getJsonObject().toString());
    }

    @Test
    public void whenAppendParametersWithExternalUserIds_SharedUserExtIsNotModified() throws JSONException {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.BANNER);
        adConfiguration.addSize(new AdSize(320, 50));

        Ext publisherUserExt = new Ext();
        publisherUserExt.put("custom", "value");
        TargetingParams.setUserExt(publisherUserExt);
        TargetingParams.setExternalUserIds(List.of(
                new ExternalUserId("adserver1.com", List.of(new ExternalUserId.UniqueId("11", 1)))
        ));

        AdRequestInput firstRequest = new AdRequestInput();
        new BasicParameterBuilder(adConfiguration, context.getResources(), browserActivityAvailable)
                .appendBuilderParameters(firstRequest);

        JSONObject firstUserExt = firstRequest.getBidRequest().getUser().getJsonObject().getJSONObject("ext");
        assertTrue(firstUserExt.has("eids"));
        assertFalse(publisherUserExt.getMap().containsKey("eids"));

        TargetingParams.setExternalUserIds(null);
        AdRequestInput secondRequest = new AdRequestInput();
        new BasicParameterBuilder(adConfiguration, context.getResources(), browserActivityAvailable)
                .appendBuilderParameters(secondRequest);

        JSONObject secondUserExt = secondRequest.getBidRequest().getUser().getJsonObject().getJSONObject("ext");
        assertEquals("value", secondUserExt.getString("custom"));
        assertFalse(secondUserExt.has("eids"));
    }

    @Test
    public void whenExtendedIdProviderSuppliesOpenRtb26Eid_provenanceFieldsReachUserEids() throws JSONException {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.BANNER);
        adConfiguration.addSize(new AdSize(320, 50));

        ExternalUserId eid = new ExternalUserId(
                "id5-sync.com",
                List.of(new ExternalUserId.UniqueId("id5-value", 1))
        );
        eid.setInserter("prebid.org");
        eid.setMatcher("id5-sync.com");
        eid.setMm(3);

        ExtendedIdProvider provider = new TestExtendedIdProvider("test-provider", eid);

        PrebidMobile.setEidsPlacement(EidsPlacement.COMPATIBLE);
        PrebidMobile.registerPlugin(provider, PluginCapability.EXTENDED_IDS);
        try {
            AdRequestInput adRequestInput = new AdRequestInput();
            new BasicParameterBuilder(adConfiguration, context.getResources(), browserActivityAvailable)
                    .appendBuilderParameters(adRequestInput);

            // getJsonObject() runs placeEids(), which promotes EIDs to user.eids (OpenRTB 2.6).
            JSONObject user = adRequestInput.getBidRequest().getJsonObject().getJSONObject("user");

            JSONObject userEid = findEidBySource(user.getJSONArray("eids"), "id5-sync.com");
            assertNotNull(userEid);
            assertEquals("prebid.org", userEid.getString("inserter"));
            assertEquals("id5-sync.com", userEid.getString("matcher"));
            assertEquals(3, userEid.getInt("mm"));
            assertEquals("id5-value", userEid.getJSONArray("uids").getJSONObject(0).getString("id"));

            // COMPATIBLE placement mirrors the same provenance fields into user.ext.eids (OpenRTB 2.5).
            JSONObject extEid = findEidBySource(user.getJSONObject("ext").getJSONArray("eids"), "id5-sync.com");
            assertNotNull(extEid);
            assertEquals("prebid.org", extEid.getString("inserter"));
            assertEquals("id5-sync.com", extEid.getString("matcher"));
            assertEquals(3, extEid.getInt("mm"));
        } finally {
            PrebidMobile.unregisterPlugin(provider, PluginCapability.EXTENDED_IDS);
            PrebidMobile.setEidsPlacement(EidsPlacement.COMPATIBLE);
        }
    }

    @Test
    public void whenExtendedIdProvidersRegistered_staticAndSharedIdComeFirstAndDuplicateSourcesAreSkipped() throws JSONException {
        TargetingParams.addExternalUserId(new ExternalUserId("static.com", List.of(new ExternalUserId.UniqueId("static", 1))));
        TargetingParams.setSendSharedId(true);
        PrebidMobile.registerPlugin(new TestExtendedIdProvider(
                "first",
                new ExternalUserId("static.com", List.of(new ExternalUserId.UniqueId("first-static", 1))),
                new ExternalUserId("vendor.com", List.of(new ExternalUserId.UniqueId("first-vendor", 1)))
        ), PluginCapability.EXTENDED_IDS);
        PrebidMobile.registerPlugin(new TestExtendedIdProvider(
                "second",
                new ExternalUserId("vendor.com", List.of(new ExternalUserId.UniqueId("second-vendor", 1))),
                new ExternalUserId("pubcid.org", List.of(new ExternalUserId.UniqueId("second-shared", 1))),
                ExtendedId.wrap(new JSONObject("{\"source\":\"raw.com\",\"uids\":[{\"id\":\"raw\",\"atype\":3}]}"))
        ), PluginCapability.EXTENDED_IDS);

        JSONArray eids = buildUserExtEids();

        assertEquals(4, eids.length());
        assertEquals("static.com", eids.getJSONObject(0).getString("source"));
        assertEquals("static", firstUid(eids.getJSONObject(0)));
        assertEquals("pubcid.org", eids.getJSONObject(1).getString("source"));
        assertEquals(TargetingParams.getSharedId().getUniqueIds().get(0).getId(), firstUid(eids.getJSONObject(1)));
        assertEquals("vendor.com", eids.getJSONObject(2).getString("source"));
        assertEquals("first-vendor", firstUid(eids.getJSONObject(2)));
        assertEquals("raw.com", eids.getJSONObject(3).getString("source"));
        assertEquals("raw", firstUid(eids.getJSONObject(3)));
        assertEquals(3, eids.getJSONObject(3).getJSONArray("uids").getJSONObject(0).getInt("atype"));
    }

    @Test
    public void whenExtendedIdJsonThrowsOrIsEmpty_onlyThatIdIsSkipped() throws JSONException {
        ExtendedId throwing = new ExtendedId() {
            @NonNull
            @Override
            public String getSource() {
                return "throwing.com";
            }

            @Override
            public JSONObject getJson() {
                throw new IllegalStateException("boom");
            }
        };
        ExtendedId empty = new ExtendedId() {
            @NonNull
            @Override
            public String getSource() {
                return "empty.com";
            }

            @Override
            public JSONObject getJson() {
                return new JSONObject();
            }
        };
        PrebidMobile.registerPlugin(new TestExtendedIdProvider(
                "vendor",
                throwing,
                empty,
                new ExternalUserId("good.com", List.of(new ExternalUserId.UniqueId("good", 1)))
        ), PluginCapability.EXTENDED_IDS);

        JSONArray eids = buildUserExtEids();

        assertEquals(1, eids.length());
        assertEquals("good.com", eids.getJSONObject(0).getString("source"));
    }

    @Test
    public void whenNoExtendedIdProviderRegistered_userIsTheSameAsBeforeProviders() throws JSONException {
        // The expected JSON is what master (before extended ID providers) builds for the same input,
        // with SharedID replaced by a placeholder because its value is random.
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.BANNER);
        adConfiguration.addSize(new AdSize(320, 50));

        ExternalUserId id1 = new ExternalUserId("adserver.org", List.of(new ExternalUserId.UniqueId("111111111111", 1)));
        id1.setExt(new HashMap<String, Object>() {{
            put("rtiPartner", "TDID");
        }});
        ExternalUserId id2 = new ExternalUserId("netid.de", List.of(new ExternalUserId.UniqueId("999888777", 2)));
        ExternalUserId id3 = new ExternalUserId("criteo.com", List.of(new ExternalUserId.UniqueId("_fl7bV96WjZsbiUyQnJlQ3g4ckh5a1N", 3)));
        id3.setInserter("prebid.org");
        id3.setMatcher("criteo.com");
        id3.setMm(3);
        ExternalUserId id4 = new ExternalUserId("liveramp.com", List.of(new ExternalUserId.UniqueId("AjfowMv4ZHZQJFM8TpiUnYEyA81Vdgg", 3)));
        // No unique IDs, so it is not sent.
        ExternalUserId id5 = new ExternalUserId("adserver3.com", List.of());
        // The same source as id2, so it replaces id2.
        ExternalUserId id6 = new ExternalUserId("netid.de", List.of(new ExternalUserId.UniqueId("222", 2)));
        TargetingParams.setExternalUserIds(Arrays.asList(id1, id2, id3, id4, id5, id6));
        TargetingParams.setSendSharedId(true);

        AdRequestInput adRequestInput = new AdRequestInput();
        new BasicParameterBuilder(adConfiguration, context.getResources(), browserActivityAvailable)
                .appendBuilderParameters(adRequestInput);

        String user = adRequestInput.getBidRequest().getJsonObject().getJSONObject("user").toString();
        String sharedId = TargetingParams.getSharedId().getJson().toString();
        assertEquals(EXPECTED_USER_WITHOUT_PROVIDERS, user.replace(sharedId, "SHARED_ID_JSON"));
    }

    @Test
    public void whenEidsPlacementIsOpenRtb26_providerIdsAreOnlyInUserEids() throws JSONException {
        TargetingParams.addExternalUserId(new ExternalUserId("static.com", List.of(new ExternalUserId.UniqueId("static", 1))));
        PrebidMobile.registerPlugin(new TestExtendedIdProvider(
                "vendor",
                new ExternalUserId("vendor.com", List.of(new ExternalUserId.UniqueId("vendor", 1)))
        ), PluginCapability.EXTENDED_IDS);
        PrebidMobile.setEidsPlacement(EidsPlacement.OPEN_RTB_2_6);
        try {
            JSONObject user = buildUser();

            JSONArray eids = user.getJSONArray("eids");
            assertEquals(2, eids.length());
            assertEquals("static", firstUid(findEidBySource(eids, "static.com")));
            assertEquals("vendor", firstUid(findEidBySource(eids, "vendor.com")));
            assertFalse(user.has("ext") && user.getJSONObject("ext").has("eids"));
        } finally {
            PrebidMobile.setEidsPlacement(EidsPlacement.COMPATIBLE);
        }
    }

    @Test
    public void whenExternalUserIdHasEmptySource_itIsNotSent() throws JSONException {
        TargetingParams.addExternalUserId(new ExternalUserId("", List.of(new ExternalUserId.UniqueId("empty", 1))));
        TargetingParams.addExternalUserId(new ExternalUserId("good.com", List.of(new ExternalUserId.UniqueId("good", 1))));

        JSONArray eids = buildUserExtEids();

        assertEquals(1, eids.length());
        assertEquals("good.com", eids.getJSONObject(0).getString("source"));
    }

    @Test
    public void whenEveryExtendedIdIsDropped_noEidsAreSent() throws JSONException {
        TargetingParams.addExternalUserId(new ExternalUserId("", List.of(new ExternalUserId.UniqueId("empty", 1))));
        TargetingParams.addExternalUserId(new ExternalUserId("no-uids.com", List.of()));
        PrebidMobile.registerPlugin(new TestExtendedIdProvider(
                "vendor",
                new ExternalUserId("vendor.com", List.of())
        ), PluginCapability.EXTENDED_IDS);

        JSONObject user = buildUser();

        assertFalse(user.has("eids"));
        assertFalse(user.has("ext") && user.getJSONObject("ext").has("eids"));
    }

    @Test
    public void whenFirstProviderIdIsInvalid_aLaterProviderIdFromTheSameSourceIsSent() throws JSONException {
        PrebidMobile.registerPlugin(new TestExtendedIdProvider(
                "first",
                new ExternalUserId("id5-sync.com", List.of())
        ), PluginCapability.EXTENDED_IDS);
        PrebidMobile.registerPlugin(new TestExtendedIdProvider(
                "second",
                new ExternalUserId("id5-sync.com", List.of(new ExternalUserId.UniqueId("second", 1)))
        ), PluginCapability.EXTENDED_IDS);

        JSONArray eids = buildUserExtEids();

        assertEquals(1, eids.length());
        assertEquals("id5-sync.com", eids.getJSONObject(0).getString("source"));
        assertEquals("second", firstUid(eids.getJSONObject(0)));
    }

    @Test
    public void whenPublisherUserExtHasEids_theSdkIdsAreAppendedAfterThem() throws JSONException {
        JSONArray publisherEids = new JSONArray()
                .put(new JSONObject("{\"source\":\"publisher.com\",\"uids\":[{\"id\":\"publisher\",\"atype\":1}]}"));
        Ext publisherUserExt = new Ext();
        publisherUserExt.put("eids", publisherEids);
        TargetingParams.setUserExt(publisherUserExt);
        TargetingParams.addExternalUserId(new ExternalUserId("static.com", List.of(new ExternalUserId.UniqueId("static", 1))));
        PrebidMobile.registerPlugin(new TestExtendedIdProvider(
                "vendor",
                new ExternalUserId("vendor.com", List.of(new ExternalUserId.UniqueId("vendor", 1)))
        ), PluginCapability.EXTENDED_IDS);

        JSONArray eids = buildUserExtEids();

        assertEquals(3, eids.length());
        assertEquals("publisher", firstUid(eids.getJSONObject(0)));
        assertEquals("static", firstUid(eids.getJSONObject(1)));
        assertEquals("vendor", firstUid(eids.getJSONObject(2)));
        // The publisher's own array is not changed.
        assertEquals(1, publisherEids.length());
    }

    @Test
    public void whenStaticIdJsonCantBeEncoded_itIsSkippedAndTheRequestIsStillEncoded() throws JSONException {
        ExternalUserId notEncodable = new ExternalUserId("nan.com", List.of(new ExternalUserId.UniqueId("nan", 1)));
        HashMap<String, Object> ext = new HashMap<>();
        ext.put("score", Double.NaN);
        notEncodable.setExt(ext);
        TargetingParams.addExternalUserId(notEncodable);
        TargetingParams.addExternalUserId(new ExternalUserId("static.com", List.of(new ExternalUserId.UniqueId("static", 1))));

        AdRequestInput adRequestInput = buildRequest();
        String request = adRequestInput.getBidRequest().getJsonObject().toString();

        assertNotNull(request);
        JSONArray eids = new JSONObject(request).getJSONObject("user").getJSONArray("eids");
        assertEquals(1, eids.length());
        assertEquals("static.com", eids.getJSONObject(0).getString("source"));
    }

    private AdRequestInput buildRequest() {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.BANNER);
        adConfiguration.addSize(new AdSize(320, 50));

        AdRequestInput adRequestInput = new AdRequestInput();
        new BasicParameterBuilder(adConfiguration, context.getResources(), browserActivityAvailable)
                .appendBuilderParameters(adRequestInput);
        return adRequestInput;
    }

    /**
     * Returns {@code user} as it is sent, after the EIDs are placed for the EID placement.
     */
    private JSONObject buildUser() throws JSONException {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.BANNER);
        adConfiguration.addSize(new AdSize(320, 50));

        AdRequestInput adRequestInput = new AdRequestInput();
        new BasicParameterBuilder(adConfiguration, context.getResources(), browserActivityAvailable)
                .appendBuilderParameters(adRequestInput);
        return adRequestInput.getBidRequest().getJsonObject().getJSONObject("user");
    }

    private JSONArray buildUserExtEids() throws JSONException {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.BANNER);
        adConfiguration.addSize(new AdSize(320, 50));

        AdRequestInput adRequestInput = new AdRequestInput();
        new BasicParameterBuilder(adConfiguration, context.getResources(), browserActivityAvailable)
                .appendBuilderParameters(adRequestInput);
        return adRequestInput.getBidRequest().getUser().getJsonObject().getJSONObject("ext").getJSONArray("eids");
    }

    private static String firstUid(JSONObject eid) throws JSONException {
        return eid.getJSONArray("uids").getJSONObject(0).getString("id");
    }

    private static class TestExtendedIdProvider implements ExtendedIdProvider {

        private final Info info;
        private final List<ExtendedId> ids;

        TestExtendedIdProvider(String name, ExtendedId... ids) {
            this.info = new Info(name, "1.0");
            this.ids = Arrays.asList(ids);
        }

        @NonNull
        @Override
        public Info getProviderInfo() {
            return info;
        }

        @NonNull
        @Override
        public List<ExtendedId> getExtendedIds() {
            return ids;
        }
    }

    private static JSONObject findEidBySource(JSONArray eids, String source) throws JSONException {
        for (int i = 0; i < eids.length(); i++) {
            JSONObject eid = eids.getJSONObject(i);
            if (source.equals(eid.optString("source"))) {
                return eid;
            }
        }
        return null;
    }

    @Test
    public void whenAppendParametersAndUseExternalBrowserFalseAndBrowserActivityAvailable_ClickBrowserEqualsZero() {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.BANNER);
        adConfiguration.addSize(new AdSize(320, 50));


        BasicParameterBuilder builder = new BasicParameterBuilder(adConfiguration,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        Imp actualImp = adRequestInput.getBidRequest().getImp().get(0);
        assertEquals(0, actualImp.clickBrowser.intValue());
    }

    @Test
    public void whenAppendParametersAndUseExternalBrowserFalseAndBrowserActivityNotAvailable_ClickBrowserEqualsOne() {
        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setAdFormat(AdFormat.BANNER);
        adConfiguration.addSize(new AdSize(320, 50));

        BasicParameterBuilder builder = new BasicParameterBuilder(adConfiguration, context.getResources(), false);
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        Imp actualImp = adRequestInput.getBidRequest().getImp().get(0);
        assertEquals(1, actualImp.clickBrowser.intValue());
    }

    @Test
    public void whenAppendParametersAndTargetingAccessControlNotEmpty_BiddersAddedToExt()
    throws JSONException {
        TargetingParams.addBidderToAccessControlList("bidder");

        AdUnitConfiguration adConfiguration = new AdUnitConfiguration();
        adConfiguration.setConfigId("config");
        BasicParameterBuilder builder = new BasicParameterBuilder(adConfiguration, context.getResources(), false);
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest bidRequest = adRequestInput.getBidRequest();
        JSONObject prebidJson = bidRequest.getExt().getJsonObject().getJSONObject("prebid");
        assertTrue(prebidJson.has("data"));
        JSONArray biddersArray = prebidJson.getJSONObject("data").getJSONArray("bidders");
        assertEquals("bidder", biddersArray.get(0));
    }

    @Test
    public void testMultiFormatAdUnit_bannerAndVideoObjectsAreNotNull() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setAdUnitFormats(EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO));

        BasicParameterBuilder builder = new BasicParameterBuilder(configuration, null, false);

        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest bidRequest = adRequestInput.getBidRequest();
        Imp firstImp = bidRequest.getImp().iterator().next();

        assertNotNull(firstImp);

        assertNull(firstImp.nativeObj);
        assertNotNull(firstImp.banner);
        assertNotNull(firstImp.video);
    }

    @Test
    public void testMultiFormatBannerAdUnit_bannerAndVideoObjectsAreNotNullAndImpIsNotInterstitial() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.addSize(new AdSize(300, 250));
        configuration.setAdUnitFormats(EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO), false);

        assertEquals(EnumSet.of(AdFormat.BANNER, AdFormat.VAST), configuration.getAdFormats());

        BasicParameterBuilder builder = new BasicParameterBuilder(configuration, null, false);

        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest bidRequest = adRequestInput.getBidRequest();
        Imp firstImp = bidRequest.getImp().iterator().next();

        assertNotNull(firstImp);

        assertNull(firstImp.nativeObj);
        assertNotNull(firstImp.banner);
        assertNotNull(firstImp.video);
        assertEquals(Integer.valueOf(0), firstImp.instl);
    }

    @Test
    public void testNativeAdUnit_nativeObjectIsNotNull() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.addAdFormat(AdFormat.NATIVE);

        BasicParameterBuilder builder = new BasicParameterBuilder(configuration, null, false);
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        BidRequest bidRequest = adRequestInput.getBidRequest();
        Imp firstImp = bidRequest.getImp().iterator().next();

        assertNotNull(firstImp);

        assertNotNull(firstImp.nativeObj);
        assertNull(firstImp.banner);
        assertNull(firstImp.video);
    }

    @Test
    public void testOriginalApiVideoParameters_empty() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(true);
        configuration.setAdFormat(AdFormat.VAST);

        BasicParameterBuilder builder = new BasicParameterBuilder(
            configuration,
            context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        BidRequest bidRequest = adRequestInput.getBidRequest();
        Imp imp = bidRequest.getImp().iterator().next();

        Video video = imp.getVideo();
        assertNotNull(video);
        assertNull(video.w);
        assertNull(video.h);
        assertNotNull(video.delivery);

        assertNull(video.placement);
        assertNull(video.mimes);
        assertNull(video.minduration);
        assertNull(video.maxduration);
        assertNull(video.protocols);
        assertNull(video.api);
        assertNull(video.linearity);
        assertNull(video.minbitrate);
        assertNull(video.maxbitrate);
        assertNull(video.playbackmethod);
        assertNull(video.pos);
        assertNull(video.playbackend);
        assertNull(video.startDelay);
        assertNull(video.skippable);
    }

    @Test
    public void testOriginalApiVideoParameters_full() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(true);
        configuration.setAdFormat(AdFormat.VAST);
        configuration.setVideoParameters(createFullVideoParameters());

        BasicParameterBuilder builder = new BasicParameterBuilder(
            configuration,
            context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        BidRequest bidRequest = adRequestInput.getBidRequest();
        Imp imp = bidRequest.getImp().iterator().next();

        Video video = imp.getVideo();
        assertNotNull(video);
        assertNotNull(video.w);
        assertNotNull(video.h);
        assertNotNull(video.delivery);
        assertEquals(new Integer(2), video.placement);

        assertEquals(new Integer(101), video.minduration);
        assertEquals(new Integer(102), video.maxduration);
        assertEquals(new Integer(201), video.minbitrate);
        assertEquals(new Integer(202), video.maxbitrate);
        assertEquals(new Integer(0), video.startDelay);
        assertEquals(new Integer(1), video.linearity);
        assertArrayEquals(new String[]{"Mime1", "Mime2"}, video.mimes);
        assertArrayEquals(new int[]{11, 12}, video.protocols);
        assertArrayEquals(new int[]{21, 22}, video.api);
        assertArrayEquals(new int[]{31, 32}, video.playbackmethod);

        assertNull(video.pos);
        assertNull(video.playbackend);
        assertEquals(Integer.valueOf(1), video.skippable);
    }

    @Test
    public void testRenderingApiVideoParameters_interstitial_empty() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(false);
        configuration.setAdFormat(AdFormat.VAST);
        configuration.addAdFormat(AdFormat.INTERSTITIAL);

        BasicParameterBuilder builder = new BasicParameterBuilder(
            configuration,
            context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        BidRequest bidRequest = adRequestInput.getBidRequest();
        Imp imp = bidRequest.getImp().iterator().next();

        Video video = imp.getVideo();
        assertNotNull(video);
        assertNull(video.w);
        assertNull(video.h);
        assertEquals(new Integer(5), video.placement);
        assertEquals(new Integer(1), video.linearity);
        assertEquals(new Integer(1), video.playbackend);
        assertArrayEquals(new String[]{"video/mp4", "video/3gpp", "video/webm", "video/mkv"}, video.mimes);
        assertArrayEquals(new int[]{2, 5}, video.protocols);
        assertArrayEquals(new int[]{3}, video.delivery);

        assertNull(video.minduration);
        assertNull(video.maxduration);
        assertNull(video.api);
        assertNull(video.minbitrate);
        assertNull(video.maxbitrate);
        assertNull(video.playbackmethod);
        assertNull(video.pos);
        assertNull(video.startDelay);
    }


    @Test
    public void testRenderingApiVideoParameters_interstitial_full() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(false);
        configuration.setAdFormat(AdFormat.VAST);
        configuration.addAdFormat(AdFormat.INTERSTITIAL);
        configuration.setVideoParameters(createFullVideoParameters());

        BasicParameterBuilder builder = new BasicParameterBuilder(
            configuration,
            context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        BidRequest bidRequest = adRequestInput.getBidRequest();
        Imp imp = bidRequest.getImp().iterator().next();

        Video video = imp.getVideo();
        assertNotNull(video);
        assertNotNull(video.w);
        assertNotNull(video.h);
        assertArrayEquals(new int[]{3}, video.delivery);

        // The rendering API defaults the interstitial keeps, because VideoParameters has no say
        // over them.
        assertEquals(new Integer(1), video.playbackend);

        // Everything the publisher set overrides the rendering API default, as on iOS.
        assertEquals(new Integer(2), video.placement);
        assertEquals(new Integer(4), video.plcmt);
        assertEquals(new Integer(1), video.linearity);
        assertEquals(new Integer(101), video.minduration);
        assertEquals(new Integer(102), video.maxduration);
        assertEquals(new Integer(201), video.minbitrate);
        assertEquals(new Integer(202), video.maxbitrate);
        assertEquals(new Integer(0), video.startDelay);
        assertEquals(Integer.valueOf(1), video.skippable);
        assertArrayEquals(new String[]{"Mime1", "Mime2"}, video.mimes);
        assertArrayEquals(new int[]{11, 12}, video.protocols);
        assertArrayEquals(new int[]{21, 22}, video.api);
        assertArrayEquals(new int[]{31, 32}, video.playbackmethod);

        assertNull(video.pos);
    }

    @Test
    public void testRenderingApiVideoParameters_nonInterstitial_empty() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(false);
        configuration.setAdFormat(AdFormat.VAST);

        BasicParameterBuilder builder = new BasicParameterBuilder(
            configuration,
            context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        BidRequest bidRequest = adRequestInput.getBidRequest();
        Imp imp = bidRequest.getImp().iterator().next();

        Video video = imp.getVideo();
        assertNotNull(video);
        assertNull(video.w);
        assertNull(video.h);
        assertEquals(new Integer(5), video.placement);
        assertEquals(new Integer(1), video.linearity);
        assertEquals(new Integer(2), video.playbackend);
        assertArrayEquals(new String[]{"video/mp4", "video/3gpp", "video/webm", "video/mkv"}, video.mimes);
        assertArrayEquals(new int[]{2, 5}, video.protocols);
        assertArrayEquals(new int[]{3}, video.delivery);

        assertNull(video.minduration);
        assertNull(video.maxduration);
        assertNull(video.api);
        assertNull(video.minbitrate);
        assertNull(video.maxbitrate);
        assertNull(video.playbackmethod);
        assertNull(video.pos);
        assertNull(video.startDelay);
    }


    @Test
    public void testRenderingApiVideoParameters_nonInterstitial_full() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(false);
        configuration.setAdFormat(AdFormat.VAST);
        configuration.setVideoParameters(createFullVideoParameters());

        BasicParameterBuilder builder = new BasicParameterBuilder(
            configuration,
            context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        BidRequest bidRequest = adRequestInput.getBidRequest();
        Imp imp = bidRequest.getImp().iterator().next();

        Video video = imp.getVideo();
        assertNotNull(video);
        assertNotNull(video.w);
        assertNotNull(video.h);
        assertArrayEquals(new int[]{3}, video.delivery);

        // The rendering API default the banner keeps, because VideoParameters has no say over it.
        assertEquals(new Integer(2), video.playbackend);

        // Everything the publisher set overrides the rendering API default, as on iOS.
        assertEquals(new Integer(2), video.placement);
        assertEquals(new Integer(4), video.plcmt);
        assertEquals(new Integer(1), video.linearity);
        assertEquals(new Integer(101), video.minduration);
        assertEquals(new Integer(102), video.maxduration);
        assertEquals(new Integer(201), video.minbitrate);
        assertEquals(new Integer(202), video.maxbitrate);
        assertEquals(new Integer(0), video.startDelay);
        assertEquals(Integer.valueOf(1), video.skippable);
        assertArrayEquals(new String[]{"Mime1", "Mime2"}, video.mimes);
        assertArrayEquals(new int[]{11, 12}, video.protocols);
        assertArrayEquals(new int[]{21, 22}, video.api);
        assertArrayEquals(new int[]{31, 32}, video.playbackmethod);

        assertNull(video.pos);
    }

    @Test
    public void testRenderingApiVideoParameters_partial_keepsDefaultsForUnsetFields() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(false);
        configuration.setAdFormat(AdFormat.VAST);

        ArrayList<String> mimes = new ArrayList<>(1);
        mimes.add("video/mp4");
        VideoParameters parameters = new VideoParameters(mimes);
        parameters.setMaxDuration(30);
        configuration.setVideoParameters(parameters);

        BasicParameterBuilder builder = new BasicParameterBuilder(
            configuration,
            context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        BidRequest bidRequest = adRequestInput.getBidRequest();
        Imp imp = bidRequest.getImp().iterator().next();

        Video video = imp.getVideo();
        assertNotNull(video);
        assertArrayEquals(new String[]{"video/mp4"}, video.mimes);
        assertEquals(new Integer(30), video.maxduration);

        // Untouched by the publisher, so the rendering API defaults stand.
        assertArrayEquals(new int[]{2, 5}, video.protocols);
        assertEquals(new Integer(1), video.linearity);
        assertEquals(new Integer(2), video.playbackend);
        assertEquals(new Integer(5), video.placement);
        assertNull(video.minduration);
    }

    @Test
    public void testRenderingApiVideoParameters_placementType_isOverriddenByVideoParameters() {
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(false);
        configuration.setAdFormat(AdFormat.VAST);
        configuration.setPlacementType(PlacementType.IN_BANNER);

        VideoParameters parameters = new VideoParameters(null);
        parameters.setPlacement(Signals.Placement.InFeed);
        configuration.setVideoParameters(parameters);

        BasicParameterBuilder builder = new BasicParameterBuilder(
            configuration,
            context.getResources(),
            browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        BidRequest bidRequest = adRequestInput.getBidRequest();
        Imp imp = bidRequest.getImp().iterator().next();

        Video video = imp.getVideo();
        assertNotNull(video);
        assertEquals(Signals.Placement.InFeed.getValue(), video.placement.intValue());
    }

    @Test
    public void whenSetPluginRendererListAndOriginalAdUnitTrue_pluginRendererListIsNull() throws JSONException {
        // Given
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(true);
        configuration.setAdFormat(AdFormat.BANNER);
        String unwantedObjectNodeKey = "sdk";

        BasicParameterBuilder builder = new BasicParameterBuilder(configuration, context.getResources(), false);
        AdRequestInput adRequestInput = new AdRequestInput();

        BidRequest bidRequest = new BidRequest();
        String actualBidRequest = bidRequest.getJsonObject().toString();

        // When
        builder.appendBuilderParameters(adRequestInput);

        // Then
        JSONObject prebidObj = (JSONObject) adRequestInput.getBidRequest().getExt().getMap().get("prebid");
        assertFalse(prebidObj.has(unwantedObjectNodeKey));
        assertEquals(actualBidRequest, bidRequest.getJsonObject().toString());
    }

    @Test
    public void whenSetPluginRendererListAndPluginIsDefaultOnly_pluginRendererListIsNull() throws JSONException {
        // Given
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(false);
        configuration.setAdFormat(AdFormat.BANNER);
        String unwantedObjectNodeKey = "sdk";

        BasicParameterBuilder builder = new BasicParameterBuilder(configuration, context.getResources(), false);
        AdRequestInput adRequestInput = new AdRequestInput();

        BidRequest bidRequest = new BidRequest();
        String actualBidRequest = bidRequest.getJsonObject().toString();

        // When
        builder.appendBuilderParameters(adRequestInput);

        // Then
        JSONObject prebidObj = (JSONObject) adRequestInput.getBidRequest().getExt().getMap().get("prebid");
        assertFalse(prebidObj.has(unwantedObjectNodeKey));
        assertEquals(actualBidRequest, bidRequest.getJsonObject().toString());
    }

    @Test
    public void whenSetPluginRendererList_pluginRendererIsIndexed() throws JSONException {
        // Given
        PrebidMobile.registerPluginRenderer(otherPlugin);
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(false);
        configuration.setAdFormat(AdFormat.BANNER);

        BasicParameterBuilder builder = new BasicParameterBuilder(configuration, context.getResources(), false);
        AdRequestInput adRequestInput = new AdRequestInput();

        // When
        builder.appendBuilderParameters(adRequestInput);

        // Then
        JSONObject prebidObj = (JSONObject) adRequestInput.getBidRequest().getExt().getMap().get("prebid");
        JSONObject sdkObj = prebidObj.getJSONObject("sdk");
        JSONArray renderersObj = sdkObj.getJSONArray(PluginRendererList.RENDERERS_KEY);
        // Default plugin is indexed and additional plugin is indexed
        assertEquals(2, renderersObj.length());

        Set<String> rendererNames = new HashSet<>();
        for (int i = 0; i < renderersObj.length(); i++) {
            rendererNames.add(renderersObj.getJSONObject(i).getString("name"));
        }
        assertTrue(rendererNames.contains(otherPlugin.getName()));
        assertTrue(rendererNames.contains(PrebidMobilePluginRegister.PREBID_MOBILE_RENDERER_NAME));
    }

    @Test
    public void whenSetAuctionSettingsId_storedRequestIdEqualsToTheAuctionsSettingsId() throws JSONException {
        // Given
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(false);
        configuration.setAdFormat(AdFormat.BANNER);

        BasicParameterBuilder builder = new BasicParameterBuilder(configuration, context.getResources(), false);
        AdRequestInput adRequestInput = new AdRequestInput();

        String expectedStoredRequestId = "test-auction-settings-id";
        String serverAccountId = "test-prebid-server-account-id";

        PrebidMobile.setAuctionSettingsId(expectedStoredRequestId);
        PrebidMobile.setPrebidServerAccountId(serverAccountId);

        // When

        builder.appendBuilderParameters(adRequestInput);

        // Then
        JSONObject prebidObj = (JSONObject) adRequestInput.getBidRequest().getExt().getMap().get("prebid");
        String id = prebidObj.getJSONObject("storedrequest").getString("id");

        assertNotNull(PrebidMobile.getAuctionSettingsId());
        assertEquals(expectedStoredRequestId, id);
        assertNotEquals(serverAccountId, id);
    }

    @Test
    public void whenSetOnlyServerAccountId_storedRequestIdEqualsToTheServerAccountId() throws JSONException {
        // Given
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(false);
        configuration.setAdFormat(AdFormat.BANNER);

        BasicParameterBuilder builder = new BasicParameterBuilder(configuration, context.getResources(), false);
        AdRequestInput adRequestInput = new AdRequestInput();

        String serverAccountId = "test-prebid-server-account-id";

        PrebidMobile.setPrebidServerAccountId(serverAccountId);

        // When

        builder.appendBuilderParameters(adRequestInput);

        // Then

        JSONObject prebidObj = (JSONObject) adRequestInput.getBidRequest().getExt().getMap().get("prebid");
        String id = prebidObj.getJSONObject("storedrequest").getString("id");

        assertNull(PrebidMobile.getAuctionSettingsId());
        assertEquals(serverAccountId, id);
    }

    @Test
    public void whenSetInvalidAuctionSettingsId_storedRequestIdEqualsToTheServerAccountId() throws JSONException {
        // Given
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setIsOriginalAdUnit(false);
        configuration.setAdFormat(AdFormat.BANNER);

        BasicParameterBuilder builder = new BasicParameterBuilder(configuration, context.getResources(), false);
        AdRequestInput adRequestInput = new AdRequestInput();

        String settingsId = "";
        String serverAccountId = "test-prebid-server-account-id";

        PrebidMobile.setAuctionSettingsId(settingsId);
        PrebidMobile.setPrebidServerAccountId(serverAccountId);

        // When

        builder.appendBuilderParameters(adRequestInput);

        // Then

        JSONObject prebidObj = (JSONObject) adRequestInput.getBidRequest().getExt().getMap().get("prebid");
        String id = prebidObj.getJSONObject("storedrequest").getString("id");

        assertNotNull(PrebidMobile.getAuctionSettingsId());
        assertEquals(serverAccountId, id);
    }

    @Test
    public void instlParameter_notInterstitial() {
        List<EnumSet<AdFormat>> formatsList = Arrays.asList(
                EnumSet.of(AdFormat.BANNER),
                EnumSet.of(AdFormat.VAST),
                EnumSet.of(AdFormat.BANNER, AdFormat.VAST),
                EnumSet.of(AdFormat.NATIVE)
        );
        for (EnumSet<AdFormat> formats : formatsList) {
            AdUnitConfiguration config = new AdUnitConfiguration();
            config.setAdFormats(formats);

            BidRequest actualRequest = getActualRequest(config);

            Integer instl = actualRequest.getImp().get(0).instl;
            assertEquals(Integer.valueOf(0), instl);
        }
    }

    @Test
    public void instlParameter_interstitial() {
        List<EnumSet<AdFormat>> formatsList = Arrays.asList(
                EnumSet.of(AdFormat.INTERSTITIAL),
                EnumSet.of(AdFormat.INTERSTITIAL, AdFormat.VAST)
        );
        for (EnumSet<AdFormat> formats : formatsList) {
            AdUnitConfiguration config = new AdUnitConfiguration();
            config.setAdFormats(formats);

            BidRequest actualRequest = getActualRequest(config);

            Integer instl = actualRequest.getImp().get(0).instl;
            assertEquals(Integer.valueOf(1), instl);
        }
    }


    @Test
    public void instlParameter_fullScreenWithoutDisplayFormat() {
        AdUnitConfiguration config = new AdUnitConfiguration();
        config.setAdFormats(EnumSet.of(AdFormat.VAST));
        config.setFullScreen(true);

        Imp imp = getActualRequest(config).getImp().get(0);

        assertEquals(Integer.valueOf(1), imp.instl);
        assertNull(imp.banner);
        assertEquals(Integer.valueOf(Signals.Plcmt.Interstitial.getValue()), imp.video.plcmt);
        assertEquals(Integer.valueOf(VIDEO_INTERSTITIAL_PLAYBACK_END), imp.video.playbackend);
    }

    @Test
    public void originalVideoOnlyFullScreenAdUnits_requestVideoAndKeepFormatTargeting() throws JSONException {
        List<AdUnitConfiguration> configs = Arrays.asList(
                new InterstitialAdUnit("configId", EnumSet.of(AdUnitFormat.VIDEO)).getConfiguration(),
                new RewardedVideoAdUnit("configId").getConfiguration()
        );
        for (AdUnitConfiguration config : configs) {
            BidRequest bidRequest = getActualRequest(config);
            Imp imp = bidRequest.getImp().get(0);

            assertNull("A video-only ad unit requests no banner", imp.banner);
            assertNotNull(imp.video);
            assertEquals(Integer.valueOf(1), imp.instl);
            JSONObject targeting = bidRequest.getExt().getJsonObject().getJSONObject("prebid").getJSONObject("targeting");
            assertTrue(targeting.getBoolean("includeformat"));
        }
    }

    @Test
    public void originalMultiformatInterstitialAdUnit_requestsBothFormatsAsInterstitial() throws JSONException {
        AdUnitConfiguration config = new InterstitialAdUnit(
                "configId",
                EnumSet.of(AdUnitFormat.BANNER, AdUnitFormat.VIDEO)
        ).getConfiguration();

        BidRequest bidRequest = getActualRequest(config);
        Imp imp = bidRequest.getImp().get(0);

        assertNotNull(imp.banner);
        assertNotNull(imp.video);
        assertEquals(Integer.valueOf(1), imp.instl);
        JSONObject targeting = bidRequest.getExt().getJsonObject().getJSONObject("prebid").getJSONObject("targeting");
        assertTrue(targeting.getBoolean("includeformat"));
    }

    @Test
    public void bannerWithoutSizes_warnsUnlessFullScreen() {
        AdUnitConfiguration noSizes = new AdUnitConfiguration();
        noSizes.setAdFormats(EnumSet.of(AdFormat.BANNER, AdFormat.VAST));
        AdUnitConfiguration withSizes = new AdUnitConfiguration();
        withSizes.setAdFormats(EnumSet.of(AdFormat.BANNER));
        withSizes.addSize(new AdSize(320, 50));
        AdUnitConfiguration fullScreen = new AdUnitConfiguration();
        fullScreen.setAdFormats(EnumSet.of(AdFormat.INTERSTITIAL));

        assertEquals(1, bannerSizeWarnings(noSizes));
        assertEquals("Once per configuration, not on every request", 0, bannerSizeWarnings(noSizes));
        assertNotNull("Only a warning: the banner is still sent", getActualRequest(noSizes).getImp().get(0).banner);
        assertEquals(0, bannerSizeWarnings(withSizes));
        assertEquals(0, bannerSizeWarnings(fullScreen));
    }

    private int bannerSizeWarnings(AdUnitConfiguration config) {
        RecordingLogger logger = new RecordingLogger(LogUtil.WARN).install();
        try {
            getActualRequest(config);
        } finally {
            logger.uninstall();
        }
        int count = 0;
        for (String message : logger.getMessages(LogUtil.WARN)) {
            if (message.contains("banner has no sizes")) {
                count++;
            }
        }
        return count;
    }

    @Test
    public void setRewarded_rwdd1() throws JSONException {
        AdUnitConfiguration config = new AdUnitConfiguration();
        config.setRewarded(true);

        JSONObject impJson = getImpJson(config);

        assertEquals(1, impJson.optInt("rwdd"));
    }

    @Test
    public void notRewarded_rwdd0() throws JSONException {
        AdUnitConfiguration config = new AdUnitConfiguration();

        JSONObject impJson = getImpJson(config);

        assertEquals(-1, (impJson.optInt("rwdd", -1)));
    }

    private JSONObject getImpJson(AdUnitConfiguration config) throws JSONException {
        AdRequestInput adRequestInput = new AdRequestInput();
        BasicParameterBuilder builder = new BasicParameterBuilder(config, context.getResources(), false);
        builder.appendBuilderParameters(adRequestInput);

        return adRequestInput.getBidRequest().getImp().get(0).getJsonObject();
    }

    private BidRequest getActualRequest(AdUnitConfiguration config) {
        BasicParameterBuilder builder = new BasicParameterBuilder(
                config,
                context.getResources(),
                browserActivityAvailable
        );
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);

        return adRequestInput.getBidRequest();
    }

    private VideoParameters createFullVideoParameters() {
        ArrayList<String> mimes = new ArrayList<>(2);
        mimes.add("Mime1");
        mimes.add("Mime2");
        VideoParameters parameters = new VideoParameters(mimes);

        parameters.setMinDuration(101);
        parameters.setMaxDuration(102);
        parameters.setMinBitrate(201);
        parameters.setMaxBitrate(202);
        parameters.setPlacement(Signals.Placement.InBanner);
        parameters.setPlcmt(Signals.Plcmt.Standalone);
        parameters.setLinearity(1);
        parameters.setStartDelay(Signals.StartDelay.PreRoll);
        parameters.setSkippable(true);

        ArrayList<Signals.Protocols> protocols = new ArrayList<>(2);
        protocols.add(new Signals.Protocols(11));
        protocols.add(new Signals.Protocols(12));
        parameters.setProtocols(protocols);

        ArrayList<Signals.Api> api = new ArrayList<>(2);
        api.add(new Signals.Api(21));
        api.add(new Signals.Api(22));
        parameters.setApi(api);

        ArrayList<Signals.PlaybackMethod> playbackMethods = new ArrayList<>(2);
        playbackMethods.add(new Signals.PlaybackMethod(31));
        playbackMethods.add(new Signals.PlaybackMethod(32));
        parameters.setPlaybackMethod(playbackMethods);

        parameters.setAdSize(new AdSize(320, 480));

        return parameters;
    }

    private BidRequest getExpectedBidRequest(
        AdUnitConfiguration adConfiguration,
        String uuid
    ) {
        BidRequest bidRequest = new BidRequest();
        bidRequest.setId(uuid);
        boolean isVideo = adConfiguration.isAdType(AdFormat.VAST);
        bidRequest.getExt().put(
                "prebid",
                Prebid.getJsonObjectForBidRequest(PrebidMobile.getPrebidServerAccountId(), isVideo, adConfiguration)
        );

        Imp imp = getExpectedImp(adConfiguration, uuid);
        bidRequest.getImp().add(imp);

        Source source = bidRequest.getSource();
        source.setTid(uuid);
        source.getExt().put(KEY_OM_PARTNER_NAME, OmAdSessionManager.PARTNER_NAME);
        source.getExt().put(KEY_OM_PARTNER_VERSION, OmAdSessionManager.PARTNER_VERSION);

        bidRequest.getUser();

        return bidRequest;
    }

    private Imp getExpectedImp(AdUnitConfiguration adConfiguration, String uuid) {
        Imp imp = new Imp();

        imp.displaymanager = BasicParameterBuilder.DISPLAY_MANAGER_VALUE;
        imp.displaymanagerver = PrebidMobile.SDK_VERSION;

        if (!adConfiguration.isAdType(AdFormat.VAST)) {
            imp.secure = 1;
        }
        //Send 1 for interstitial/interstitial video and 0 for banners
        imp.instl = adConfiguration.isFullScreen() ? 1 : 0;

        // 0 == embedded, 1 == native
        imp.clickBrowser = browserActivityAvailable ? 0 : 1;
        imp.id = uuid;
        imp.getExt().put("prebid", Prebid.getJsonObjectForImp(adConfiguration));

        if (adConfiguration.isAdType(AdFormat.VAST)) {
            imp.video = getExpectedVideoImpValues(imp, adConfiguration);
        } else {
            imp.banner = getExpectedBannerImpValues(imp, adConfiguration);
        }

        final String pbAdSlot = adConfiguration.getPbAdSlot();
        if (pbAdSlot != null) {
            JSONObject data = new JSONObject();
            Utils.addValue(data, "pbadslot", pbAdSlot);
            imp.getExt().put("data", data);
        }

        return imp;
    }

    private String stringsToCommaSeparatedString(Set<String> strings) {
        if (strings.size() == 0) {
            return "";
        }

        int index = 0;
        StringBuilder builder = new StringBuilder();
        for (String string : strings) {
            if (index != 0) {
                builder.append(",");
            }

            builder.append(string);
            index++;
        }

        return builder.toString();
    }

    private Banner getExpectedBannerImpValues(Imp imp, AdUnitConfiguration adConfiguration) {
        Banner banner = new Banner();
        banner.api = new int[]{3, 5, 6, 7};

        if (adConfiguration.isAdType(AdFormat.BANNER)) {
            for (AdSize size : adConfiguration.getSizes()) {
                banner.addFormat(size.getWidth(), size.getHeight());
            }
        }

        if (adConfiguration.isAdPositionValid()) {
            banner.pos = adConfiguration.getAdPositionValue();
        }
        return banner;
    }

    private Video getExpectedVideoImpValues(Imp imp, AdUnitConfiguration adConfiguration) {
        Video video = new Video();
        //Common values for all video reqs
        video.mimes = BasicParameterBuilder.SUPPORTED_VIDEO_MIME_TYPES;
        video.protocols = BasicParameterBuilder.SUPPORTED_VIDEO_PROTOCOLS;
        video.linearity = BasicParameterBuilder.VIDEO_LINEARITY_LINEAR;

        //Interstitial video specific values
        if (adConfiguration.isFullScreen()) {
            video.playbackend = VIDEO_INTERSTITIAL_PLAYBACK_END;//On Video Completion or when Terminated by User
        } else {
            //Non-interstitial: could be 2 or 3, depending on playback end event
            //2 - On Leaving Viewport or when Terminated by User
            //3 - On Leaving Viewport Continues as a Floating/Slider Unit until Video Completion or when Terminated by User
            video.playbackend = 2;
        }
        video.delivery = new int[]{BasicParameterBuilder.VIDEO_DELIVERY_DOWNLOAD};
        video.pos = AdPosition.FULLSCREEN.getValue();

        if (adConfiguration.getVideoParameters() != null) {
            if (adConfiguration.getVideoParameters().getPlacement() != null) {
                video.plcmt = adConfiguration.getVideoParameters().getPlacement().getValue();
            }
        }
        if (!adConfiguration.isPlacementTypeValid()) {
            video.placement = VIDEO_INTERSTITIAL_PLACEMENT;
            Configuration deviceConfiguration = context.getResources().getConfiguration();
        }
        else {
            video.placement = adConfiguration.getPlacementTypeValue();
            for (AdSize size : adConfiguration.getSizes()) {
                video.w = size.getWidth();
                video.h = size.getHeight();
                break;
            }
        }

        return video;
    }

    private User getExpectedUser() {
        final User user = new User();

        user.keywords = USER_KEYWORDS;
        List<ExternalUserId> extendedUserIds = TargetingParams.getExternalUserIds();
        if (extendedUserIds != null && extendedUserIds.size() > 0) {
            user.ext = new Ext();
            JSONArray idsJson = new JSONArray();
            for (ExternalUserId id : extendedUserIds) {
                JSONObject idJson = id.getJson();
                if (idJson != null) {
                    idsJson.put(idJson);
                }
            }
            user.ext.put("eids", idsJson);
        }

        final Geo userGeo = user.getGeo();
        userGeo.lat = USER_LAT;
        userGeo.lon = USER_LON;

        return user;
    }

    @Test
    public void testUserLocationPrecisionApplied() throws Exception {
        // Set precision to 3 decimal places
        TargetingParams.setLocationDecimalPrecision(3);
        
        // Set user location with high precision
        TargetingParams.setUserLatLng(37.123456789f, -122.987654321f);
        
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setAdFormat(AdFormat.BANNER);
        BasicParameterBuilder builder = new BasicParameterBuilder(configuration, context.getResources(), false);
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        
        // Verify that user coordinates are rounded to 3 decimal places
        assertEquals(37.123f, adRequestInput.getBidRequest().getUser().getGeo().lat, 0.001f);
        assertEquals(-122.988f, adRequestInput.getBidRequest().getUser().getGeo().lon, 0.001f);
    }

    @Test
    public void testUserLocationPrecisionNoLimit() throws Exception {
        // Set precision to no limit (null)
        TargetingParams.setLocationDecimalPrecision(null);
        
        // Set user location with high precision
        float testLat = 37.123456789f;
        float testLon = -122.987654321f;
        TargetingParams.setUserLatLng(testLat, testLon);
        
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setAdFormat(AdFormat.BANNER);
        BasicParameterBuilder builder = new BasicParameterBuilder(configuration, context.getResources(), false);
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        
        // Verify that user coordinates maintain full precision
        assertEquals(testLat, adRequestInput.getBidRequest().getUser().getGeo().lat, 0.0f);
        assertEquals(testLon, adRequestInput.getBidRequest().getUser().getGeo().lon, 0.0f);
    }

    @Test
    public void testUserLocationPrecisionZero() throws Exception {
        // Set precision to 0 decimal places (integer only)
        TargetingParams.setLocationDecimalPrecision(0);
        
        // Set user location
        TargetingParams.setUserLatLng(37.789f, -122.456f);
        
        AdUnitConfiguration configuration = new AdUnitConfiguration();
        configuration.setAdFormat(AdFormat.BANNER);
        BasicParameterBuilder builder = new BasicParameterBuilder(configuration, context.getResources(), false);
        AdRequestInput adRequestInput = new AdRequestInput();
        builder.appendBuilderParameters(adRequestInput);
        
        // Verify that user coordinates are rounded to integers
        assertEquals(38.0f, adRequestInput.getBidRequest().getUser().getGeo().lat, 0.0f);
        assertEquals(-122.0f, adRequestInput.getBidRequest().getUser().getGeo().lon, 0.0f);
    }

}
