# Android core SDK release measurements

The [workflow](../../.github/workflows/release-metrics.yml) runs when a stable
GitHub release is published. It checks the SDK version against the release tag
and appends a table to the current release body. A rerun replaces only the
section between the two measurement markers. If measurement fails, the release
remains published and the notes stay unchanged. Maven deployment is independent.

Pull requests changing the benchmark, its workflow or Gradle settings run a
preview. Manual workflow runs also show the table in the Actions job summary.
Only the publish job on a release event can edit a release.

## What the figures mean

- **Added APK size** is the difference in bytes between two signed Release APKs
  of the same minimal instrumentation app. Both use R8 optimization, resource
  shrinking and the same local debug signing key. Only the core flavor depends
  on the local PrebidMobile-core module, including OM SDK and other transitive
  dependencies. Adapters are excluded. Apps using more SDK features or sharing
  existing dependencies may see a different increase. The result measures APK
  file size, which differs from Play Store download size or installed storage.
- **Startup cost** is the median main-thread time across successful runs. The
  probe uses a monotonic clock from first SDK access through the return of
  `PrebidMobile.initializeSdk`. It disables the Prebid Server status check and
  makes no ad request. This measures synchronous work and excludes process
  startup, waiting for background tasks and time to first ad.
- **Startup stability** counts the processes that report `SUCCEEDED`, confirm
  `isSdkInitialized()` and reach the main queue again one second after the
  callback. This is a smoke test. It does not measure production crash rates.

CI uses an API 33 x86_64 emulator with Google APIs. A successful baseline launch
checks emulator readiness. The script installs the core APK, clears its data
once and starts 20 fresh processes with no retries. The first launch counts,
and disk caches can persist. A failed callback or crash counts against the
total and contributes no timing. A failed baseline, adb error or timeout, SDK
version mismatch, nonpositive size difference or no successful launch prevents
publication of the report. Compare timings on similar hosts and emulator images.
Measure on physical devices for your own app's startup budget.

## Reproduce locally

Use the repository's Android build environment with JDK 17 and `adb` on PATH.
Start a disposable emulator. If several emulators are running, set
`ANDROID_SERIAL` to the intended one. The script installs, clears and removes
only the `org.prebid.metrics` probe package.

From the repository root run

```sh
./gradlew -PreleaseMetrics :releaseMetrics:assembleRelease
python3 scripts/release-metrics/measure.py
```

Pass an optional release tag as the first argument to check the SDK version.
The script prints the Markdown report to stdout and individual results to stderr.
The Gradle module is included only with `-PreleaseMetrics`.

Run the reporting tests without an emulator with
`python3 -B -m unittest discover -s scripts/release-metrics`.
