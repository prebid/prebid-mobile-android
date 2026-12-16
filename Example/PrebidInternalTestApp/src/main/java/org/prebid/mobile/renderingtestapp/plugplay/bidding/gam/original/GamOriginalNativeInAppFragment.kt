package org.prebid.mobile.renderingtestapp.plugplay.bidding.gam.original

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.admanager.AdManagerAdRequest
import com.google.android.gms.ads.admanager.AdManagerAdView
import com.google.android.gms.ads.formats.OnAdManagerAdViewLoadedListener
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeCustomFormatAd
import com.google.common.collect.Lists
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.prebid.mobile.*
import org.prebid.mobile.addendum.AdViewUtils
import org.prebid.mobile.renderingtestapp.R
import org.prebid.mobile.renderingtestapp.plugplay.bidding.ppm.PpmNativeFragment
import org.prebid.mobile.renderingtestapp.utils.loadImage
import java.lang.ref.WeakReference

class GamOriginalNativeInAppFragment : PpmNativeFragment() {

    companion object {
        private const val TAG = "GamOriginalNativeInApp"
        private const val CUSTOM_FORMAT_ID = "11934135"
    }

    private var adView: AdManagerAdView? = null
    private var unifiedNativeAd: NativeAd? = null
    private var adUnit: NativeAdUnit? = null
    private var adLoader: AdLoader? = null
    private val onMainThread: (task: () -> Unit) -> Unit = { task ->
        CoroutineScope(Dispatchers.Main.immediate).launch {
            task.invoke()
        }
    }

    override fun loadAd() {
        createAd()
    }

    private fun createAd() {
        adUnit = configureNativeAdUnit()

        val adRequest = AdManagerAdRequest.Builder().build()
        adLoader = createAdLoader(binding.adContainer)
        adUnit?.fetchDemand(adRequest) { resultCode ->
            if (resultCode != ResultCode.SUCCESS) {
                events.fetchDemandFailure(true)
                adLoader!!.loadAd(adRequest)
                return@fetchDemand
            }
            // fetchDemand() has already put the Prebid targeting into the request
            events.fetchDemandSuccess(true)
            adLoader!!.loadAd(adRequest)
        }
    }

    // The ad goes into the native views of this screen's own layout.
    private fun inflatePrebidNativeAd(ad: PrebidNativeAd) {
        loadImage(binding.ivNativeIcon, ad.iconUrl)
        binding.tvNativeTitle.text = ad.title
        loadImage(binding.ivNativeMain, ad.imageUrl)
        binding.tvNativeBody.text = ad.description
        binding.btnNativeAction.text = ad.callToAction
        binding.btnNativeAction.isEnabled = true

        ad.registerView(
            binding.adContainer,
            Lists.newArrayList(
                binding.ivNativeIcon,
                binding.ivNativeMain,
                binding.tvNativeTitle,
                binding.tvNativeBrand,
                binding.tvNativeBody,
                binding.btnNativeAction
            ),
            SafeNativeListener(events)
        )
    }

    private fun createAdLoader(
        wrapper: ViewGroup
    ): AdLoader? {
        val onGamAdLoaded = OnAdManagerAdViewLoadedListener { adManagerAdView: AdManagerAdView ->
            Log.d(TAG, "Gam loaded")
            adView = adManagerAdView
            wrapper.addView(adManagerAdView)
        }
        val onUnifiedAdLoaded = NativeAd.OnNativeAdLoadedListener { unifiedNativeAd: NativeAd? ->
            Log.d(TAG, "Unified native loaded")
            this.unifiedNativeAd = unifiedNativeAd
        }
        val onCustomAdLoaded =
            NativeCustomFormatAd.OnCustomFormatAdLoadedListener { nativeCustomTemplateAd: NativeCustomFormatAd? ->
                Log.d(TAG, "Custom ad loaded")
                AdViewUtils.findNative(nativeCustomTemplateAd!!, object : PrebidNativeAdListener {
                    override fun onPrebidNativeLoaded(ad: PrebidNativeAd) {
                        inflatePrebidNativeAd(ad)
                        Log.d(TAG, "onPrebidNativeLoaded: ")
                        events.getNativeAdResultSuccess(true)
                    }

                    override fun onPrebidNativeNotFound() {
                        Log.e(TAG, "onPrebidNativeNotFound")
                        events.getNativeAdResultFailure(true)
                    }

                    override fun onPrebidNativeNotValid() {
                        Log.e(TAG, "onPrebidNativeNotValid")
                        events.getNativeAdResultFailure(true)
                    }
                })
            }
        return AdLoader.Builder(wrapper.context, adUnitId)
            .forAdManagerAdView(onGamAdLoaded, AdSize.BANNER)
            .forNativeAd(onUnifiedAdLoaded)
            .forCustomFormatAd(
                CUSTOM_FORMAT_ID, onCustomAdLoaded
            ) { _: NativeCustomFormatAd?, _: String? ->
                events.customAdRequestSuccess(true)
            }
            .withAdListener(object : AdListener() {
                override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                    super.onAdFailedToLoad(loadAdError)
                    Log.e(TAG, "GAM onAdFailedToLoad: $loadAdError")
                    events.getNativeAdResultFailure(true)
                }
            })
            .build()
    }

    private fun configureNativeAdUnit(): NativeAdUnit {
        val adUnit = NativeAdUnit(configId)
        adUnit.setContextType(NativeAdUnit.CONTEXT_TYPE.SOCIAL_CENTRIC)
        adUnit.setPlacementType(NativeAdUnit.PLACEMENTTYPE.CONTENT_FEED)
        adUnit.setContextSubType(NativeAdUnit.CONTEXTSUBTYPE.GENERAL_SOCIAL)
        // Image pixels only: in-app native ads (PrebidNativeAd) don't execute JS trackers.
        val methods = ArrayList<NativeEventTracker.EVENT_TRACKING_METHOD>()
        methods.add(NativeEventTracker.EVENT_TRACKING_METHOD.IMAGE)
        try {
            val tracker = NativeEventTracker(NativeEventTracker.EVENT_TYPE.IMPRESSION, methods)
            adUnit.addEventTracker(tracker)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        val title = NativeTitleAsset()
        title.setLength(90)
        title.isRequired = true
        adUnit.addAsset(title)
        val icon = NativeImageAsset(20, 20, 20, 20)
        icon.imageType = NativeImageAsset.IMAGE_TYPE.ICON
        icon.isRequired = true
        adUnit.addAsset(icon)
        val image = NativeImageAsset(200, 200, 200, 200)
        image.imageType = NativeImageAsset.IMAGE_TYPE.MAIN
        image.isRequired = true
        adUnit.addAsset(image)
        val data = NativeDataAsset()
        data.len = 90
        data.dataType = NativeDataAsset.DATA_TYPE.SPONSORED
        data.isRequired = true
        adUnit.addAsset(data)
        val body = NativeDataAsset()
        body.isRequired = true
        body.dataType = NativeDataAsset.DATA_TYPE.DESC
        adUnit.addAsset(body)
        val cta = NativeDataAsset()
        cta.isRequired = true
        cta.dataType = NativeDataAsset.DATA_TYPE.CTATEXT
        adUnit.addAsset(cta)
        return adUnit
    }

    /**
     * It's important to use class implementation instead of anonymous object.
     */
    private class SafeNativeListener(events: Events) : PrebidNativeAdEventListener {

        private val eventsReference = WeakReference(events)

        override fun onAdClicked() {
            Log.d(TAG, "onAdClicked called: ")
            runOnMainThread {
                eventsReference.get()?.clicked(true)
            }
        }

        override fun onAdImpression() {
            Log.d(TAG, "onAdImpression called: ")
            runOnMainThread {
                eventsReference.get()?.impression(true)
            }
        }

        override fun onAdExpired() {
            Log.d(TAG, "onAdExpired called: ")
            runOnMainThread {
                eventsReference.get()?.expired(true)
            }
        }

        private fun runOnMainThread(function: () -> Unit) {
            Handler(Looper.getMainLooper()).postAtFrontOfQueue {
                function()
            }
        }

    }

    override fun onDestroy() {
        super.onDestroy()
        adView?.destroy()
        adUnit?.destroy()
        unifiedNativeAd?.destroy()
    }
}