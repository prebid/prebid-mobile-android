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

package org.prebid.mobile.renderingtestapp.plugplay.bidding.ppm

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.prebid.mobile.AdSize
import org.prebid.mobile.api.exceptions.AdException
import org.prebid.mobile.api.rendering.BannerView
import org.prebid.mobile.api.rendering.listeners.BannerViewListener
import org.prebid.mobile.renderingtestapp.AdFragment
import org.prebid.mobile.renderingtestapp.R
import org.prebid.mobile.renderingtestapp.databinding.FragmentBiddingBannerBinding
import org.prebid.mobile.renderingtestapp.plugplay.config.AdConfiguratorDialogFragment
import org.prebid.mobile.renderingtestapp.utils.BaseEvents

open class PpmBannerFragment : AdFragment(), BannerViewListener {
    private val TAG = PpmBannerFragment::class.java.simpleName

    override val layoutRes = R.layout.fragment_bidding_banner

    protected var bannerView: BannerView? = null

    /**
     * Only for the base layout: a subclass with its own layout has another binding class, and this
     * cast throws for it. This class uses [rootView] instead.
     */
    protected val binding: FragmentBiddingBannerBinding
        get() = getBinding()

    /** The root of the layout of this fragment or of a subclass, to find the views every banner layout has. */
    protected val rootView: View
        get() = checkNotNull(baseBinding).root

    private val btnLoad: View
        get() = rootView.findViewById(R.id.btnLoad)

    protected val events by lazy { Events(rootView) }

    override fun initUi(view: View, savedInstanceState: Bundle?) {
        super.initUi(view, savedInstanceState)

        rootView.findViewById<TextView>(R.id.adIdLabel).text = getString(R.string.label_auid, configId)
        btnLoad.setOnClickListener {
            resetEventButtons()
            it.isEnabled = false
            loadAd()
        }

        // Not every banner layout has it
        rootView.findViewById<View>(R.id.btnStopRefresh)?.setOnClickListener {
            bannerView?.stopRefresh()
            resetEventButtons()
            btnLoad.isEnabled = true
        }
    }

    override fun initAd(): Any? {
        bannerView = BannerView(
            requireContext(),
            configId,
            AdSize(width, height)
        )
        bannerView?.setAutoRefreshDelay(refreshDelay)
        bannerView?.setBannerListener(this)
        rootView.findViewById<ViewGroup>(R.id.viewContainer).addView(bannerView)
        return bannerView
    }

    override fun loadAd() {
        bannerView?.loadAd()
    }

    override fun configuratorMode(): AdConfiguratorDialogFragment.AdConfiguratorMode? {
        return AdConfiguratorDialogFragment.AdConfiguratorMode.BANNER
    }

    override fun onAdFailed(bannerView: BannerView?, exception: AdException?) {
        resetEventButtons()
        events.failed(true)
        btnLoad.isEnabled = true
    }

    override fun onAdLoaded(bannerView: BannerView?) {
        resetEventButtons()
        events.loaded(true)
        btnLoad.isEnabled = true
    }

    override fun onAdExpired(bannerView: BannerView?) {
        events.expired(true)
        btnLoad.isEnabled = true
    }

    override fun onAdClicked(bannerView: BannerView?) {
        events.clicked(true)
    }

    override fun onAdClosed(bannerView: BannerView?) {
        events.closed(true)
    }

    override fun onAdDisplayed(bannerView: BannerView?) {
        events.displayed(true)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        bannerView?.destroy()
    }

    protected class Events(parentView: View) : BaseEvents(parentView) {

        fun loaded(b: Boolean) = enable(R.id.btnAdLoaded, b)
        fun impression(b: Boolean) = enable(R.id.btnAdImpression, b)
        fun clicked(b: Boolean) = enable(R.id.btnAdClicked, b)
        fun closed(b: Boolean) = enable(R.id.btnAdClosed, b)
        fun failed(b: Boolean) = enable(R.id.btnAdFailed, b)
        fun expired(b: Boolean) = enable(R.id.btnAdExpired, b)
        fun displayed(b: Boolean) = enable(R.id.btnAdDisplayed, b)

    }

}