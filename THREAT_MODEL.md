# Threat Model

Prebid Mobile Android is a header bidding SDK, a library inside a publisher's Android app. It asks a Prebid Server for bids and passes the result to the publisher's ad server SDK (Google Ad Manager, AdMob, AppLovin MAX). It can also render the winning ad itself: HTML and MRAID ads in a WebView, VAST video, and native ads. It runs in the app's process, with the app's permissions.

## Scope

- `PrebidMobile/PrebidMobile-core/`: the SDK. Most of the code that handles untrusted data is in the package `org.prebid.mobile.rendering`:
  - `bidding/data/`, `models/`: bid responses and the ads built from them.
  - `parser/`, `video/`, `loading/`: VAST documents, wrapper chains, video downloads and playback.
  - `views/webview/`, `mraid/`: WebView setup, the MRAID bridge, and what each MRAID call does.
  - `utils/url/`, `utils/helpers/ExternalViewerUtils.java`, `views/browser/`: click URLs, deep links and the in-app browser.
  - `networking/`, `sdk/JSLibraryManager.java`, `sdk/scripts/`: requests, redirects, trackers, and how the scripts below are loaded.
- `PrebidNativeAd.java` and `addendum/AdViewUtils.java` in the package `org.prebid.mobile`: native ads, and the helpers that look for a Prebid ad inside the ad server's own web views.
- `PrebidMobile/PrebidMobile-gamEventHandlers/`, `PrebidMobile/PrebidMobile-nextGenEventHandlers/`, `PrebidMobile/PrebidMobile-admobAdapters/`, `PrebidMobile/PrebidMobile-maxAdapters/`: the connection to the ad server SDKs.
- `scripts/js/`: `mraid.js` and the Open Measurement service script. The SDK downloads `mraid.js`. Depending on the SDK version, it downloads the Open Measurement script from here or ships with its own copy. Both scripts run with the ads, so they are production code.
- Gradle files, `scripts/`, `.github/`: build and release integrity.

`Example/`, `tools/` and tests are not in scope. The ad server SDKs, the Open Measurement SDK, Android System WebView and Prebid Server are separate systems. How this repository handles their data is in scope.

## Assets

- The app's process, private files and components.
- User privacy: location, advertising ID, shared ID and other user IDs, and the consent signals that govern them.
- The user's control over the device: which apps and pages open, and what is added to the photos and the calendar.
- Isolation between ads, and between an ad and the ad server's web views.
- The app's stability.
- Build and release artifacts, including the scripts in `scripts/js/`.

## Trust Boundaries

**The app is trusted.** This covers everything it passes to the SDK: configuration, targeting, the Prebid Server address, user ID providers and plugin renderers. The consent values that the app's consent platform stores are trusted too.

**The ad server SDKs and the scripts in `scripts/js/` are trusted**, including any copy that ships with the SDK.

**Everything that comes from a bidder or advertiser is untrusted.** The Prebid Server that the publisher chose is honest, but it relays bidder content, so its response is untrusted as well:

- bid responses: `adm` markup, `ext` fields, native ad JSON, tracking and click URLs;
- VAST documents, including the ones fetched through wrappers, and the media files they name;
- the HTML and JavaScript of an ad, which can call the MRAID bridge (`BaseJSInterface`, exposed as `jsBridge`);
- responses and redirects from tracker, click and landing page URLs.

HTTPS protects the channel, not the content.

**An ad may do what ads do.** It may run its own JavaScript in its WebView, load remote content, fire trackers, use MRAID, and take a user who taps it to a web page, a store or another app.

## Security Properties

These are the properties the SDK is meant to hold. A way to break one is a finding.

- **An ad stays in its WebView.** Its JavaScript reaches the app only through the MRAID bridge. It can't run code in the app's process or reach other objects of the app.
- **An ad can't touch the app's files.** It can't read or change them, and it can't choose where the SDK writes what it downloads.
- **An ad can't reach the app's private components.** A click URL or deep link, `deeplink+` included, can't start a component that the app keeps private, or pass data to one.
- **Consent and app settings hold.** An MRAID ad gets some data by design: the app's package name, the advertising ID and the limit-ad-tracking flag in `MRAID_ENV`, and the location from `mraid.getLocation()`. It gets the advertising ID and the location only when the app's settings and the consent signals allow it. The same goes for what the SDK sends in bid requests.
- **The user decides.** An ad can't leave the app or open a page without a tap, and it can't save a picture or add a calendar event without the user's confirmation.
- **Ads stay separate.** An ad can't read or control another ad or the ad server's web views.
- **Bad input fails the ad, not the app.** Malformed or hostile input doesn't crash or hang the app, and doesn't use up its memory or storage.

## Severity Guidance

- **Critical:** running code in the app's process from an ad; reading or changing the app's private files from an ad; changing the SDK's release artifacts or the scripts in `scripts/js/` without a maintainer.
- **High:** starting the app's private components or controlling the data they get; getting data about the user that consent or the app's settings withhold; script access from one ad to another ad or to the ad server's web views.
- **Medium:** opening apps or pages, or writing to the photos or the calendar, without an action of the user; an ad that reliably crashes the app, or crashes it again at each start.
- **Low:** a crash or hang that needs unusual conditions; heavy use of memory, storage or network by one ad.

## Out of Scope

- Anything that needs a hostile app, hostile publisher configuration, a rooted device or another app with special privileges.
- What an ad does inside its own WebView: its scripts, its network requests, and misleading content.
- False impressions, clicks or viewability that an ad reports about itself. This covers ads that cheat, not bugs in how the SDK measures. A missing, early or repeated impression, or wrong viewability, is a product bug: it isn't a security finding by itself, so please report it as a normal public issue.
- Cleartext `http` requests that the app's network security configuration allows.
- Public identifiers in requests, such as account, configuration and ad unit IDs.
- Bugs in the ad server SDKs, the Open Measurement SDK, Android System WebView, Prebid Server and third-party dependencies, unless this repository causes them or fails to contain them.
