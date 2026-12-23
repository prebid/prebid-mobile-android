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

package org.prebid.mobile.renderingtestapp.utils

import android.widget.ImageView
import com.bumptech.glide.Glide

fun String.getAdDescription(refreshIntervalSec: Int, impressionCount: Int): String {
    return "Config ID: $this\n" +
            "Refresh Interval: $refreshIntervalSec sec\n" +
            "Impressions Count: $impressionCount"
}

fun loadImage(view: ImageView, url: String) {
    Glide.with(view.context)
            .load(url)
            .into(view)
}

/** Binds an optional image to a view that may be reused for another ad. */
fun loadImageIfAny(view: ImageView?, url: String?) {
    if (view == null) return

    if (url.isNullOrBlank()) {
        Glide.with(view.context).clear(view)
        view.setImageDrawable(null)
    } else {
        loadImage(view, url)
    }
}
