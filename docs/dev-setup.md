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

`./gradlew` needs a JDK on `PATH` or in `JAVA_HOME`; `./tdb` does not. If `./gradlew`
reports *"JAVA_HOME is not set"*, point your shell at whichever JDK 17 you have, e.g.:

```bash
echo 'export JAVA_HOME="$HOME/.local/opt/jdk-17.0.21+9"' >> ~/.bashrc
echo 'export PATH="$JAVA_HOME/bin:$PATH"' >> ~/.bashrc
```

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
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --install \
  "platform-tools" "platforms;android-36" "build-tools;36.0.0"
```

Installing implies accepting the [Android SDK terms](https://developer.android.com/studio/terms).
The separate `sdkmanager --licenses` step is gone — the current tool reports that the
option "is no longer needed" and prompts during install instead.

Then point the build at it:

```bash
echo "sdk.dir=$ANDROID_HOME" > local.properties
```

Then:

```bash
./gradlew :app:assembleDebug
```

## Git LFS

```bash
git lfs install && git lfs pull
```

Part of the start-of-session ritual. Forgetting it produces confusing test failures,
because fixtures come down as pointer files rather than session logs. The fixture tests
detect that case and skip with an explanatory message rather than failing obscurely, but
a skipped accuracy test is still a test that is not protecting anything.

**`git-lfs` is a separate binary from `git` and is not installed by default.** On this
Ubuntu machine it was installed without sudo, the same way as the JDK — download the
release tarball, check it against the project's signed `sha256sums.asc`, and drop the
binary into `~/.local/bin`, which is already on `PATH`:

```bash
curl -sSL -O https://github.com/git-lfs/git-lfs/releases/download/v3.7.0/git-lfs-linux-amd64-v3.7.0.tar.gz
tar -xzf git-lfs-linux-amd64-v3.7.0.tar.gz
install -m 755 git-lfs-3.7.0/git-lfs ~/.local/bin/git-lfs
git lfs install
```

On macOS, `brew install git-lfs`. Either way, run `git lfs install` inside the clone
afterwards — without it, `.gitattributes` promises LFS storage that nothing is there to
provide, and large sessions get committed into git history as plain blobs.

---

## The replay harness

```bash
./tdb help
```

Inspect a real session pulled off the phone:

```bash
adb shell ls /sdcard/Android/data/com.trackdaybuddy.app/files/sessions
adb pull /sdcard/Android/data/com.trackdaybuddy.app/files/sessions/<name>.tdblog
./tdb inspect <name>.tdblog
```

Build and lint the app:

```bash
./gradlew :app:assembleDebug :app:lintDebug
```

Lint has `abortOnError`, deliberately: it is the only thing in the build that checks API
levels against `minSdk`, and it has already caught a crash that would only have appeared
on the Note 10.

`inspect` exits non-zero when the session is not clean — truncated, dropped samples, or
out-of-order timestamps — so it can gate a script.

When a number in `inspect` looks wrong, dump the channel behind it and check by hand.
Both dumps are raw: no smoothing, no filtering, no unit conversion.

```bash
./tdb fixes <name>.tdblog > fixes.csv          # one row per GNSS fix
./tdb imu   <name>.tdblog --every 10 > imu.csv # every 10th accel and gyro sample
```

To *look* at a session rather than read it, draw it:

```bash
./tdb map <name>.tdblog --track tracks/aruani-grid.tdbtrack --out map.svg
```

The trajectory is coloured by speed, relative to that session, and every GNSS fix is
drawn as a dot so the 1 Hz sampling is visible rather than hidden behind interpolation.
A track file's timing lines are laid over it — red for the start/finish, amber for
sectors and unclassified lines, dashed when the file carried no bearing. This is how you
check that a start/finish line is where you think it is, which is not a question any
table of numbers can answer.

To put a satellite image behind the map, add `--satellite`:

```bash
./tdb map <name>.tdblog --track tracks/aruani-grid.tdbtrack --satellite --out maps/aruani.svg
```

That needs a Mapbox access token. **Never pass it as an argument** — arguments are
visible to every process on the machine and are saved into shell history. Use one of:

```bash
export MAPBOX_TOKEN='pk....'
```

or write it to `.mapbox-token` in the repository root, which is gitignored. A public
`pk....` token from mapbox.com is what you want; a secret `sk....` token has no business
being here.

Without a token the map still draws, from geometry, and says why. That is deliberate —
the backdrop is a presentation layer and nothing may depend on it
([ADR 0006](decisions/0006-satellite-backdrop-with-an-offline-data-layer.md)). The
rendered SVG embeds the image bytes rather than the request URL, so a map you send to
someone does not carry your token.

Time the laps in a session against a track's start/finish line:

```bash
./tdb laps <name>.tdblog --track tracks/aruani-grid.tdbtrack
```

It prints the ingest report first — usable fixes, where the session frame was anchored,
anything rejected, any dropout — because a lap list over bad input looks exactly like a
lap list over good input. It exits non-zero when no laps were found, so it can gate a
script.

To look at a rendered map without opening a browser — useful for checking alignment:

```bash
chromium --headless --disable-gpu --screenshot="$PWD/maps/road-sat.png" \
  --window-size=1000,700 "file://$PWD/maps/road-sat.svg"
```

Write the PNG inside the project. A snap-packaged Chromium cannot write to `/tmp`.

`imu` emits a magnitude column, which is the cheapest standing sanity check available:
over a settled stretch the accelerometer magnitude must sit on local gravity (9.78 m/s²
in Bangalore). If it does not, the units or the write path are wrong, and no filter
downstream will tell you so.

Generate a synthetic session when you need to exercise the plumbing without a bike:

```bash
./tdb synth out.tdblog --laps 6
./tdb synth bad.tdblog --laps 3 --gnss-gap --drop-samples --truncate
```

Synthetic data is for plumbing tests only. It is a constant-speed circle with noise, not
a vehicle model, and **no accuracy claim may ever rest on it**.

## Capturing a real session

1. Build and install `:app` on the phone — step by step in
   [15-android-build-and-install.md](15-android-build-and-install.md).
2. Run the **capability probe** first — 30 seconds outdoors with a clear sky view. It
   writes `device-profile.json`, and capture refuses to start without one, because a
   session we cannot interpret later is not worth recording.
3. **Inside breast pocket of the riding suit**, and say so in the mount field. The phone
   is never clamped to the bike ([ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md));
   a session that does not record how it was carried cannot be compared with any other.
4. Start capture, ride, stop.
5. Pull the log and `tdb inspect` it.

For testing without going to a circuit, see
[14-road-testing.md](14-road-testing.md).

## Common problems

**`:app` is missing from the build.** No Android SDK found. Check the lifecycle line
Gradle prints at configuration time, and set `sdk.dir` in `local.properties`.

**Gradle wrapper fails to validate the distribution URL.** Known: the URL 307-redirects
to GitHub and Gradle's pre-flight check does not follow it. `validateDistributionUrl` is
off in `gradle-wrapper.properties`; the pinned `distributionSha256Sum` is the real
integrity guarantee.

**`Error resolving plugin [id: 'org.jetbrains.kotlin.android']`** — "already on the
classpath with an unknown version". Every plugin must be declared once in the root
`build.gradle.kts` with `apply false`; a versioned request in a subproject fails once
another subproject has put the same artifact on the build classpath.

**`The 'org.jetbrains.kotlin.android' plugin is no longer required since AGP 9.0`.**
AGP 9 compiles Kotlin itself. `:app` applies only `com.android.application`, and there
is no `kotlin { }` block in it. See [kotl.in/gradle/agp-built-in-kotlin](https://kotl.in/gradle/agp-built-in-kotlin).

**`./replay/build/install/tdb/bin/tdb: No such file or directory`.** The CLI was built
into `replay/build/`, which a clean removes. Use `./tdb`, which rebuilds when needed.

**`checkNoAndroid` fails.** Something in `:core`, `:format` or `:replay` imported
`android.*`. That is the one structural rule in the repo — move the code to `:app`
rather than relaxing the check.
