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

package org.prebid.mobile.rendering.utils.broadcast;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.view.Display;
import org.prebid.mobile.LogUtil;

public class OrientationBroadcastReceiver extends BroadcastReceiver {

    private static final String TAG = OrientationBroadcastReceiver.class.getSimpleName();

    private Context applicationContext;

    // -1 until this gets set at least once
    private int lastRotation = -1;
    private boolean orientationChanged;

    @Override
    public void onReceive(Context context, Intent intent) {
        LogUtil.debug(TAG, "onReceive");
        if (Intent.ACTION_CONFIGURATION_CHANGED.equals(intent.getAction())) {
            int orientation = getDisplayRotation();
            if (orientation != lastRotation) {
                lastRotation = orientation;
                setOrientationChanged(true);
                handleOrientationChange(lastRotation);
            } else {
                setOrientationChanged(false);
            }
        }
    }

    public boolean isOrientationChanged() {
        LogUtil.debug(TAG, "isOrientationChanged: " + orientationChanged);
        return orientationChanged;
    }

    public void setOrientationChanged(boolean orientationChanged) {
        LogUtil.debug(TAG, "setOrientationChanged: " + orientationChanged);
        this.orientationChanged = orientationChanged;
    }

    public void handleOrientationChange(int currentRotation){
        LogUtil.debug(TAG, "handleOrientationChange currentRotation = " + currentRotation);
    }

    /**
     * Reads the rotation through DisplayManager. Unlike WindowManager, it can be used from the
     * application context without StrictMode's incorrect-context-use violation. Without a primary
     * display it returns the last rotation, so the orientation doesn't count as changed.
     */
    private int getDisplayRotation() {
        Context context = applicationContext;
        DisplayManager displayManager = context != null
                ? (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE)
                : null;
        Display display = displayManager != null ? displayManager.getDisplay(Display.DEFAULT_DISPLAY) : null;
        return display != null ? display.getRotation() : lastRotation;
    }

    public void register(final Context context) {
        if (context != null) {
            LogUtil.debug(TAG, "register");
            applicationContext = context.getApplicationContext();
            if (applicationContext != null) {
                applicationContext.registerReceiver(this, new IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED));
            }
        }
    }

    public void unregister() {
        if (applicationContext != null) {
            LogUtil.debug(TAG, "unregister");
            applicationContext.unregisterReceiver(this);
            applicationContext = null;
        }
    }
}
