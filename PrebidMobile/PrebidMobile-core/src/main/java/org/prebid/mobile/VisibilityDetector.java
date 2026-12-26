/*
 *    Copyright 2020-2021 Prebid.org, Inc.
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

package org.prebid.mobile;

import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * Checks every {@link #VISIBILITY_THROTTLE_MILLIS} on the main thread whether at least half of the view is on
 * the screen, and tells the result to the listeners. The listeners count the checks to measure how long the view
 * is visible, so the checks must never run closer together than that. Each check schedules the next one, so they
 * can't pile up while the view is detached or the main thread is busy.
 */
class VisibilityDetector {
    static final long VISIBILITY_THROTTLE_MILLIS = 250;
    private boolean scheduled = false;
    private WeakReference<View> viewReference;
    private ArrayList<VisibilityListener> listeners;
    private Runnable visibilityCheck;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private static final String TAG = "VisibilityDetector";
    private final int MIN_PERCENTAGE_VIEWED = 50;


    static VisibilityDetector create(View view) {
        if (view == null) {
            LogUtil.debug(TAG, "Unable to check visibility");
            return null;
        }

        return new VisibilityDetector(view);
    }

    private VisibilityDetector(View view) {
        this.viewReference = new WeakReference<>(view);
        this.listeners = new ArrayList<VisibilityListener>();
        scheduleVisibilityCheck();
    }

    void addVisibilityListener(VisibilityListener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    boolean removeVisibilityListener(VisibilityListener listener) {
        return listeners.remove(listener);
    }

    void scheduleVisibilityCheck(){
        if(scheduled) return;
        scheduled = true;
        this.visibilityCheck = new Runnable() {
            @Override
            public void run() {
                ArrayList<VisibilityListener> currentListeners = listeners;
                if (currentListeners == null) {
                    return;
                }
                // When the view is garbage collected, this check is the last one.
                if (viewReference.get() != null) {
                    // Not View.postDelayed(): a detached view keeps its runnables until it is attached.
                    handler.postDelayed(this, VISIBILITY_THROTTLE_MILLIS);
                }
                // copy listeners to a new array to avoid concurrentmodificationexception
                ArrayList<VisibilityListener> tempList = new ArrayList<VisibilityListener>(currentListeners);
                boolean visible = isVisible();
                for (VisibilityListener listener : tempList) {
                    listener.onVisibilityChanged(visible);
                }
            }
        };
        handler.post(visibilityCheck);
    }

    boolean isVisible() {
        View view = viewReference.get();
        if (view == null || view.getVisibility() != View.VISIBLE || view.getParent() == null) {
            return false;
        }

        // A view in a detached parent, such as a list row, may still have a visible rect.
        if (!view.isAttachedToWindow()) {
            return false;
        }

        // holds the visible part of a view
        Rect clippedArea = new Rect();

        if (!view.getGlobalVisibleRect(clippedArea)) {
            return false;
        }

        final int visibleViewArea = clippedArea.height() * clippedArea.width();
        final int totalArea = view.getHeight() * view.getWidth();

        if (totalArea <= 0) {
            return false;
        }
        return 100 * visibleViewArea >= MIN_PERCENTAGE_VIEWED * totalArea;
    }

    void destroy() {
        listeners = null;
        handler.removeCallbacks(visibilityCheck);
    }

    interface VisibilityListener {
        void onVisibilityChanged(boolean visible);
    }

}