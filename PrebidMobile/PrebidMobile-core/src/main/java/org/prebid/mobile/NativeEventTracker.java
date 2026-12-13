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
 * been at least 50% visible for one second. JavaScript trackers ({@link EVENT_TRACKING_METHOD#JS})
 * and the other events are not fired on that path, so request only
 * {@link EVENT_TRACKING_METHOD#IMAGE} for in-app native ads. JavaScript trackers are tracked in
 * <a href="https://github.com/prebid/prebid-mobile-android/issues/603">prebid-mobile-android#603</a>.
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
     * Event tracking method. In-app native ads ({@link PrebidNativeAd}) support only {@link #IMAGE}.
     */
    public enum EVENT_TRACKING_METHOD {
        /**
         * Image pixel, requested with an HTTP GET. The only method {@link PrebidNativeAd} fires.
         */
        IMAGE(1),
        /**
         * JavaScript tracker. Not executed for in-app native ads ({@link PrebidNativeAd}); such
         * trackers are skipped.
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
