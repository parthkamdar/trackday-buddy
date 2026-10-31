# Building the app and getting it onto the phone

Written for someone who has not done Android development before. Every command here has
been run on the Ubuntu machine against the Note 10.

[dev-setup.md](dev-setup.md) covers installing the toolchain once. This covers the thing
you do every time.

---

## The two commands

```bash
./gradlew :app:assembleDebug
```

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

That is the whole loop. The rest of this file explains what those are doing and what to
do when one of them complains.

If `./gradlew` says *"JAVA_HOME is not set"*, your shell has not picked up the setting.
Open a new terminal, or run `source ~/.bashrc`.

---

## The words you need

**APK** — the app, as one file. Like a `.exe` on Windows. Building produces one; `adb`
copies it to the phone and the phone installs it.

**adb** — *Android Debug Bridge*. The command-line tool that talks to a phone over USB
(or Wi-Fi). Installing apps, copying files off, reading crash logs — all adb.

**Gradle** — the build tool. `./gradlew` is a small script in this repo that downloads
the right version of Gradle and runs it, so everyone builds identically. The `w` is for
"wrapper". Always use `./gradlew`, never a Gradle you installed yourself.

**debug vs release** — a *debug* build is signed with a throwaway key, is not optimised,
and can be installed over USB. A *release* build is what goes to the Play Store. This
project only builds debug, and that is correct for now.

**`:app`** — the Android part of this repo. The other three parts (`:core`, `:format`,
`:replay`) are plain Java and do not need a phone or an Android SDK at all.

---

## One-time phone setup

You have done this already on the Note 10, but if you switch to the Pixel:

1. **Settings → About phone → Software information** → tap **Build number** seven times.
   It will say "You are now a developer".
2. **Settings → Developer options → USB debugging** → on.
3. Plug the phone in. A dialog appears on the phone asking to allow USB debugging from
   this computer — tick *Always allow* and accept.

Check it worked:

```bash
adb devices -l
```

You want a line ending in `device`. If it says `unauthorized`, the dialog on the phone
has not been accepted. If nothing is listed, see **When it goes wrong** below.

---

## Building

```bash
./gradlew :app:assembleDebug
```

First run after a `git pull` takes a minute or two. After that it is seconds, because
Gradle only rebuilds what changed.

**On a machine that has never built this before**, put a public Mapbox token in
`.mapbox-token` at the repository root first. It is gitignored, so it does not travel
with the repo. Without it everything still builds and runs — the map draws from
geometry and says why — but there is no satellite backdrop and *Download track maps*
reports "this build has no Mapbox token". The build prints a line at configuration time
when the token is missing, so you will not find out at the circuit.

**Where the APK lands:**

```
app/build/outputs/apk/debug/app-debug.apk
```

Everything under any `build/` directory is generated and gitignored — it is safe to
delete at any time, and `./gradlew clean` does exactly that.

To build *and* run the checks that catch real bugs:

```bash
./gradlew :app:assembleDebug :app:lintDebug
```

Lint is worth the extra seconds. It has already caught a crash that would only have
appeared on the Note 10 and on no other phone — a method that does not exist below
Android 13, called on a phone that stops at Android 12.

---

## Installing

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

`-r` means *replace* — install over the existing copy and keep its data. Without it,
installing over an existing app fails.

You want `Success`. The app does not open by itself; find **trackday-buddy** in the app
drawer, or:

```bash
adb shell monkey -p com.trackdaybuddy.app -c android.intent.category.LAUNCHER 1
```

### Did the new build actually install?

This used to be unanswerable, which is why it is worth its own section. Every build
carried the same version string, so the phone could not tell you whether it had
yesterday's APK or today's.

Now each build is stamped with the git commit it came from. **The app shows it in small
grey text under the title**, and you can also ask the phone:

```bash
adb shell dumpsys package com.trackdaybuddy.app | grep versionName
```

```
versionName=0.1.0-phase0+4236cb2-dirty
```

Compare it with what you are building from:

```bash
git describe --always --dirty --abbrev=7
```

If they match, the phone has this source. `-dirty` means there were uncommitted changes
when it was built, which is normal while developing.

### Uninstalling

```bash
adb uninstall com.trackdaybuddy.app
```

This deletes the app **and every session recorded with it**. Pull anything you want
first.

---

## Getting sessions off the phone

List what is there:

```bash
adb shell ls -la /sdcard/Android/data/com.trackdaybuddy.app/files/sessions
```

Pull one:

```bash
adb pull /sdcard/Android/data/com.trackdaybuddy.app/files/sessions/20261029-215558.tdblog tests/fixtures/sessions/
```

Pull everything at once:

```bash
adb pull /sdcard/Android/data/com.trackdaybuddy.app/files/sessions/ ./pulled/
```

Then read it:

```bash
./tdb inspect tests/fixtures/sessions/20261029-215558.tdblog
```

**Zero-byte files are normal in the old sessions** and are the wreckage of the
`SecurityException` crash from 2026-10-28. A new session should never be zero bytes.

Delete the old ones off the phone when storage gets tight:

```bash
adb shell rm /sdcard/Android/data/com.trackdaybuddy.app/files/sessions/20261028-134747.tdblog
```

---

## Watching what the app is doing

When something fails on the phone and the screen does not say why, the phone's log will.

```bash
adb logcat -s CaptureService:V
```

That shows only this app's capture service. Leave it running in one terminal while you
use the app in the other hand. `Ctrl-C` stops it.

To catch a crash, including ones from Android itself rather than our code:

```bash
adb logcat -b crash -d
```

`-d` means *dump what is there and exit*, rather than following. **Two of the worst bugs
this project has had were found this way and by nothing else** — no test here would have
caught either.

To start from a clean slate:

```bash
adb logcat -c
```

---

## Without a cable

Useful when the phone is in a riding suit and the laptop is in the pits. The Note 10 is
on Android 12, which supports this.

On the phone: **Developer options → Wireless debugging → on → Pair device with pairing
code**. It shows an IP, a port and a six-digit code.

```bash
adb pair 192.168.1.50:37123
```

It asks for the code. Then connect — note this is the **other** port, the one on the
Wireless debugging screen itself, not the pairing one:

```bash
adb connect 192.168.1.50:5555
```

From then on every command above works the same. Pairing is once per network; connecting
is once per session.

```bash
adb disconnect
```

---

## The whole loop, as one block

After changing code:

```bash
./gradlew :app:assembleDebug :app:lintDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk && adb shell dumpsys package com.trackdaybuddy.app | grep versionName
```

Builds, checks, installs, and prints which commit is now on the phone. If any step
fails, the rest do not run.

---

## When it goes wrong

| What you see | What it means |
|---|---|
| `JAVA_HOME is not set` | New terminal, or `source ~/.bashrc`. `./tdb` never needs this; `./gradlew` does. |
| `adb: command not found` | `sudo apt install adb`, or use `~/Android/Sdk/platform-tools/adb`. |
| `adb devices` lists nothing | Bad cable — many charge-only cables carry no data. Try another, and another port. |
| `unauthorized` | The *Allow USB debugging* dialog on the phone has not been accepted. Unplug, replug, look at the phone. |
| `offline` | `adb kill-server && adb devices` to restart it. |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | A build signed with a different key is installed. `adb uninstall com.trackdaybuddy.app` first — this deletes recorded sessions, so pull them. |
| `INSTALL_FAILED_INSUFFICIENT_STORAGE` | Phone is full. Session logs are tens of megabytes; clear the old ones. |
| `:app` missing from the build entirely | No Android SDK found. Check `local.properties` has `sdk.dir=`. See [dev-setup.md](dev-setup.md). |
| Build succeeds, phone behaves the same | You probably did not install. Check `versionName` against `git describe`. |
| App installs but crashes on open | `adb logcat -b crash -d`. |
| `Permission denied` on the sessions directory | You pulled from the wrong path. It is `/sdcard/Android/data/...`, not `/data/data/...` — the second needs root. |

---

## What you never need

- **Android Studio.** It is a convenient way to install the SDK and nothing more. Every
  command here works without it.
- **The Play Store, a developer account, or signing keys.** Those are for publishing. A
  debug APK installs over USB with none of them.
- **Root.** Nothing here requires it.
- **To understand Gradle.** `./gradlew :app:assembleDebug` is the only invocation you
  need for the app, plus `./gradlew check` for the desktop parts.
