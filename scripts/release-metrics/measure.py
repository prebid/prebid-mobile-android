"""Compare the two R8 Release probes on a disposable Android emulator."""

import os
import re
import statistics
import subprocess
import sys
import time
from pathlib import Path

PACKAGE = "org.prebid.metrics"
LAUNCHES = 60
# The probe asks for a main-thread turn in 1 second. If the turn comes later than this many
# seconds, the main thread was blocked. Android reports an app as not responding after the
# same time. A lower limit also counts the delays of a busy emulator.
RESPONSE_LIMIT = 5
SETTLE_TIMEOUT = 300
APKS = Path(__file__).parent / "build/outputs/apk"


def adb(*args):
    serial = os.environ.get("ANDROID_SERIAL")
    target = ["-s", serial] if serial else ["-e"]
    # Propagate adb errors and timeouts. Neither establishes an SDK failure.
    return subprocess.check_output(["adb", *target, *args], text=True, timeout=180).strip()


def settle():
    """Wait for the work that a boot or an installation leaves in the background."""
    adb("shell", "am", "wait-for-broadcast-idle")
    cores = int(adb("shell", "nproc"))
    deadline = time.monotonic() + SETTLE_TIMEOUT
    while True:
        load = float(adb("shell", "cat", "/proc/loadavg").split()[0])
        if load < cores or time.monotonic() > deadline:
            print(f"Load average before the launches: {load} on {cores} cores", file=sys.stderr)
            return
        time.sleep(5)


def launch(expected_version):
    adb("shell", "am", "force-stop", PACKAGE)
    output = adb("shell", "am", "instrument", "-w", "-r", PACKAGE + "/.StartupProbe")
    match = re.search(r"^INSTRUMENTATION_RESULT: probe=(\S+) ([1-9][0-9]*) ([0-9]+)$", output, re.MULTILINE)
    if not match or "INSTRUMENTATION_CODE: -1" not in output.splitlines():
        print(output, file=sys.stderr)
        return None
    if expected_version and match[1] != expected_version:
        raise ValueError(f"Measured {match[1]}, expected {expected_version}")
    if int(match[3]) > RESPONSE_LIMIT * 1000:
        print(f"The main thread responded after {match[3]} ms", file=sys.stderr)
        return None
    return int(match[2]) / 1_000_000


def report(added_bytes, attempts, api, abi):
    samples = [value for value in attempts if value is not None]
    if added_bytes <= 0 or not samples:
        raise ValueError("Expected a positive APK size difference and at least one successful launch")
    low, median, high = statistics.quantiles(samples, n=4, method="inclusive") if len(samples) > 1 else samples * 3
    return f"""## Android core SDK measurements

| Metric | Result |
| --- | --- |
| Added Release APK size (R8, every ad format, including OM SDK) | {added_bytes / 1024:.2f} KiB ({added_bytes:,} bytes) |
| Synchronous SDK startup (median of successful launches) | {median:.1f} ms (middle half: {low:.1f} to {high:.1f} ms) |
| Startup stability (initialized, main thread responsive within {RESPONSE_LIMIT} seconds) | {len(samples)}/{len(attempts)} launches |

Size compares the same app with and without the core SDK and its dependencies, with code for every ad format. Adapters are excluded.
Each launch used a fresh process on an Android API {api} emulator ({abi}).
Timing covers first SDK access through the return of `initializeSdk` with the server status check disabled.
The startup check also requires a successful initialization callback. It does not measure production crash rates."""


def main(version):
    if adb("shell", "getprop", "ro.kernel.qemu") != "1":
        raise RuntimeError("Select a disposable emulator with ANDROID_SERIAL")
    api = adb("shell", "getprop", "ro.build.version.sdk")
    abi = adb("shell", "getprop", "ro.product.cpu.abi")
    baseline = APKS / "baseline/release/releaseMetrics-baseline-release.apk"
    core = APKS / "core/release/releaseMetrics-core-release.apk"
    added_bytes = core.stat().st_size - baseline.stat().st_size

    adb("install", "-r", str(baseline))
    try:
        if launch("baseline") is None:
            raise RuntimeError("Baseline failed to launch")
        adb("install", "-r", str(core))
        adb("shell", "pm", "clear", PACKAGE)
        settle()
        attempts = []
        for number in range(1, LAUNCHES + 1):
            duration = launch(version)
            outcome = f"{duration:.3f} ms" if duration is not None else "failed"
            print(f"Launch {number}/{LAUNCHES}: {outcome}", file=sys.stderr)
            attempts.append(duration)
    finally:
        adb("uninstall", PACKAGE)
    print(report(added_bytes, attempts, api, abi))


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else None)
