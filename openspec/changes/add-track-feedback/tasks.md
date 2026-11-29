# Tasks — add-track-feedback (M2)

Prerequisite: `add-car-library` accepted (the car surface reuses its session), and the TIDAL scope probe
in `design.md` answered. Gates at every commit: `:protocol:test`, `:app:testDebugUnitTest`,
`:server:testDebugUnitTest`, `:app:assembleDebug`, `scripts/build-release.sh` for `server/` changes.

## 1. Scope probe (do first, record in evidence.md)

- [ ] 1.1 `GET /v2/userRecommendationBlocks/me/relationships/tracks` with the developer-app token and with
      the first-party streaming token; record which answers.
- [ ] 1.2 Confirm the developer portal offers `collection.write` and `w_usr`; record the answer and, if
      refused, which half of the feature ships disabled.

## 2. Kelp — contracts

- [ ] 2.1 `:protocol`: `SetTrackFeedback(trackId, feedback, on)` + `FeedbackSnapshot`; liked/disliked in
      `PlaybackSnapshot`.
- [ ] 2.2 `KelpClient` method + `KelpServiceMethods` dispatch.
- [ ] 2.3 `:protocol` tests for serialization and for `null` (unknown) state.

## 3. Kelp — TIDAL writes and reads

- [ ] 3.1 Collection like/unlike against `/v2/userCollectionTracks/me/relationships/items`.
- [ ] 3.2 Recommendation block/unblock against `/v2/userRecommendationBlocks/me/relationships/tracks`.
- [ ] 3.3 Error mapping: 401 re-auth prompt, 403 "not permitted" (no retry), 429 one backoff retry,
      409 limit message, 5xx retriable message.
- [ ] 3.4 `LikedTracks` and `BlockedTracks` caches with optimistic update and rollback; cold-miss lookup
      by `filter[self][matchesQuery]`; cleared on sign-out.
- [ ] 3.5 Tests: each endpoint's request shape; each error class; rollback; independent states.

## 4. SDK — feedback commands

- [ ] 4.1 `setFeedbackCommands(...)` + `configureFeedbackHandler(...)`; advertise per controller in
      `onConnect`; deliver presses via `onCustomCommand`.
- [ ] 4.2 Publish the `LIKE`/`UNLIKE` and `DISLIKE`/`UNDISLIKE` pairing from current track state.
- [ ] 4.3 Trust rules from `design.md` (allowlist, else foreground, never while signed out).
- [ ] 4.4 Tests: advertisement changes with state; a press reaches the handler once; refused when signed
      out.

## 5. Kelp — surfaces

- [ ] 5.1 Now Playing: Like and Dislike controls with pending, failed, unknown and limit states.
- [ ] 5.2 Car: republish commands after each successful write; verify a like survives a track change.
- [ ] 5.3 Saved songs list reflects a like without a manual refresh.

## 6. Gearslip — icons (local fork)

- [ ] 6.1 `car/PlayerParts.kt`: map icon-less custom actions by keyword to heart / heart-outline /
      thumb-down; keep the text fallback for anything unknown.
- [ ] 6.2 Build and run on the LP3; confirm the like button lights and the dislike button is a glyph.

## 7. Verification

- [ ] 7.1 JVM suite green.
- [ ] 7.2 Instrumented: LIKE advertised, press → like, then UNLIKE advertised.
- [ ] 7.3 TIDAL truth check: track appears in My Collection after like; leaves a mix after dislike.
- [ ] 7.4 Car drive test (human): like, dislike, undo.
- [ ] 7.5 Docs: `docs/TIDAL_ARCHITECTURE.md` gains the two endpoints and scopes; `docs/PRODUCT.md` gains
      the feedback rules; README notes the re-consent requirement.

## 8. Follow-ups (not this change)

- [ ] 8.1 Offer the Gearslip icon mapping upstream.
- [ ] 8.2 Artist-level blocks, if the track-level signal proves useful.
