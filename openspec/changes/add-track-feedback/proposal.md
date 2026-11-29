# Proposal — Like and dislike (M2)

## Why

Kelp can play TIDAL music but cannot take the one piece of feedback a listener gives most often. In the
TIDAL app you heart a track into My Collection and thumb a track out of your recommendations; in Kelp
there is no way to do either, on the phone or in the car. Both are real, documented TIDAL API operations,
so this is not a local-only nicety.

## What Changes

- **Kelp `:protocol` + `:server`**: `SetTrackLiked` and `SetTrackDisliked` RPCs; liked/disliked state in
  the playback snapshot (and per track where a list already carries it).
- **Kelp `:server` writes**:
  - like/unlike → `POST`/`DELETE /v2/userCollectionTracks/me/relationships/items`;
  - dislike/undo → `POST`/`DELETE /v2/userRecommendationBlocks/me/relationships/tracks`.
  With 401/403/429/5xx mapped to distinct, user-safe outcomes; a 409 block-limit answer is surfaced as a
  limit, not a failure loop.
- **Kelp `:server` reads**: a cached set of blocked track ids and a cached set of saved track ids, with a
  targeted collection query on a cold miss. No full-collection pagination to answer "is this liked".
- **Kelp `:app`**: Like and Dislike controls in Now Playing, with pending, failed and unknown states.
- **Light SDK fork**: the session advertises `LIKE`/`UNLIKE` and `DISLIKE`/`UNDISLIKE` as custom actions
  and delivers their commands to the tool, so a car host can show and press them.
- **Gearslip (local fork)**: map those custom actions to heart and thumb-down glyphs, since media3 always
  publishes custom actions with no icon resource.

## Capabilities

### New Capabilities

- `track-feedback`: what like and dislike mean, what is written to TIDAL, and how every failure is
  reported.
- `car-feedback-controls`: how feedback reaches a car host through session custom actions and what state
  the host can infer.

### Modified Capabilities

None. `car-playback` and `car-library` from `add-car-library` are unchanged by this change.

## Impact

- Repos: `gavdevs/kelp` (`:protocol`, `:server`, `:app`, docs), `gavdevs/light-sdk` (fork,
  `:sdk:client`), local Gearslip fork.
- External dependency: TIDAL must grant `collection.write` (like) and `w_usr` (dislike) to Kelp's
  developer app; both require a one-time re-consent. If a scope is refused, that half ships disabled with
  an explanatory settings row rather than a button that cannot work.
- User data: this change writes to the user's TIDAL account. Undo exists for both operations.

## Out of scope

- Artist- or video-level blocks; playlist editing; "add to playlist".
- Pushing likes/dislikes anywhere but TIDAL (no local-only list as the primary mechanism).
- Any new player, session or notification.
- Upstreaming the Gearslip icon patch (offered separately).
