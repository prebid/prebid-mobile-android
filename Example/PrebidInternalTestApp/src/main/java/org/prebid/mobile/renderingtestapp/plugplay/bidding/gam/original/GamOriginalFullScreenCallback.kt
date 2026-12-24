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

import android.util.Log
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.FullScreenContentCallback

/**
 * In the Original API the GAM SDK shows the full-screen ad, so the screen counts what GAM reports about it.
 */
internal fun createGamFullScreenContentCallback(
    tag: String,
    onDisplayed: () -> Unit,
    onClosed: () -> Unit,
    onClicked: () -> Unit,
    onFailedToShow: () -> Unit
): FullScreenContentCallback = object : FullScreenContentCallback() {

    override fun onAdShowedFullScreenContent() = onDisplayed()

    override fun onAdDismissedFullScreenContent() = onClosed()

    override fun onAdClicked() = onClicked()

    override fun onAdFailedToShowFullScreenContent(adError: AdError) {
        Log.e(tag, "onAdFailedToShowFullScreenContent: $adError")
        onFailedToShow()
    }
}
