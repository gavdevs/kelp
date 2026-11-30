# Proposal — Like and dislike on the phone (normal release)

## Why

Kelp can play TIDAL music but cannot take the one piece of feedback a listener gives most often. In the TIDAL
app you heart a track into My Collection and thumb a track out of your recommendations; in Kelp there is no
way to do either. Both are real, documented TIDAL API operations, so this is not a local-only nicety.

This change is the **phone** feature only, so it can ship as a normal release on its own evidence. The car
buttons that surface the same two actions live in `add-car-feedback-controls` and ship with the car
pre-release.

## What Changes

- **Kelp `:protocol`**: `SetTrackFeedback(trackId, feedback, on)` plus a `FeedbackSnapshot`; liked/disliked
  state on the playback snapshot where it is cheap to carry.
- **Kelp `:server` writes**:
  - like/unlike → `POST`/`DELETE /v2/userCollectionTracks/me/relationships/items`;
  - dislike/undo → `POST`/`DELETE /v2/userRecommendationBlocks/me/relationships/tracks`.
  401, 403, 409 (block limit), 429 and 5xx each map to a distinct, user-safe outcome.
- **Kelp `:server` reads**: in-memory blocked-track and saved-track id sets, updated optimistically with
  rollback, plus a targeted `filter[self][matchesQuery]` lookup on a cold miss. No full-collection paging to
  answer "is this liked".
- **Kelp `:app`**: Like and Dislike controls on the player surface, with pending, failed, unknown and
  limit-reached states, SDK icons only.
- **Docs**: the two endpoints and their scopes in `docs/TIDAL_ARCHITECTURE.md`, the feedback rules in
  `docs/PRODUCT.md`, and the one-time re-consent note in the README.

## Capabilities

### New Capabilities

- `track-feedback`: what like and dislike mean, what is written to TIDAL, how state is tracked, and how every
  failure is reported.

### Modified Capabilities

None.

## Impact

- Repo: `gavdevs/kelp` (`:protocol`, `:server`, `:app`, docs). No SDK change, no Gearslip change.
- External dependency: TIDAL must grant `collection.write` (like) and `w_usr` + `recommendations.read`
  (dislike) to Kelp's developer app, and every existing user re-consents once. Where a scope is refused, the
  affected control ships disabled with the reason in settings rather than accepting presses that cannot work.
- User data: this writes to the user's TIDAL account. Both operations are reversible in the UI.

## Out of scope

- Car custom actions, the exported car session, Gearslip — `add-car-feedback-controls`.
- Artist- or video-level blocks, playlist editing, "add to playlist".
- Any local-only feedback list as the primary mechanism.
- Releases: building, tagging and publishing happen separately once the gates and a device check pass.
