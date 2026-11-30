# Evidence — add-track-feedback

## Scope and environment

Phone-only implementation. No car actions, Gearslip changes, SDK source changes, metadata/version changes, release builds, tags, or pushes.

Debug/test gates use Java 21 at `/home/gav/.local/opt/temurin21`, Android SDK at `/home/gav/android-sdk`, and the read-only companion checkout selected by `-Pkelp.sdkPath=/home/gav/Projects/light-sdk-audio-library`.

Companion checkout inspection:

```text
## feat/audio-library
d2076ee72d91cae827e8d49cb264342e700ea750
origin	https://github.com/gavdevs/light-sdk.git (fetch)
origin	https://github.com/gavdevs/light-sdk.git (push)
```

No language servers are configured. The OpenSpec CLI is not installed:

```text
bash: line 1: openspec: command not found
No language servers configured for this project
```

The supplied proposal, design, tasks and scenarios were read directly. The existing SDK has no heart/thumb icons; the phone uses its outline/filled star for Like and mute/deny for Dislike, with visible text labels and no custom glyphs or color.

## Automated gates

Executed after the final Kotlin/test edit with:

```bash
export JAVA_HOME=/home/gav/.local/opt/temurin21
export ANDROID_HOME=/home/gav/android-sdk
export PATH=$JAVA_HOME/bin:$PATH
./gradlew -Pkelp.sdkPath=/home/gav/Projects/light-sdk-audio-library \
  :protocol:test :server:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
```

Verbatim output excerpts from the final invocation:

```text
> Task :protocol:test UP-TO-DATE
> Task :server:testDebugUnitTest UP-TO-DATE
> Task :app:testDebugUnitTest
> Task :app:assembleDebug

BUILD SUCCESSFUL in 20s
143 actionable tasks: 15 executed, 128 up-to-date
```

JUnit XML totals from that verified build:

```text
protocol tests=14 failures=0 errors=0 skipped=0
server tests=62 failures=0 errors=0 skipped=0
app tests=27 failures=0 errors=0 skipped=0
```

The final invocation reused protocol/server results already passing on unchanged inputs. Earlier attempts caught a fake counting successful writes instead of attempts, and a generic UI error obscuring unknown-state failure text; both were fixed before the successful final gate. No tests were removed or narrowed.

Coverage includes the four HTTP verbs/routes/bodies through generated Retrofit proxies and an in-process interceptor (no network); all specified error categories and retry count; nullable serialization; cache independence, rollback/cancellation, sign-out and stale saved-page races; id-matched filtered lookup; pending/unknown/permission/limit UI states; no duplicate Next; and saved-song/Home refresh after a successful like arriving after a track transition.

Build warnings: the companion checkout lacks its emulator platform keystore and has an Android release-publication configuration warning. Neither failed the requested gates; neither was changed.

## Device inspection

Read-only ADB inspection of `emulator-5584`:

```text
1
34
sdk_phone64_x86_64-userdebug 14 UE1A.230829.036.A1 11228894 test-keys
package:/system/priv-app/LightOSEmulator/LightOSEmulator.apk
package:com.thelightphone.sdk.emulator uid:1000
Physical size: 1080x1240
Physical density: 420
```

The SDK's documented `scripts/light-emulator-doctor.sh` is absent in this checkout. No system partition or emulator provisioning changes were made.

The debug APK `app/build/outputs/apk/debug/app-debug.apk` was installed on that explicit serial and its resolved launcher activity started:

```text
Performing Incremental Install
Success
Install command complete in 127 ms
com.loosewire.kelp/com.thelightphone.sdk.LightActivity
Starting: Intent { cmp=com.loosewire.kelp/com.thelightphone.sdk.LightActivity }
UI hierchary dumped to: /sdcard/kelp-feedback-window.xml
```

Screenshot inspection (`/tmp/kelp-feedback-home.png`, 1080×1240) showed: “Add your TIDAL client ID to local.properties, then rebuild Kelp.” This is launch proof only: the authentication/configuration gate prevents reaching the changed player and Settings surfaces without credentials. No feedback-control visual verification or live feedback success is claimed. No app state was injected to bypass that gate.

## Not verified

- Tasks 1.1–1.2: owner-account token/scope probe and developer-portal grants. No TIDAL credentials exist here; no TIDAL requests were attempted. Feedback uses the existing developer-app credential provider without claiming live endpoint acceptance.
- Tasks 5.2–5.3: real-account like/unlike/dislike/undo, real block-limit response, and My Collection/recommendation truth checks.
- Retail LP3 layout and playback lifecycle/power behavior.
- Release/minification/signing and publication: explicitly excluded from this task.

The unrelated car and future-release tasks remain unchecked.


## Reviewer addendum (2026-11-29)

- Independent gate run (not the implementer's): `./gradlew -Pkelp.sdkPath=… :protocol:test
  :server:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug --rerun-tasks` → BUILD SUCCESSFUL,
  143 tasks executed. Test reports: protocol 14, server 62, app 27 — **103 tests, 0 failures**.
- Icon decision reviewed and corrected: the SDK set has no heart or thumb glyph. Like keeps
  `STAR`/`STAR_OUTLINE`; dislike now uses `DENY` in both states instead of `MUTE` (mute means silence, not
  "block this"), with state carried by the label and by ink weight — a decided state gets full ink, undecided
  0.7, unknown 0.6, matching LightOS's selected/inactive convention.
- The size of the change is 28 files; `app/lighttool.toml` is untouched (no car capability on this branch),
  so a normal release built from this branch cannot ship the car surface.
