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
import android.os.Handler
import android.os.Looper
import android.view.View
import org.prebid.mobile.PrebidNativeAd
import org.prebid.mobile.PrebidNativeAdEventListener
import org.prebid.mobile.ResultCode
import org.prebid.mobile.api.mediation.MediationNativeAdUnit
import org.prebid.mobile.rendering.utils.ntv.NativeAdProvider
import org.prebid.mobile.renderingtestapp.AdFragment
import org.prebid.mobile.renderingtestapp.R
import org.prebid.mobile.renderingtestapp.databinding.FragmentNativeBinding
import org.prebid.mobile.renderingtestapp.plugplay.config.AdConfiguratorDialogFragment
import org.prebid.mobile.renderingtestapp.utils.BaseEvents
import org.prebid.mobile.renderingtestapp.utils.loadImage
import java.lang.ref.WeakReference

open class PpmNativeFragment : AdFragment() {

    private val TAG = PpmNativeFragment::class.java.simpleName

    override val layoutRes = R.layout.fragment_native
    protected var nativeAdUnit: MediationNativeAdUnit? = null
    protected var extras = Bundle()

    /**
     * Only for the base layout: a subclass with its own layout has another binding class, and this
     * cast throws for it. Use [rootView] for the views every native layout has.
     */
    protected val binding: FragmentNativeBinding
        get() = getBinding()

    /** The root of the layout of this fragment or of a subclass. */
    protected val rootView: View
        get() = checkNotNull(baseBinding).root

    protected val events by lazy { Events(rootView) }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        if (layoutRes == R.layout.fragment_native) {
            layoutInflater.inflate(
                getEventButtonViewId(),
                binding.contentFragmentNative,
                true
            )
        }
    }

    override fun initAd(): Any? {
        configureOriginalPrebid()

        nativeAdUnit = MediationNativeAdUnit(configId, extras)
        configureNativeAdUnit(nativeAdUnit!!)
        return nativeAdUnit
    }

    override fun loadAd() {
        nativeAdUnit?.fetchDemandBidInfo {
            if (it.resultCode != ResultCode.SUCCESS) {
                events.fetchDemandFailure(true)
                return@fetchDemandBidInfo
            }
            events.fetchDemandSuccess(true)

            val nativeAd = NativeAdProvider.getNativeAd(extras)
            if (nativeAd == null) {
                events.getNativeAdResultFailure(true)
                return@fetchDemandBidInfo
            }

            events.getNativeAdResultSuccess(true)
            inflateViewContent(nativeAd)
        }
    }

    override fun configuratorMode(): AdConfiguratorDialogFragment.AdConfiguratorMode? = null

    override fun onDestroyView() {
        super.onDestroyView()
        nativeAdUnit?.destroy()
    }

    protected open fun getEventButtonViewId(): Int = R.layout.lyt_native_in_app_events

    protected open fun inflateViewContent(nativeAd: PrebidNativeAd) {
        nativeAd.registerView(
            binding.adContainer,
            listOf(
                binding.tvNativeTitle,
                binding.tvNativeBody,
                binding.tvNativeBrand,
                binding.btnNativeAction,
                binding.ivNativeMain,
                binding.ivNativeIcon
            ),
            SafeNativeListener(events)
        )

        binding.tvNativeTitle.text = nativeAd.title
        binding.tvNativeBody.text = nativeAd.description
        binding.tvNativeBrand.text = nativeAd.sponsoredBy
        binding.btnNativeAction.text = nativeAd.callToAction

        if (nativeAd.imageUrl.isNotBlank()) {
            loadImage(binding.ivNativeMain, nativeAd.imageUrl)
        }
        if (nativeAd.iconUrl.isNotBlank()) {
            loadImage(binding.ivNativeIcon, nativeAd.iconUrl)
        }
    }

    protected class SafeNativeListener(events: Events) : PrebidNativeAdEventListener {

        private val eventsReference = WeakReference(events)

        override fun onAdClicked() {
            eventsReference.get()?.clicked(true)
        }

        override fun onAdImpression() {
            Handler(Looper.getMainLooper()).post {
                eventsReference.get()?.impression(true)
            }
        }

        override fun onAdExpired() {
            eventsReference.get()?.expired(true)
        }

    }

    protected class Events(parentView: View) : BaseEvents(parentView) {

        fun loaded(b: Boolean) = enable(R.id.btnAdLoaded, b)
        fun impression(b: Boolean) = enable(R.id.btnAdImpression, b)
        fun clicked(b: Boolean) = enable(R.id.btnAdClicked, b)
        fun failed(b: Boolean) = enable(R.id.btnAdFailed, b)

        fun displayed(b: Boolean) = enable(R.id.btnAdDismissed, b)

        fun nativeAdLoaded(b: Boolean) = enable(R.id.btnNativeAdLoaded, b)
        fun expired(b: Boolean) = enable(R.id.btnAdExpired, b)
        fun fetchDemandFailure(b: Boolean) = enable(R.id.btnFetchDemandResultFailure, b)
        fun fetchDemandSuccess(b: Boolean) = enable(R.id.btnFetchDemandResultSuccess, b)
        fun getNativeAdResultFailure(b: Boolean) = enable(R.id.btnGetNativeAdResultFailure, b)
        fun getNativeAdResultSuccess(b: Boolean) = enable(R.id.btnGetNativeAdResultSuccess, b)
        fun customAdRequestSuccess(b: Boolean) = enable(R.id.btnCustomAdRequestSuccess, b)
        fun unifiedRequestSuccess(b: Boolean) = enable(R.id.btnUnifiedRequestSuccess, b)
        fun primaryAdWinUnified(b: Boolean) = enable(R.id.btnPrimaryAdWinUnified, b)
        fun primaryAdWinCustom(b: Boolean) = enable(R.id.btnPrimaryAdWinCustom, b)
        fun primaryAdRequestFailure(b: Boolean) = enable(R.id.btnPrimaryAdRequestFailure, b)

    }

}