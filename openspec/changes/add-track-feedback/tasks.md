# Tasks — add-track-feedback (phone, normal release)

Gates at every commit: `:protocol:test`, `:server:testDebugUnitTest`, `:app:testDebugUnitTest`,
`:app:assembleDebug`. Kelp gates run on Java 21 (generated TIDAL models are Java 21 bytecode) with
`-Pkelp.sdkPath=…` only while the SDK side of the car work is still on its branch; once this branch is off
`main`, the default `../light-sdk` applies.

No TIDAL credentials are needed for debug builds or tests. The release path needs them and is a separate
step.

## 1. Scope probe (do first, record in evidence.md)

- [ ] 1.1 `GET /v2/userRecommendationBlocks/me/relationships/tracks` with the developer-app token and with
      the first-party streaming token; record which answers.
- [ ] 1.2 Confirm the developer portal offers `collection.write` and `w_usr` (+ `recommendations.read`);
      record the answer, and which half ships disabled if one is refused.

## 2. Kelp — contracts

- [x] 2.1 `:protocol`: `SetTrackFeedback(trackId, feedback, on)` + `FeedbackSnapshot`; liked/disliked in
      `PlaybackSnapshot`.
- [x] 2.2 `KelpClient` method + `KelpServiceMethods` dispatch.
- [x] 2.3 `:protocol` tests for serialization and for `null` (unknown) state.

## 3. Kelp — TIDAL writes and reads

- [x] 3.1 Collection like/unlike against `/v2/userCollectionTracks/me/relationships/items`.
- [x] 3.2 Recommendation block/unblock against `/v2/userRecommendationBlocks/me/relationships/tracks`.
- [x] 3.3 Error mapping: 401 re-auth prompt, 403 "not permitted" (no retry), 429 one backoff retry,
      409 limit message, 5xx retriable message.
- [x] 3.4 `LikedTracks` and `BlockedTracks` caches with optimistic update and rollback; cold-miss lookup
      by `filter[self][matchesQuery]`; cleared on sign-out.
- [x] 3.5 Tests: each endpoint's request shape; each error class; rollback; independent states.

## 4. Kelp — phone surface

- [x] 4.1 Player surface: Like and Dislike controls with pending, failed, unknown and limit states, SDK
      icons only.
- [x] 4.2 Saved songs list reflects a like without a manual refresh.
- [x] 4.3 Controls disabled with the reason in settings when the app holds no write scope.

## 5. Verification

- [x] 5.1 JVM suite green.
- [ ] 5.2 Device: like, unlike, dislike, undo, and the block-limit message on a real account.
- [ ] 5.3 TIDAL truth check: track appears in My Collection after a like; leaves a mix after a dislike.
- [x] 5.4 Docs: `docs/TIDAL_ARCHITECTURE.md` gains the two endpoints and scopes; `docs/PRODUCT.md` gains the
      feedback rules; README notes the one-time re-consent.

## 6. Release (separate step)

- [ ] 6.1 Bump `versionName`/`versionCode` in `app/lighttool.toml`; tag must match `versionName`.
- [ ] 6.2 Build the signed release locally with the TIDAL catalog configuration set.
- [ ] 6.3 Publish as a **normal** release (not a pre-release), and confirm Obtainium sees it.

## 7. Follow-ups (not this change)

- [ ] 7.1 Car custom actions — `add-car-feedback-controls`.
- [ ] 7.2 Artist-level blocks, if the track-level signal proves useful.
