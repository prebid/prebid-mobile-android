/*
 *    Copyright 2018-2019 Prebid.org, Inc.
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

import android.content.Context;
import android.text.TextUtils;
import android.util.Pair;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.prebid.mobile.api.eid.ExtendedId;
import org.prebid.mobile.api.eid.ExtendedIdProvider;
import org.prebid.mobile.api.plugin.PluginCapability;
import org.prebid.mobile.rendering.listeners.SdkInitializationListener;
import org.prebid.mobile.LogUtil;
import org.prebid.mobile.rendering.models.openrtb.bidRequests.Ext;
import org.prebid.mobile.rendering.sdk.PrebidContextHolder;
import org.prebid.mobile.rendering.sdk.UserConsentUtils;
import org.prebid.mobile.rendering.sdk.deviceData.managers.UserConsentManager;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * TargetingParams class sets the Targeting parameters like yob, gender, location
 * and other custom parameters for the adUnits to be made available in the auction.
 */
public class TargetingParams {

    private static String publisherName;
    private static String domain = "";
    private static String storeUrl = "";
    private static String bundleName = null;
    private static String omidPartnerName;
    private static String omidPartnerVersion;
    @Nullable
    private static String openRtbConfig;
    private static Pair<Float, Float> userLatLon;
    private static Ext userExt;
    private static Boolean sendSharedId = false;
    
    /**
     * Location decimal precision for geo-targeting. Default is null (no precision limit).
     * Valid values: null (no limit), 0-6 decimal places
     */
    @Nullable
    private static Integer locationDecimalPrecision = null;


    private static final Set<String> accessControlList = new HashSet<>();
    private static final Set<String> userKeywordsSet = new HashSet<>();
    private static final Map<String, Set<String>> extDataDictionary = new HashMap<>();
    /**
     * The static external user IDs. Providers are registered as {@link PluginCapability#EXTENDED_IDS}.
     */
    private static final ExtendedIdRegistry extendedIdRegistry = new ExtendedIdRegistry();

    private TargetingParams() {
    }


    /* -------------------- User data -------------------- */
    /**
     * Sets user latitude and longitude
     *
     * @param latitude  User latitude
     * @param longitude User longitude
     */
    public static void setUserLatLng(
        Float latitude,
        Float longitude
    ) {
        if (latitude == null || longitude == null) {
            userLatLon = null;
            return;
        }
        userLatLon = new Pair<>(latitude, longitude);
    }

    public static Pair<Float, Float> getUserLatLng() {
        return userLatLon;
    }

    /**
     * Sets the decimal precision for location coordinates (latitude/longitude) in geo-targeting.
     * This helps control the precision of location data sent in ad requests for privacy purposes.
     * 
     * <p>Precision levels and their practical meaning:</p>
     * <ul>
     *   <li>null = No precision limit (default, maintains current behavior)</li>
     *   <li>0 = Whole numbers (~111 km precision)</li>
     *   <li>1 = ~11.1 km precision</li>
     *   <li>2 = ~1.1 km precision</li>
     *   <li>3 = ~110 m precision</li>
     *   <li>4 = ~11 m precision</li>
     *   <li>5 = ~1.1 m precision</li>
     *   <li>6 = ~0.11 m precision (maximum recommended)</li>
     * </ul>
     * 
     * <p>Values outside the 0-6 range will be clamped to valid range.</p>
     * 
     * @param precision Number of decimal places to keep, or null for no limit
     */
    public static void setLocationDecimalPrecision(@Nullable Integer precision) {
        Integer originalPrecision = precision;
        if (precision != null) {
            precision = Math.max(Math.min(precision, 6), 0);
        }
        TargetingParams.locationDecimalPrecision = precision;
        
        // Log precision changes for debugging
        if (originalPrecision != null && !originalPrecision.equals(precision)) {
            LogUtil.debug("Location precision clamped from " + originalPrecision + " to " + precision);
        }
    }

    /**
     * Gets the current decimal precision setting for location coordinates.
     * 
     * @return Current precision setting (null for no limit, 0-6 for decimal places)
     */
    @Nullable
    public static Integer getLocationDecimalPrecision() {
        return locationDecimalPrecision;
    }

    /**
     * This method obtains the user keyword for global user targeting
     * Inserts the given element in the set if it is not already present.
     */
    public static void addUserKeyword(String keyword) {
        userKeywordsSet.add(keyword);
    }

    /**
     * This method obtains the user keyword set for global user targeting
     * Adds the elements of the given set to the set.
     */
    public static void addUserKeywords(Set<String> keywords) {
        userKeywordsSet.addAll(keywords);
    }

    /**
     * This method allows to remove specific user keyword from global user targeting
     */
    public static void removeUserKeyword(String keyword) {
        userKeywordsSet.remove(keyword);
    }

    /**
     * This method allows to remove all keywords from the set of global user targeting
     */
    public static void clearUserKeywords() {
        userKeywordsSet.clear();
    }

    public static String getUserKeywords() {
        String result = TextUtils.join(",", userKeywordsSet);
        if (result.isEmpty()) return null;
        return result;
    }

    public static Set<String> getUserKeywordsSet() {
        return userKeywordsSet;
    }

    /* -------------------- Ids -------------------- */

    /**
     * Adds a static external user ID, replacing the ID that has the same {@code source}.
     * <p>
     * IDs from other sources stay in place, so independent integrations can each manage their own ID.
     * Prefer this over {@link #setExternalUserIds(List)}, which replaces the whole list.
     * <p>
     * For IDs that change during the session (e.g. an identity SDK that refreshes tokens), implement
     * {@link ExtendedIdProvider} and register it with
     * {@link PrebidMobile#registerPlugin(Object, PluginCapability)} as
     * {@link PluginCapability#EXTENDED_IDS}. Identity vendors may ship ready-made providers.
     *
     * @see #removeExternalUserId(String)
     * @see #clearExternalUserIds()
     */
    public static void addExternalUserId(@NonNull ExternalUserId userId) {
        extendedIdRegistry.staticProvider.addUserId(userId);
    }

    /**
     * Removes the static external user ID with the given {@code source}.
     * IDs from registered providers are not affected.
     */
    public static void removeExternalUserId(@NonNull String source) {
        extendedIdRegistry.staticProvider.removeUserId(source);
    }

    /**
     * Removes all static external user IDs. IDs from registered providers are not affected.
     */
    public static void clearExternalUserIds() {
        extendedIdRegistry.staticProvider.clear();
    }

    /**
     * Replaces all static external user IDs with the given list. Pass {@code null} to clear.
     * See: {@link ExternalUserId}.
     *
     * @deprecated This method is deprecated and will be removed in 4.0. It replaces the whole list,
     * so it can overwrite IDs set by other integrations. Use {@link #addExternalUserId(ExternalUserId)},
     * {@link #removeExternalUserId(String)} or {@link #clearExternalUserIds()} instead.
     */
    @Deprecated
    public static void setExternalUserIds(@Nullable List<ExternalUserId> userIds) {
        extendedIdRegistry.staticProvider.setUserIds(userIds);
    }

    /**
     * Returns the static external user IDs. Provider IDs and SharedID are not included.
     *
     * @deprecated This method is deprecated and will be removed in 4.0. It returns only the static
     * IDs. Use {@link #getExtendedIds()} to get the IDs the SDK adds to bid requests.
     */
    @Deprecated
    public static List<ExternalUserId> getExternalUserIds() {
        return extendedIdRegistry.staticProvider.getExternalUserIds();
    }

    /**
     * Returns the IDs the SDK adds to bid requests, in order: the static IDs, then SharedID when
     * {@link #getSendSharedId()} is {@code true}, then the IDs of the providers registered as
     * {@link PluginCapability#EXTENDED_IDS}, in registration order. EIDs set through
     * {@link #setUserExt(Ext)} or an ORTB config are sent too, but aren't in this list.
     * <p>
     * An ID is skipped if its JSON can't be sent, and a provider's ID also if its source is already
     * in the list (see {@link ExtendedIdProvider}). Calls {@link ExtendedIdProvider#getExtendedIds()}
     * on every provider, and returns each ID as a copy of the JSON it is sent with.
     */
    @NonNull
    public static List<ExtendedId> getExtendedIds() {
        ExtendedId sharedId = Boolean.TRUE.equals(sendSharedId) ? SharedId.getIdentifier() : null;
        return extendedIdRegistry.getAllExtendedIds(sharedId);
    }

    /**
     * When true, the SharedID external user id is added to outgoing auction requests.
     * App developers are encouraged to consult with their legal team before enabling this feature.
     *
     * See `TargetingParams.sharedId` for details.
     *
     * @param sendSharedId the Boolean flag to determine if the SharedID external user id
     *                     is to be added to outgoing auction requests
     */
    public static void setSendSharedId(Boolean sendSharedId) {
        TargetingParams.sendSharedId = sendSharedId;
    }

    public static Boolean getSendSharedId() { return sendSharedId; }

    /**
     * A randomly generated Prebid-owned first-party identifier
     *
     * Unless reset, SharedID remains consistent throughout the current app session. The same id may also persist
     * indefinitely across multiple app sessions if local storage access is allowed. SharedID values are NOT consistent
     * across different apps on the same device.
     *
     * Note: SharedId is only sent with auction requests if `TargetingParams.sendSharedId` is set to true.
     */
    public static ExternalUserId getSharedId() {
        return SharedId.getIdentifier();
    }

    /**
     * Resets and clears out of local storage the existing SharedID value, after which `TargetingParams.sharedId` will
     * return a new randomized value.
     */
    public static void resetSharedId() {
        SharedId.resetIdentifier();
    }

    /* -------------------- Context and application data -------------------- */

    /**
     * Sets publisher name
     *
     * @param publisherName Publisher name
     */
    public static void setPublisherName(String publisherName) {
        TargetingParams.publisherName = publisherName;
    }

    public static String getPublisherName() {
        return TargetingParams.publisherName;
    }


    /**
     * Set the domain of your app for targeting purpose
     *
     * @param domain domain of your app
     */
    public static synchronized void setDomain(String domain) {
        TargetingParams.domain = domain;
    }

    /**
     * Get the domain of your app
     *
     * @return domain of your app
     */
    public static synchronized String getDomain() {
        return domain;
    }

    /**
     * Set the store url of your app
     *
     * @param storeUrl store url
     */
    public static synchronized void setStoreUrl(String storeUrl) {
        TargetingParams.storeUrl = storeUrl;
    }

    /**
     * Get the store url of your app
     *
     * @return store url
     */
    public static synchronized String getStoreUrl() {
        return storeUrl;
    }

    /**
     * Get the platform-specific identifier, should be bundle/package name
     */
    public static synchronized String getBundleName() {
        if (TextUtils.isEmpty(bundleName)) {
            Context context = PrebidContextHolder.getContext();
            if (context != null) {
                return context.getPackageName();
            }
        }
        return bundleName;
    }

    /**
     * Set the platform-specific identifier for targeting purpose
     * Should be bundle/package name
     */
    public static synchronized void setBundleName(String bundleName) {
        TargetingParams.bundleName = bundleName;
    }

    /**
     * This method obtains the context data keyword & value context for global context targeting
     * if the key already exists the value will be appended to the list. No duplicates will be added
     * (app.ext.data)
     */
    public static void addExtData(
        String key,
        String value
    ) {
        Util.addValue(extDataDictionary, key, value);
    }

    /**
     * This method obtains the context data keyword & values set for global context targeting.
     * the values if the key already exist will be replaced with the new set of values
     */
    public static void updateExtData(
        String key,
        Set<String> value
    ) {
        extDataDictionary.put(key, value);
    }

    /**
     * This method allows to remove specific context data keyword & values set from global context targeting
     */
    public static void removeExtData(String key) {
        extDataDictionary.remove(key);
    }

    /**
     * This method allows to remove all context data set from global context targeting
     */
    public static void clearExtData() {
        extDataDictionary.clear();
    }

    public static Map<String, Set<String>> getExtDataDictionary() {
        return extDataDictionary;
    }

    /* -------------------- Publishers -------------------- */

    /**
     * This method obtains a bidder name allowed to receive global targeting
     * (ext.prebid.data)
     */
    public static void addBidderToAccessControlList(String bidderName) {
        accessControlList.add(bidderName);
    }

    /**
     * This method allows to remove specific bidder name
     */
    public static void removeBidderFromAccessControlList(String bidderName) {
        accessControlList.remove(bidderName);
    }

    /**
     * This method allows to remove all the bidder name set
     */
    public static void clearAccessControlList() {
        accessControlList.clear();
    }

    public static Set<String> getAccessControlList() {
        return accessControlList;
    }

    /**
     * OMID signaling
     */
    @Nullable
    public static String getOmidPartnerName() {
        return omidPartnerName;
    }

    public static void setOmidPartnerName(@Nullable String omidPartnerName) {
        TargetingParams.omidPartnerName = omidPartnerName;
    }

    @Nullable
    public static String getOmidPartnerVersion() {
        return omidPartnerVersion;
    }

    public static void setOmidPartnerVersion(@Nullable String omidPartnerVersion) {
        TargetingParams.omidPartnerVersion = omidPartnerVersion;
    }


    /* -------------------- Consents -------------------- */

    /**
     * Sets subject to COPPA. Null to set undefined. <br><br>
     * <p>
     * Must be called only after {@link PrebidMobile#initializeSdk(Context, String, SdkInitializationListener)}.
     */
    public static void setSubjectToCOPPA(@Nullable Boolean value) {
        UserConsentUtils.tryToSetSubjectToCoppa(value);
    }

    /**
     * Gets subject to COPPA. Null is undefined. <br><br>
     * <p>
     * Must be called only after {@link PrebidMobile#initializeSdk(Context, String, SdkInitializationListener)}.
     */
    @Nullable
    public static Boolean isSubjectToCOPPA() {
        return UserConsentUtils.tryToGetSubjectToCoppa();
    }

    /**
     * Sets subject to GDPR for Prebid. It uses custom static field, not IAB. <br><br>
     * <p>
     * Must be called only after {@link PrebidMobile#initializeSdk(Context, String, SdkInitializationListener)}.
     */
    public static void setSubjectToGDPR(@Nullable Boolean value) {
        UserConsentUtils.tryToSetPrebidSubjectToGdpr(value);
    }

    /**
     * Gets any given subject to GDPR in that order. <br>
     * 1) Prebid subject to GDPR custom value, if present. <br>
     * 2) IAB subject to GDPR TCF 2.0. <br>
     * Otherwise, null. <br><br>
     * <p>
     * Must be called only after {@link PrebidMobile#initializeSdk(Context, String, SdkInitializationListener)}.
     */
    @Nullable
    public static Boolean isSubjectToGDPR() {
        return UserConsentUtils.tryToGetSubjectToGdpr();
    }

    /**
     * Sets GDPR consent for Prebid. It uses custom static field, not IAB. <br><br>
     * <p>
     * Must be called only after {@link PrebidMobile#initializeSdk(Context, String, SdkInitializationListener)}.
     */
    public static void setGDPRConsentString(@Nullable String consent) {
        UserConsentUtils.tryToSetPrebidGdprConsent(consent);
    }

    /**
     * Gets any given GDPR consent in that order. <br>
     * 1) Prebid GDPR consent custom value, if present. <br>
     * 2) IAB GDPR consent TCF 2.0. <br>
     * Otherwise, null. <br><br>
     * <p>
     * Must be called only after {@link PrebidMobile#initializeSdk(Context, String, SdkInitializationListener)}.
     */
    @Nullable
    public static String getGDPRConsentString() {
        return UserConsentUtils.tryToGetGdprConsent();
    }

    /**
     * Sets Prebid custom GDPR purpose consents (device access consent). <br><br>
     * <p>
     * Must be called only after {@link PrebidMobile#initializeSdk(Context, String, SdkInitializationListener)}.
     */
    public static void setPurposeConsents(@Nullable String purposeConsents) {
        UserConsentUtils.tryToSetPrebidGdprPurposeConsents(purposeConsents);
    }

    /**
     * Gets any given purpose consent for set index in that order. <br>
     * 1) Prebid GDPR purpose consent custom value, if present. <br>
     * 2) IAB GDPR TCF 2.0 purpose consent. <br>
     * Returns null if purpose consent isn't set or index is out of bounds. <br><br>
     * <p>
     * Must be called only after {@link PrebidMobile#initializeSdk(Context, String, SdkInitializationListener)}.
     */
    @Nullable
    public static Boolean getPurposeConsent(int index) {
        return UserConsentUtils.tryToGetGdprPurposeConsent(index);
    }

    /**
     * Gets any given purpose consent for set index in that order. <br>
     * 1) Prebid GDPR purpose consent custom value, if present. <br>
     * 2) IAB GDPR TCF 2.0 purpose consent. <br>
     * Otherwise, null.
     * <p>
     * Must be called only after {@link PrebidMobile#initializeSdk(Context, String, SdkInitializationListener)}.
     */
    @Nullable
    public static String getPurposeConsents() {
        return UserConsentUtils.tryToGetGdprPurposeConsents();
    }

    /**
     * Whether the SDK may access device data, such as the advertising ID and the SharedId.<br><br>
     * GDPR applicability and Purpose 1 consent are resolved separately: the value set with
     * {@link #setSubjectToGDPR(Boolean)} / {@link #setPurposeConsents(String)}, if any,
     * otherwise the CMP's IAB TCF value.
     * <p>
     * Must be called only after {@link PrebidMobile#initializeSdk(Context, String, SdkInitializationListener)}.
     */
    @Nullable
    public static Boolean getDeviceAccessConsent() {
        return UserConsentUtils.tryToGetDeviceAccessConsent();
    }

    /**
     * Makes the SDK trust the GDPR applicability signal when it decides whether TCF consent
     * governs access to device data.
     * <p>
     * The signal is the value set with {@link #setSubjectToGDPR(Boolean)}, or otherwise
     * {@code IABTCF_gdprApplies} written by the CMP.
     * <p>
     * By default ({@code false}), a TCF Purpose 1 refusal withholds device data, such as the
     * advertising ID and the SharedId, even when the signal says GDPR does not apply. Some CMPs
     * write the {@code IABTCF_} keys in every region, with {@code IABTCF_gdprApplies = 0} and an
     * all-zero {@code IABTCF_PurposeConsents} outside the EEA.
     * <p>
     * When {@code true} and the signal says GDPR does not apply, the SDK doesn't apply the TCF
     * purposes and reads device data whatever their values. Nothing changes when GDPR applies
     * or when its applicability is unknown. The flag doesn't change how LMT and COPPA are handled:
     * {@code device.lmt} and {@code regs.coppa} are still sent. Consent strings are still sent
     * unchanged.
     */
    public static void setTrustGDPRApplies(boolean trustGDPRApplies) {
        UserConsentManager.setTrustGDPRApplies(trustGDPRApplies);
    }

    /**
     * Whether the SDK trusts the GDPR applicability signal. See {@link #setTrustGDPRApplies(boolean)}.
     */
    public static boolean isTrustGDPRApplies() {
        return UserConsentManager.isTrustGDPRApplies();
    }

    @Nullable
    public static String getGlobalOrtbConfig() {
        return openRtbConfig;
    }

    /**
     * Sets global OpenRTB JSON string for merging with the original request.
     * Expected format: {@code "{"new_field": "value"}"}.
     * @param config JSON OpenRTB string.
     */
    public static void setGlobalOrtbConfig(String config) {
        openRtbConfig = config;
    }


    /* -------------------- Ext -------------------- */

    /**
     * Sets user Ext
     *
     * @param ext Placeholder for exchange-specific extensions to OpenRTB.
     */
    public static void setUserExt(Ext ext) {
        userExt = ext;
    }

    public static Ext getUserExt() {
        return userExt;
    }

}
