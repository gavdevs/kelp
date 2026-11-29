# Tasks — add-car-library (M1)

One commit per group. Gates at every commit: `:protocol:test`, `:app:testDebugUnitTest`,
`:server:testDebugUnitTest`, `:app:assembleDebug`; run `scripts/build-release.sh` for anything touching
`server/` (R8 path). Device and car items stay unchecked until a human runs them.

Environment: JDK 17 and an Android SDK platform 36 may only exist at `/tmp/kelp-jdk17` and
`/tmp/kelp-android-sdk`; the SDK fork is expected at `../light-sdk` (override `-Pkelp.sdkPath`).

## 1. SDK — provider contract (`light-sdk` fork)

- [ ] 1.1 Add `LightAudioLibrary` and `LightAudioLibraryItem` to `sdk/client/.../audio`, documented in the
      same voice as `LightAudioQueueSessions`.
- [ ] 1.2 Add `LightAudioQueueSessions.configureLibrary(...)` with the same idempotence/duplicate rules as
      `configure(resolver)`.
- [ ] 1.3 Add nullable `artworkUri` to `LightAudioMetadata` and set `setArtworkUri` in
      `ResolvingSessionPlayer.mediaItem()`.
- [ ] 1.4 Unit tests: duplicate registration rejected; provider absent → empty root; blank search rejected
      without calling the provider.

## 2. SDK — serve the library

- [ ] 2.1 `LightAudioService` becomes a `MediaLibraryService`; build a `MediaLibrarySession` on the
      existing `ResolvingSessionPlayer`, preserving session id, session extras, idle-stop
      (`shouldStartIdleStop`), notification and per-usage external commands.
- [ ] 2.2 Implement `onGetLibraryRoot`, `onGetChildren`, `onGetItem`, `onSearch`, `onPlayFromMediaId` in
      the session callback, delegating to the provider on a worker thread; map `grid`/`groupTitle` to
      browse-hint extras.
- [ ] 2.3 Refuse `playFromMediaId` when no provider is registered; keep the existing
      `onConnect` policy for tool vs external controllers.
- [ ] 2.4 Unit tests: no-provider refusal; delegation with a fake provider; provider exception → empty
      result; artwork URI published when present.

## 3. Kelp — declaration

- [ ] 3.1 `server/src/main/AndroidManifest.xml`: `LightAudioService` entry with `exported="true"` +
      `tools:replace`, both intent-filter actions, and the car descriptor meta-data.
- [ ] 3.2 Add `server/src/main/res/xml/automotive_app_desc.xml` naming `media`.
- [ ] 3.3 Inspect the merged manifest (`:app:processDebugMainManifest`) and record the result in
      `evidence.md`.

## 4. Kelp — library provider

- [ ] 4.1 `KelpCarLibrary`: root and folder children over existing catalog code, with the `mediaId`
      grammar from `design.md`; register it in `KelpBootstrapProvider`.
- [ ] 4.2 Paging: ≤50 per page, next page fetched when the delivered page is exhausted.
- [ ] 4.3 Search mapping to catalog results; blank query short-circuits.
- [ ] 4.4 Signed-out and failure paths: empty children, single log line, no binder exception.
- [ ] 4.5 Tests: id parse/format round trip; tree ordering; paging cursor handling; blank search.

## 5. Kelp — play by id

- [ ] 5.1 `onPlayMediaId` resolving context per id kind, starting the SDK queue at the chosen track via
      the existing `LightAudioQueueSessions.start` path.
- [ ] 5.2 Container ids (`albums:`, `playlists:`, `mixes:`) start at track zero.
- [ ] 5.3 Unknown ids refused and logged.
- [ ] 5.4 Tests: each id kind resolves to the expected queue and start index; unknown id refuses.

## 6. Verification

- [ ] 6.1 Instrumented `MediaBrowserCompat` harness: bind the installed APK, assert non-empty root, one
      child per tab, one search result, one play-by-id reaching the queue.
- [ ] 6.2 Gearslip on the LP3 emulator or device: logs show `media: connected to Kelp, root=…`, a browsed
      folder listing, and playback from a browsed album; the "library is not shared" line is absent.
- [ ] 6.3 Device: existing screen-off transition bar passes, including a queue started from the car.
- [ ] 6.4 Car session (human): browse, play, wheel transport.
- [ ] 6.5 Docs: README car section (Gearslip setup, exported-service note),
      `docs/TIDAL_ARCHITECTURE.md` (library surface + single-session rule), `AGENTS.md` module map if new
      classes warrant it.

## 7. Follow-ups (not this change)

- [ ] 7.1 Upstream the SDK library provider to `thelightphone/light-sdk` when the shape has settled.
- [ ] 7.2 Promote the car declaration to a Light plugin `car-media` capability.
