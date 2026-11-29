# Proposal — Library on the car screen (M1)

## Why

In the car, Kelp is a black box. Gearslip — the Android Auto replacement on the phone — renders its own
media UI, but it only lists an app that exports a `MediaBrowserService` and declares the Android Auto
`media` descriptor; beyond that, it needs a browse tree and `playFromMediaId`. Kelp's playback lives in
the Light SDK's `MediaSessionService`, which is `exported="false"`, declares no descriptor, serves no
library, and has no queue-start-by-id path. The result is exactly what the owner sees: the car can
control nothing and browse nothing from TIDAL. Gearslip's own notes state that "TIDAL lets only
approved apps browse its library" — Kelp can be the app that changes that for its own user.

Research that fixes the shape of this change: `~/Projects/kelp-gearslip-car-research-2026-11-28.md`.

## What Changes

- **Light SDK fork (`:sdk:client`)**: `LightAudioService` becomes a `MediaLibraryService` and builds a
  `MediaLibrarySession` on the existing `ResolvingSessionPlayer`. A new opt-in provider interface
  (`LightAudioLibrary`: root, children, search, `onPlayMediaId`) is supplied by the tool and registered
  the way `LightAudioQueueSessions.configure` already works. With no provider registered the library
  answers empty, so every other tool behaves exactly as today. Queue metadata gains an optional
  `artworkUri`.
- **Kelp `:server`**: a `KelpCarLibrary` implementing that provider over the existing catalog code,
  registered from the bootstrap provider; a `mediaId` grammar and `playFromMediaId` handling that starts
  the SDK queue inside the right context; letterbox-free artwork URLs on queue items.
- **Kelp `:server` manifest**: `LightAudioService` exported with the legacy `MediaBrowserService`
  intent-filter, plus the `com.google.android.gms.car.application` meta-data pointing at a new
  `res/xml/automotive_app_desc.xml` naming `media`. Library manifests merge into the plugin-generated
  manifest, so the Light plugin is untouched.
- **Gearslip (local fork)**: no code change for this milestone; its existing browse path is the target.

## Capabilities

### New Capabilities

- `car-library`: the installed app declares itself a car media app and serves the saved library as a
  browse tree with search and paging.
- `car-playback`: a browsed item starts playback by `mediaId` in its own context, still through the
  SDK's single queue and session, with artwork published as a URI.
- `sdk-audio-library`: the SDK-side provider contract, its threading and timeout rules, and the
  guarantee that a tool without a provider is unaffected.

### Modified Capabilities

None. Kelp has no accepted specs yet; `openspec/specs/` starts empty with this change.

## Impact

- Repos: `gavdevs/light-sdk` (fork, `:sdk:client`) and `gavdevs/kelp` (`:server`, `:protocol` if a
  contract is needed, docs).
- Users: no visible change on the phone. Playback, background service and system controls are the same
  code path; the session simply gains a library.
- Risk: exporting the media service makes metadata readable by any app that binds (Android Auto media
  apps all do this). Write-capable actions are not part of this change.

## Out of scope

- Like/dislike (M2, `add-track-feedback`).
- Any change to the Light plugin's generated manifest or capability list.
- Bitmap artwork, grids as a hard requirement, offline media, a Gearslip-native screen.
- Support claims for other Light audio tools; the SDK work stays generic but untested for them.
