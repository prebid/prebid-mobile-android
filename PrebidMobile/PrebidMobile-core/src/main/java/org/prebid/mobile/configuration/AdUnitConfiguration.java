package org.prebid.mobile.configuration;

import androidx.annotation.FloatRange;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.prebid.mobile.AdSize;
import org.prebid.mobile.BannerParameters;
import org.prebid.mobile.ContentObject;
import org.prebid.mobile.LogUtil;
import org.prebid.mobile.VideoParameters;
import org.prebid.mobile.api.data.AdFormat;
import org.prebid.mobile.api.data.AdUnitFormat;
import org.prebid.mobile.api.data.Position;
import org.prebid.mobile.rendering.bidding.data.bid.BidResponse;
import org.prebid.mobile.rendering.interstitial.InterstitialSizes;
import org.prebid.mobile.rendering.interstitial.rewarded.RewardManager;
import org.prebid.mobile.rendering.models.AdPosition;
import org.prebid.mobile.rendering.models.PlacementType;
import org.prebid.mobile.rendering.utils.helpers.Utils;
import org.prebid.mobile.rendering.video.ExoPlayerView;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;


public class AdUnitConfiguration {

    public static final String TAG = "AdUnitConfiguration";
    public static final int SKIP_OFFSET_NOT_ASSIGNED = -1;

    private boolean isRewarded;
    private boolean isBuiltInVideo = false;
    private boolean isMuted = false;
    /**
     * Null until the publisher sets it. Interstitials hide the sound button unless asked for,
     * banner video shows it unless hidden explicitly; see {@link #isSoundButtonVisible(boolean)}.
     */
    @Nullable
    private Boolean isSoundButtonVisible;
    private boolean isOriginalAdUnit = false;
    private boolean hasEndCard = false;
    private boolean isFullScreen = false;
    private boolean isDisplayRequested = true;
    private boolean isMissingBannerSizesLogged = false;

    private int videoSkipOffset = SKIP_OFFSET_NOT_ASSIGNED;
    private int autoRefreshDelayInMillis = 0;
    private int skipDelay = 10;
    private final int broadcastId;
    private float videoInitialVolume = ExoPlayerView.DEFAULT_INITIAL_VIDEO_VOLUME;
    private double closeButtonArea = 0;
    private double skipButtonArea = 0;

    private int maxVideoDuration = 3600;

    private String configId;
    private String pbAdSlot;
    private String interstitialSize;
    private String impressionUrl;
    private String fingerprint = Utils.generateUUIDTimeBased();
    @Nullable
    private String gpid;
    @Nullable
    private String impOrtbConfig;
    @Nullable
    private String globalOrtbConfig;

    private Position closeButtonPosition = Position.TOP_RIGHT;
    private Position skipButtonPosition = Position.TOP_RIGHT;
    private AdSize minSizePercentage;
    private PlacementType placementType;

    /**
     * Global ad position for all ad units.
     */
    @NonNull
    private AdPosition adPosition = AdPosition.UNDEFINED;

    @Nullable
    private ContentObject appContent;
    private BannerParameters bannerParameters;
    private VideoParameters videoParameters;
    private NativeAdUnitConfiguration nativeConfiguration;
    private RewardManager rewardManager = new RewardManager();

    private final EnumSet<AdFormat> adFormats = EnumSet.noneOf(AdFormat.class);
    private final HashSet<AdSize> adSizes = new HashSet<>();

    public AdUnitConfiguration() {
        broadcastId = Utils.generateRandomInt();
    }

    /**
     * Creates a rendering copy of an ad unit's configuration.
     * <p>
     * Rendering rewrites the configuration it is handed: the creative pipeline narrows
     * {@link #getAdFormats()} to the format of the winning creative, and the video player turns
     * off auto refresh and records the built in video state. A copy keeps those writes away from
     * the ad unit itself, so a multiformat ad unit still requests every configured format on the
     * next auction.
     * <p>
     * {@code fingerprint} is carried over because plugin event listeners are registered under it.
     * {@code broadcastId} is not: each rendering registers its own event receiver under it, and a
     * shared id would let the in-app browser's close broadcast reach every earlier rendering of
     * the same ad unit that is still registered. The mutable sub configurations are shared on
     * purpose: the reward, banner, video and native settings are read back through the ad unit
     * after rendering.
     */
    public AdUnitConfiguration(@NonNull AdUnitConfiguration source) {
        broadcastId = Utils.generateRandomInt();
        fingerprint = source.fingerprint;

        isRewarded = source.isRewarded;
        isBuiltInVideo = source.isBuiltInVideo;
        isMuted = source.isMuted;
        isSoundButtonVisible = source.isSoundButtonVisible;
        isOriginalAdUnit = source.isOriginalAdUnit;
        hasEndCard = source.hasEndCard;
        isFullScreen = source.isFullScreen;
        isDisplayRequested = source.isDisplayRequested;
        isMissingBannerSizesLogged = source.isMissingBannerSizesLogged;

        videoSkipOffset = source.videoSkipOffset;
        autoRefreshDelayInMillis = source.autoRefreshDelayInMillis;
        skipDelay = source.skipDelay;
        videoInitialVolume = source.videoInitialVolume;
        closeButtonArea = source.closeButtonArea;
        skipButtonArea = source.skipButtonArea;
        maxVideoDuration = source.maxVideoDuration;

        configId = source.configId;
        pbAdSlot = source.pbAdSlot;
        interstitialSize = source.interstitialSize;
        impressionUrl = source.impressionUrl;
        gpid = source.gpid;
        impOrtbConfig = source.impOrtbConfig;
        globalOrtbConfig = source.globalOrtbConfig;

        closeButtonPosition = source.closeButtonPosition;
        skipButtonPosition = source.skipButtonPosition;
        minSizePercentage = source.minSizePercentage;
        placementType = source.placementType;
        adPosition = source.adPosition;

        appContent = source.appContent;
        bannerParameters = source.bannerParameters;
        videoParameters = source.videoParameters;
        nativeConfiguration = source.nativeConfiguration;
        rewardManager = source.rewardManager;

        adFormats.addAll(source.adFormats);
        adSizes.addAll(source.adSizes);
    }

    public void modifyUsingBidResponse(@Nullable BidResponse bidResponse) {
        if (bidResponse != null) {
            impressionUrl = bidResponse.getImpressionEventUrl();
        }
    }

    public void setConfigId(String configId) {
        this.configId = configId;
    }

    public String getConfigId() {
        return configId;
    }

    public void setPbAdSlot(String pbAdSlot) {
        this.pbAdSlot = pbAdSlot;
    }

    public String getPbAdSlot() {
        return pbAdSlot;
    }

    public void setMinSizePercentage(@Nullable AdSize minSizePercentage) {
        this.minSizePercentage = minSizePercentage;
    }

    @Nullable
    public AdSize getMinSizePercentage() {
        return minSizePercentage;
    }

    /**
     * Should be replaced by the sizes in {@link BannerParameters} or {@link VideoParameters}.
     */
    @Deprecated
    public void addSize(@Nullable AdSize size) {
        if (size != null) {
            adSizes.add(size);
        }
    }

    /**
     * Should be replaced by the sizes in {@link BannerParameters} or {@link VideoParameters}.
     */
    @Deprecated
    public void addSizes(AdSize... sizes) {
        adSizes.addAll(Arrays.asList(sizes));
    }

    /**
     * Should be replaced by the sizes in {@link BannerParameters} or {@link VideoParameters}.
     */
    @Deprecated
    public void addSizes(@Nullable Set<AdSize> sizes) {
        if (sizes != null) {
            adSizes.addAll(sizes);
        }
    }

    /**
     * Should be replaced by the sizes in {@link BannerParameters} or {@link VideoParameters}.
     */
    @Deprecated
    @NonNull
    public HashSet<AdSize> getSizes() {
        return adSizes;
    }

    public void setBannerParameters(BannerParameters parameters) {
        bannerParameters = parameters;
    }

    @Nullable
    public BannerParameters getBannerParameters() {
        return bannerParameters;
    }

    public void setVideoParameters(VideoParameters parameters) {
        videoParameters = parameters;
    }

    @Nullable
    public VideoParameters getVideoParameters() {
        return videoParameters;
    }


    public void setBuiltInVideo(boolean builtInVideo) {
        isBuiltInVideo = builtInVideo;
    }

    public boolean isBuiltInVideo() {
        return isBuiltInVideo;
    }

    public void setIsMuted(boolean isMuted) {
        this.isMuted = isMuted;
    }

    public boolean isMuted() {
        return isMuted;
    }

    public void setIsSoundButtonVisible(boolean isSoundButtonVisible) {
        this.isSoundButtonVisible = isSoundButtonVisible;
    }

    /**
     * The full screen default: true only when the publisher asked for the sound button, as
     * interstitial and rewarded ads hide it otherwise. A banner renderer must not use this
     * getter, because banner video shows the button unless it was hidden explicitly; it reads
     * {@link #isSoundButtonVisible(boolean) isSoundButtonVisible(true)} instead.
     */
    public boolean isSoundButtonVisible() {
        return isSoundButtonVisible(false);
    }

    /**
     * The publisher's setting, or {@code defaultValue} when none was made. Pass the default of
     * the ad type being rendered: {@code true} for banner video, which has always shown the
     * volume control, so only an explicit
     * {@link #setIsSoundButtonVisible(boolean) setIsSoundButtonVisible(false)} hides it;
     * {@code false} for full screen ads, which {@link #isSoundButtonVisible()} does.
     */
    public boolean isSoundButtonVisible(boolean defaultValue) {
        return isSoundButtonVisible != null ? isSoundButtonVisible : defaultValue;
    }

    public void setAutoRefreshDelay(int autoRefreshDelayInSeconds) {
        if (autoRefreshDelayInSeconds < 0) {
            LogUtil.error(TAG, "Auto refresh delay can't be less then 0.");
            return;
        }
        if (autoRefreshDelayInSeconds == 0) {
            LogUtil.debug(TAG, "Only one request, without auto refresh.");
            autoRefreshDelayInMillis = 0;
            return;
        }
        autoRefreshDelayInMillis = Utils.clampAutoRefresh(autoRefreshDelayInSeconds);
    }

    public int getAutoRefreshDelay() {
        return autoRefreshDelayInMillis;
    }

    public void setVideoSkipOffset(int videoSkipOffset) {
        this.videoSkipOffset = videoSkipOffset;
    }

    public int getVideoSkipOffset() {
        return videoSkipOffset;
    }

    public void addAdFormat(@Nullable AdFormat adFormat) {
        if (adFormat == null) return;

        if (adFormat == AdFormat.NATIVE) {
            nativeConfiguration = new NativeAdUnitConfiguration();
        }

        adFormats.add(adFormat);
    }

    /**
     * Clears ad formats list and adds only one ad format.
     */
    public void setAdFormat(@Nullable AdFormat adFormat) {
        if (adFormat == null) return;

        if (adFormat == AdFormat.NATIVE) {
            nativeConfiguration = new NativeAdUnitConfiguration();
        }

        adFormats.clear();
        adFormats.add(adFormat);
    }

    /**
     * Clears previous ad formats and adds AdFormats corresponding to AdUnitFormat types.
     * The formats are mapped as interstitial ones.
     */
    public void setAdUnitFormats(@Nullable EnumSet<AdUnitFormat> adUnitFormats) {
        setAdUnitFormats(adUnitFormats, true);
    }

    /**
     * Clears previous ad formats and adds AdFormats corresponding to AdUnitFormat types.
     * <p>
     * A null or empty set is ignored and the current value is kept, so an ad unit never ends up
     * without a format to request.
     *
     * @param adUnitFormats  formats requested by the publisher.
     * @param isInterstitial whether {@link AdUnitFormat#BANNER} maps to {@link AdFormat#INTERSTITIAL}
     *                       (full screen ad units) or to {@link AdFormat#BANNER}.
     */
    public void setAdUnitFormats(@Nullable EnumSet<AdUnitFormat> adUnitFormats, boolean isInterstitial) {
        if (adUnitFormats == null || adUnitFormats.isEmpty()) {
            LogUtil.warning(TAG, "Ad unit formats must contain at least one item. The current value is kept.");
            return;
        }

        adFormats.clear();
        adFormats.addAll(AdFormat.fromSet(adUnitFormats, isInterstitial));
    }

    /**
     * Returns the currently requested formats mapped back to the public {@link AdUnitFormat} values.
     */
    @NonNull
    public EnumSet<AdUnitFormat> getAdUnitFormats() {
        return AdFormat.toSet(adFormats);
    }

    /**
     * Clears previous ad formats and adds AdFormats corresponding to AdUnitFormat types.
     */
    public void setAdFormats(@Nullable EnumSet<AdFormat> formats) {
        if (formats == null) return;

        if (formats.contains(AdFormat.NATIVE)) {
            nativeConfiguration = new NativeAdUnitConfiguration();
        }

        adFormats.clear();
        adFormats.addAll(formats);
    }


    public void setSkipDelay(int seconds) {
        this.skipDelay = seconds;
    }

    public int getSkipDelay() {
        return skipDelay;
    }

    public double getSkipButtonArea() {
        return skipButtonArea;
    }

    public void setSkipButtonArea(double skipButtonArea) {
        this.skipButtonArea = skipButtonArea;
    }

    @NonNull
    public Position getSkipButtonPosition() {
        return skipButtonPosition;
    }

    public void setSkipButtonPosition(@Nullable Position skipButtonPosition) {
        if (skipButtonPosition != null) {
            this.skipButtonPosition = skipButtonPosition;
        }
    }

    @NonNull
    public EnumSet<AdFormat> getAdFormats() {
        return adFormats;
    }

    public boolean isAdType(AdFormat type) {
        return adFormats.contains(type);
    }

    public void setRewarded(boolean rewarded) {
        isRewarded = rewarded;
    }

    public boolean isRewarded() {
        return isRewarded;
    }

    /**
     * Marks the ad unit as a full-screen one (interstitial or rewarded), whatever formats it requests.
     * It is sent as {@code imp.instl}.
     */
    public void setFullScreen(boolean fullScreen) {
        isFullScreen = fullScreen;
    }

    /**
     * @return true for a full-screen ad unit: one marked with {@link #setFullScreen(boolean)}, or one with
     * {@link AdFormat#INTERSTITIAL} among its formats
     */
    public boolean isFullScreen() {
        return isFullScreen || isAdType(AdFormat.INTERSTITIAL);
    }

    /**
     * Says whether the request asks for a display ad ({@code imp.banner}). True by default.
     * <p>
     * A video-only full-screen ad unit sets it to false. It still has {@link AdFormat#INTERSTITIAL} among its
     * formats, because plugin renderers are selected by the formats and {@code includeformat} depends on them.
     */
    public void setDisplayRequested(boolean displayRequested) {
        isDisplayRequested = displayRequested;
    }

    /**
     * @return true if the ad unit has a display format, and {@link #setDisplayRequested(boolean)} didn't turn
     * the display request off
     */
    public boolean isDisplayRequested() {
        return isDisplayRequested && (isAdType(AdFormat.BANNER) || isAdType(AdFormat.INTERSTITIAL));
    }

    /**
     * Keeps the warning about a banner without sizes to one per configuration: every refresh builds a new request.
     */
    public void setMissingBannerSizesLogged(boolean logged) {
        isMissingBannerSizesLogged = logged;
    }

    public boolean isMissingBannerSizesLogged() {
        return isMissingBannerSizesLogged;
    }

    public void setCloseButtonArea(@FloatRange(from = 0, to = 1.0) double closeButtonArea) {
        this.closeButtonArea = closeButtonArea;
    }

    public double getCloseButtonArea() {
        return closeButtonArea;
    }

    public void setInterstitialSize(@Nullable InterstitialSizes.InterstitialSize size) {
        if (size != null) {
            interstitialSize = size.getSize();
        }
    }

    public void setInterstitialSize(@Nullable String size) {
        interstitialSize = size;
    }

    public void setInterstitialSize(
        int width,
        int height
    ) {
        interstitialSize = width + "x" + height;
    }

    @Nullable
    public String getInterstitialSize() {
        return interstitialSize;
    }

    public void setCloseButtonPosition(@Nullable Position closeButtonPosition) {
        if (closeButtonPosition != null) {
            this.closeButtonPosition = closeButtonPosition;
        }
    }

    @NonNull
    public Position getCloseButtonPosition() {
        return closeButtonPosition;
    }

    public void setVideoInitialVolume(float videoInitialVolume) {
        this.videoInitialVolume = videoInitialVolume;
    }

    public float getVideoInitialVolume() {
        return videoInitialVolume;
    }

    public void setPlacementType(@Nullable PlacementType placementType) {
        this.placementType = placementType;
    }

    public int getPlacementTypeValue() {
        return placementType != null
            ? placementType.getValue()
            : PlacementType.UNDEFINED.getValue();
    }

    public boolean isPlacementTypeValid() {
        return getPlacementTypeValue() != PlacementType.UNDEFINED.getValue();
    }

    public void setAdPosition(AdPosition adPosition) {
        if (adPosition == null) return;

        this.adPosition = adPosition;
    }

    @NonNull
    public AdPosition getAdPosition() {
        return adPosition;
    }

    public int getAdPositionValue() {
        return adPosition.getValue();
    }

    public boolean isAdPositionValid() {
        return AdPosition.UNDEFINED.getValue() != getAdPositionValue();
    }

    public int getBroadcastId() {
        return broadcastId;
    }

    public void setMaxVideoDuration(int seconds) {
        this.maxVideoDuration = seconds;
    }

    @Nullable
    public Integer getMaxVideoDuration() {
        return maxVideoDuration;
    }

    @Nullable
    public NativeAdUnitConfiguration getNativeConfiguration() {
        return nativeConfiguration;
    }

    public void setNativeConfiguration(NativeAdUnitConfiguration nativeConfiguration) {
        this.nativeConfiguration = nativeConfiguration;
    }

    public boolean isOriginalAdUnit() {
        return isOriginalAdUnit;
    }

    public void setIsOriginalAdUnit(boolean originalAdUnit) {
        isOriginalAdUnit = originalAdUnit;
    }

    public String getImpressionUrl() {
        return impressionUrl;
    }

    public String getFingerprint() {
        return fingerprint;
    }

    @Nullable
    public String getGpid() {
        return gpid;
    }

    public void setGpid(@Nullable String gpid) {
        this.gpid = gpid;
    }

    @Nullable
    public String getImpOrtbConfig() {
        return impOrtbConfig;
    }

    public void setImpOrtbConfig(@Nullable String impOrtbConfig) {
        this.impOrtbConfig = impOrtbConfig;
    }

    @Nullable
    public String getGlobalOrtbConfig() {
        return globalOrtbConfig;
    }

    public void setGlobalOrtbConfig(@Nullable String globalOrtbConfig) {
        this.globalOrtbConfig = globalOrtbConfig;
    }

    public boolean getHasEndCard() {
        return hasEndCard;
    }

    public void setHasEndCard(boolean hasEndCard) {
        this.hasEndCard = hasEndCard;
    }

    public RewardManager getRewardManager() {
        return rewardManager;
    }

    public void setRewardManager(RewardManager rewardManager) {
        this.rewardManager = rewardManager;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }

        AdUnitConfiguration that = (AdUnitConfiguration) o;

        return configId != null ? configId.equals(that.configId) : that.configId == null;
    }

    @Override
    public int hashCode() {
        return configId != null ? configId.hashCode() : 0;
    }

}
