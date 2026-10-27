# Dev setup

Two machines, Ubuntu and macOS, which must build identically. The rule from
[12-working-agreement.md](12-working-agreement.md): if CI passes, the machines agree.

---

## What you need

| | Version | Why pinned |
|---|---|---|
| JDK | **17** (Temurin) | Gradle toolchain target for every module |
| Gradle | 9.8.2, **via the wrapper** | nobody installs Gradle; `./gradlew` fetches it |
| Android SDK | platform 36, build-tools 36.0.0 | only needed to build `:app` |
| Git LFS | any | fixture sessions under `tests/fixtures/` |

Everything else comes from [`gradle/libs.versions.toml`](../gradle/libs.versions.toml),
which is the single source of truth for dependency versions.

## JVM modules — no Android SDK needed

```bash
./gradlew check
```

This builds and tests `:core`, `:format` and `:replay`, and runs the Android-free check.
It works on a machine with nothing but a JDK, which is deliberate: phases 1–5 are
desktop work and the phone is only needed to capture fixtures.

If you have no JDK:

```bash
curl -s "https://get.sdkman.io" | bash && sdk install java 17.0.21-tem
```

Or download Temurin 17 from [adoptium.net](https://adoptium.net) and point `JAVA_HOME` at
it. Any JDK 17 works — the Gradle toolchain pins the language level, not the vendor.

## Android SDK — needed only for `:app`

`:app` is **skipped automatically** when no SDK is present; `settings.gradle.kts` checks
`ANDROID_HOME`, `ANDROID_SDK_ROOT` and `local.properties` and logs a line saying so.

Easiest path: install Android Studio, which bundles the SDK, then create
`local.properties`:

```
sdk.dir=/home/you/Android/Sdk
```

That file is gitignored and is the only machine-specific file in the repo.

Command-line path, if you prefer no IDE:

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
mkdir -p "$ANDROID_HOME/cmdline-tools"
# download commandlinetools-<os>-<build>_latest.zip from
# https://developer.android.com/studio#command-line-tools-only
# unzip so that the tools land in $ANDROID_HOME/cmdline-tools/latest/
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --licenses
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" \
  "platform-tools" "platforms;android-36" "build-tools;36.0.0"
```

You have to read and accept the Android SDK licence terms yourself — that is a consent
step, not something to automate away.

Then:

```bash
./gradlew :app:assembleDebug
```

## Git LFS

```bash
git lfs install && git lfs pull
```

Part of the start-of-session ritual. Forgetting it produces confusing test failures,
because fixtures come down as pointer files rather than session logs.

---

## The replay harness

```bash
./gradlew :replay:installDist
./replay/build/install/tdb/bin/tdb help
```

Inspect a real session pulled off the phone:

```bash
adb shell ls /sdcard/Android/data/com.trackdaybuddy.app/files/sessions
adb pull /sdcard/Android/data/com.trackdaybuddy.app/files/sessions/<name>.tdblog
./replay/build/install/tdb/bin/tdb inspect <name>.tdblog
```

`inspect` exits non-zero when the session is not clean — truncated, dropped samples, or
out-of-order timestamps — so it can gate a script.

Generate a synthetic session when you need to exercise the plumbing without a bike:

```bash
./replay/build/install/tdb/bin/tdb synth out.tdblog --laps 6
./replay/build/install/tdb/bin/tdb synth bad.tdblog --laps 3 --gnss-gap --drop-samples --truncate
```

Synthetic data is for plumbing tests only. It is a constant-speed circle with noise, not
a vehicle model, and **no accuracy claim may ever rest on it**.

## Capturing a real session

1. Build and install `:app` on the phone.
2. Run the **capability probe** first — 30 seconds outdoors with a clear sky view. It
   writes `device-profile.json`, and capture refuses to start without one, because a
   session we cannot interpret later is not worth recording.
3. Mount the phone **rigidly**. Orientation does not matter (mounting rotation is solved
   downstream); rigidity does.
4. Start capture, ride, stop.
5. Pull the log and `tdb inspect` it.

## Common problems

**`:app` is missing from the build.** No Android SDK found. Check the lifecycle line
Gradle prints at configuration time, and set `sdk.dir` in `local.properties`.

**Gradle wrapper fails to validate the distribution URL.** Known: the URL 307-redirects
to GitHub and Gradle's pre-flight check does not follow it. `validateDistributionUrl` is
off in `gradle-wrapper.properties`; the pinned `distributionSha256Sum` is the real
integrity guarantee.

**`checkNoAndroid` fails.** Something in `:core`, `:format` or `:replay` imported
`android.*`. That is the one structural rule in the repo — move the code to `:app`
rather than relaxing the check.
