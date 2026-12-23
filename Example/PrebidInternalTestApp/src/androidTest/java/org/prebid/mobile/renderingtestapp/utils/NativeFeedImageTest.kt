package org.prebid.mobile.renderingtestapp.utils

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.widget.ImageView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNull
import org.junit.Test

class NativeFeedImageTest {

    @Test
    fun missingImageClearsTheDrawableFromThePreviousAd() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = ImageView(instrumentation.targetContext)
            for (url in listOf(null, "")) {
                view.setImageDrawable(ColorDrawable(Color.RED))

                loadImageIfAny(view, url)

                assertNull(view.drawable)
            }
        }
    }
}
