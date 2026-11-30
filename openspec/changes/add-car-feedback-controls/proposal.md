# Proposal — Car like and dislike (part of the car pre-release)

## Why

`add-track-feedback` gives the phone Like and Dislike. In the car those controls only exist if the media
session advertises them, because a car host renders the app's own session custom actions rather than
inventing buttons.

This change is deliberately separated from the phone work so the phone feature can ship as a normal release
while the car surface — library, browse, buttons — lands as a pre-release and gets driven on real hardware
first.

## What Changes

- **Light SDK fork**: `LightAudioQueueSessions.setFeedbackCommands(...)` and
  `configureFeedbackHandler(...)`; advertise the commands per controller in `onConnect`; deliver presses
  through `onCustomCommand`; accept them only from trusted controllers and never while signed out.
- **Kelp `:server`**: republish the action set after every successful write so a host shows the new state
  on the same track.
- **Gearslip (local fork)**: map icon-less custom actions by keyword to heart / heart-outline / thumb-down,
  keeping the text fallback for anything unknown.
- **Command naming**: `com.loosewire.kelp.LIKE` / `...UNLIKE` and `...DISLIKE` / `...UNDISLIKE`. A media3
  custom action's id and name are the same string and its icon resource is always zero, so state travels in
  the identity — which is exactly what hosts read to light a button.

## Capabilities

### New Capabilities

- `car-feedback-controls`: how like and dislike reach a car host, what state the host can infer, and who may
  press them.

### Modified Capabilities

None. `car-library` and `car-playback` are unchanged.

## Impact

- Repos: `gavdevs/light-sdk` (fork, `:sdk:client`), `gavdevs/kelp` (`:server`), local Gearslip fork.
- Depends on: `add-track-feedback` (the writes and their error handling) and `add-car-library` (the exported
  session a host binds).
- Lane: **pre-release**, not a normal release. Nothing here is verifiable without Gearslip on the phone.

## Out of scope

- Any new TIDAL call — the writes belong to `add-track-feedback`.
- Phone UI changes.
- Artist- or video-level blocks, playlist editing, a Gearslip-native screen.
- Upstreaming the Gearslip icon patch (offered separately).
