package org.prebid.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/**
 * Native event tracker for requesting ad (OpenRTB Native 1.2, section 4.7).
 * <p>
 * In-app native ads, which the SDK returns as {@link PrebidNativeAd} and the app renders with its
 * own views, fire only image-pixel ({@link EVENT_TRACKING_METHOD#IMAGE}) trackers for the
 * {@link EVENT_TYPE#IMPRESSION} and {@link EVENT_TYPE#VIEWABLE_MRC50} events, once the ad view has
 * been at least 50% visible for one second.
 * <p>
 * The only JavaScript trackers ({@link EVENT_TRACKING_METHOD#JS}) that run on that path are Open
 * Measurement verification scripts: event 555, as in the IAB guidance
 * <a href="https://github.com/InteractiveAdvertisingBureau/AdCOM/blob/master/OpenRTB%20support%20for%20OMSDK.md">
 * OpenRTB support for OMSDK</a>. The SDK runs them in an OM SDK session for the ad view. Request them with
 * {@link EVENT_TYPE#CUSTOM} and {@link EVENT_TYPE#setID} 555. Other JavaScript trackers and the other events
 * are not fired, so request only {@link EVENT_TRACKING_METHOD#IMAGE} for the impression events.
 * <p>
 * Native ads rendered by the Prebid Universal Creative in the ad server's web view handle
 * trackers there, not in the SDK.
 */
public class NativeEventTracker {

    /**
     * Event type.
     */
    public enum EVENT_TYPE {
        IMPRESSION(1),
        VIEWABLE_MRC50(2),
        VIEWABLE_MRC100(3),
        VIEWABLE_VIDEO50(4),
        CUSTOM(500);
        private int id;

        EVENT_TYPE(final int id) {
            this.id = id;
        }

        public int getID() {
            return this.id;
        }

        public void setID(int id) {
            if (this.equals(CUSTOM) && !inExistingValue(id)) {
                this.id = id;
            }
        }

        private boolean inExistingValue(int id) {
            EVENT_TYPE[] possibleValues = this.getDeclaringClass().getEnumConstants();
            for (EVENT_TYPE value : possibleValues) {
                if (!value.equals(EVENT_TYPE.CUSTOM) && value.getID() == id) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Event tracking method. In-app native ads ({@link PrebidNativeAd}) support {@link #IMAGE}, and
     * {@link #JS} only for Open Measurement verification scripts (event 555).
     */
    public enum EVENT_TRACKING_METHOD {
        /**
         * Image pixel, requested with an HTTP GET.
         */
        IMAGE(1),
        /**
         * JavaScript tracker. For in-app native ads ({@link PrebidNativeAd}), only Open Measurement
         * verification scripts (event 555) are executed; other JavaScript trackers are skipped.
         */
        JS(2),
        CUSTOM(500);
        private int id;

        EVENT_TRACKING_METHOD(final int id) {
            this.id = id;
        }

        public int getID() {
            return this.id;
        }

        public void setID(int id) {
            if (this.equals(CUSTOM) && !inExistingValue(id)) {
                this.id = id;
            }
        }

        private boolean inExistingValue(int id) {
            EVENT_TRACKING_METHOD[] possibleValues = this.getDeclaringClass().getEnumConstants();
            for (EVENT_TRACKING_METHOD value : possibleValues) {
                if (!value.equals(EVENT_TRACKING_METHOD.CUSTOM) && value.getID() == id) {
                    return true;
                }
            }
            return false;
        }
    }

    EVENT_TYPE event;
    ArrayList<EVENT_TRACKING_METHOD> methods;
    Object extObject;

    public NativeEventTracker(EVENT_TYPE event, ArrayList<EVENT_TRACKING_METHOD> methods) {
        this.event = event;
        if (methods == null || methods.isEmpty()) {
            throw new NullPointerException("Methods are required");
        }
        this.methods = methods;
    }

    public void setExt(Object extObject) {
        if (extObject instanceof JSONObject || extObject instanceof JSONArray) {
            this.extObject = extObject;
        }
    }

    public EVENT_TYPE getEvent() {
        return event;
    }

    public ArrayList<EVENT_TRACKING_METHOD> getMethods() {
        return methods;
    }

    public Object getExtObject() {
        return extObject;
    }
}
