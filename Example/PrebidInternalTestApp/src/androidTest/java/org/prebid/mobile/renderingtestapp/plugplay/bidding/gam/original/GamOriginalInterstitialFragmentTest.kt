package org.prebid.mobile.renderingtestapp.plugplay.bidding.gam.original

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.prebid.mobile.InterstitialAdUnit
import org.prebid.mobile.OnCompleteListener
import org.prebid.mobile.api.data.AdUnitFormat

class GamOriginalInterstitialFragmentTest {

    @Test
    fun loadingAgainDestroysThePreviousAdUnitBeforeFetching() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val actions = mutableListOf<String>()
            val formats = mutableListOf<AdUnitFormat>()
            val fragment = object : GamOriginalInterstitialFragment() {
                override fun createAdUnit(adUnitFormat: AdUnitFormat): InterstitialAdUnit {
                    formats.add(adUnitFormat)
                    val loadNumber = formats.size
                    return object : InterstitialAdUnit("test-config") {
                        override fun fetchDemand(adObject: Any?, listener: OnCompleteListener) {
                            actions.add("fetch $loadNumber")
                        }

                        override fun destroy() {
                            actions.add("destroy $loadNumber")
                        }
                    }
                }
            }

            fragment.initInterstitialAd(AdUnitFormat.VIDEO, null, null, 0, 0)
            fragment.loadAd()
            fragment.loadAd()

            assertEquals(listOf("fetch 1", "destroy 1", "fetch 2"), actions)
            assertEquals(listOf(AdUnitFormat.VIDEO, AdUnitFormat.VIDEO), formats)
        }
    }
}
