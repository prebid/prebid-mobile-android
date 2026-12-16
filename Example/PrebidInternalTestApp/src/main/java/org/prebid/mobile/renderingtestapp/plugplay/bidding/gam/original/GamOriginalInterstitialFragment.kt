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

package org.prebid.mobile.renderingtestapp.plugplay.bidding.gam.original

import android.os.Bundle
import android.util.Log
import android.view.View
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.admanager.AdManagerAdRequest
import com.google.android.gms.ads.admanager.AdManagerInterstitialAd
import com.google.android.gms.ads.admanager.AdManagerInterstitialAdLoadCallback
import org.prebid.mobile.AdUnit
import org.prebid.mobile.InterstitialAdUnit
import org.prebid.mobile.Signals
import org.prebid.mobile.VideoParameters
import org.prebid.mobile.api.data.AdUnitFormat
import org.prebid.mobile.renderingtestapp.R
import org.prebid.mobile.renderingtestapp.plugplay.bidding.base.BaseBidInterstitialFragment
import java.util.*

open class GamOriginalInterstitialFragment : BaseBidInterstitialFragment() {
    companion object {
        private const val TAG = "GamOriginalInterstitial"
    }

    private var adUnitFormat = AdUnitFormat.BANNER
    private var adUnit: AdUnit? = null
    private var displayAdCallback: (() -> Unit)? = null

    open fun createAdUnit(adUnitFormat: AdUnitFormat): AdUnit {
        val formats = if (adUnitFormat == AdUnitFormat.VIDEO) {
            EnumSet.of(AdUnitFormat.VIDEO)
        } else {
            EnumSet.of(AdUnitFormat.BANNER)
        }
        return InterstitialAdUnit(configId, formats).apply {
            this.setMinSizePercentage(30, 30)
            if (adUnitFormat == AdUnitFormat.VIDEO) {
                // The Original API sends only the video parameters the app sets, and OpenRTB requires mimes
                videoParameters = VideoParameters(listOf("video/mp4")).apply {
                    protocols = listOf(Signals.Protocols.VAST_2_0)
                    playbackMethod = listOf(Signals.PlaybackMethod.AutoPlaySoundOff)
                    plcmt = Signals.Plcmt.Interstitial
                }
            }
        }
    }

    override fun initUi(view: View, savedInstanceState: Bundle?) {
        super.initUi(view, savedInstanceState)
        binding.btnLoad.setOnClickListener {
            handleOriginalInterstitialClick()
        }
    }

    override fun initInterstitialAd(
        adUnitFormat: AdUnitFormat,
        adUnitId: String?,
        configId: String?,
        width: Int,
        height: Int
    ) {
        this.adUnitFormat = adUnitFormat
    }

    override fun loadAd() {
        // Each fetch creates its own BidLoader. Destroy the previous ad unit before starting a new refresh loop.
        adUnit?.destroy()
        val currentAdUnit = createAdUnit(adUnitFormat)
        if (currentAdUnit is InterstitialAdUnit) {
            currentAdUnit.setAutoRefreshInterval(refreshDelay)
        }
        adUnit = currentAdUnit

        val request = AdManagerAdRequest.Builder().build()
        currentAdUnit.fetchDemand(request) {
            if (adUnit !== currentAdUnit || view == null) return@fetchDemand
            val adLoadCallback = object : AdManagerInterstitialAdLoadCallback() {
                override fun onAdLoaded(adManagerInterstitialAd: AdManagerInterstitialAd) {
                    if (adUnit !== currentAdUnit || view == null) return
                    super.onAdLoaded(adManagerInterstitialAd)
                    Log.d(TAG, "onAdLoaded() called")
                    events.loaded(true)
                    adManagerInterstitialAd.fullScreenContentCallback = createGamFullScreenContentCallback(
                        TAG,
                        onDisplayed = { events.displayed(true) },
                        onClosed = { events.closed(true) },
                        onClicked = { events.clicked(true) },
                        onFailedToShow = { events.failed(true) }
                    )
                    displayAdCallback = {
                        adManagerInterstitialAd.show(requireActivity())
                    }
                    binding.btnLoad.setText(R.string.text_show)
                    binding.btnLoad.isEnabled = true
                }

                override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                    if (adUnit !== currentAdUnit || view == null) return
                    super.onAdFailedToLoad(loadAdError)
                    Log.d(TAG, "onAdFailed() called with: exception = [$loadAdError]")
                    events.failed(true)
                    binding.btnLoad.isEnabled = true
                }
            }

            AdManagerInterstitialAd.load(
                requireContext(),
                adUnitId,
                request,
                adLoadCallback
            )
        }
    }

    private fun handleOriginalInterstitialClick() {
        when (binding.btnLoad.text) {
            getString(R.string.text_load) -> {
                binding.btnLoad.isEnabled = false
                resetEventButtons()
                loadAd()
            }

            getString(R.string.text_show) -> {
                binding.btnLoad.text = getString(R.string.text_load)
                displayAdCallback?.invoke()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        // Stops the auto-refresh of the ad unit and drops the ad of a closed screen.
        adUnit?.destroy()
        adUnit = null
        displayAdCallback = null
    }

}
