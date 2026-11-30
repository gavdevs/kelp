# Design — add-track-feedback

> **Scope note.** This change is the phone feature. The car surface (SDK feedback commands, command naming,
> Gearslip icons, write-trust rules) moved to `add-car-feedback-controls`, which ships with the car
> pre-release. The car sections still in this file are kept only as the original rationale; the authoritative
> version lives in that change.

## Semantics

| Action | TIDAL operation | Scope | Effect the listener sees |
| --- | --- | --- | --- |
| Like | `POST /v2/userCollectionTracks/me/relationships/items` | `collection.write`, `w_usr` | track is in My Collection, appears in saved songs |
| Unlike | `DELETE` same path | same | removed from My Collection and saved songs |
| Dislike | `POST /v2/userRecommendationBlocks/me/relationships/tracks` | `w_usr` | track is kept out of mixes and recommendations |
| Undo dislike | `DELETE` same path | same | the block is removed |
| Read state | `GET /v2/userCollectionTracks/me/relationships/items` and `GET /v2/userRecommendationBlocks/me/relationships/tracks` | `collection.read`/`recommendations.read`, `r_usr` | — |

Like and dislike are independent: a disliked track can also be liked, and neither implies the other. The
UI shows them as two controls, never as one toggle.

Bodies are JSON:API resource identifiers, e.g.
`{"data":[{"id":"<trackId>","type":"tracks"}]}`. The block endpoint caps at one id per request and answers
`409 MAXIMUM_NUMBER_OF_BLOCKS_EXCEEDED` when the account's block list is full.

## Which token writes

Two candidates, decided by one probe before implementation:

1. **Developer-app token** (catalog session) with `collection.write` + `w_usr` added to `CLIENT_SCOPES`.
   Consistent with every other catalog call; requires the scopes to be selectable in the TIDAL developer
   portal and a one-time re-consent.
2. **First-party streaming token** (`TidalStreamingAuth`, already `r_usr w_usr w_sub`) if
   `openapi.tidal.com/v2` accepts it for these endpoints.

Probe: `GET /v2/userRecommendationBlocks/me/relationships/tracks` with each token. Whichever answers,
answer again with both for symmetry. If neither may write, the affected control ships disabled with a
settings row naming the missing permission — never a button that silently does nothing.

## State and caching

- `LikedTracks`: an in-memory set of track ids, hydrated from the saved-songs read Kelp already performs,
  updated optimistically on write and rolled back on failure.
- `BlockedTracks`: a set of blocked track ids from the recommendation-block list (bounded by TIDAL's own
  cap, so small), refreshed at most once per session and after each write.
- Cold miss for a single track: `GET …/items?filter[self][matchesQuery]=<title> <artist>` and match by id.
  Never page the whole collection to answer one question.
- No persisted credentials, no persisted track lists beyond the session; sign-out clears both.

## RPC surface (`:protocol`)

```kotlin
KelpRemoteMethod.SetTrackFeedback   // (trackId, feedback: LIKE|DISLIKE, on: Boolean) -> FeedbackSnapshot
// FeedbackSnapshot { trackId, liked: Boolean?, disliked: Boolean? }  // null = not known yet
```
One method rather than four: both operations share error handling, and `on` makes undo explicit. Liked /
disliked state also joins `PlaybackSnapshot` so a car host and the phone agree.

## Car surface (`:sdk:client` + Kelp)

The SDK exposes the feedback *commands* the tool wants advertised, and delivers presses to the tool:

```kotlin
object LightAudioQueueSessions {
    /** Republish the session's custom actions (LIKE/UNLIKE/DISLIKE/UNDISLIKE...). */
    fun setFeedbackCommands(commands: List<String>)
    fun configureFeedbackHandler(handler: (String) -> Unit)
}
```

Rules:

- Commands are advertised per controller through `MediaSession.Callback.onConnect` →
  `setAvailableSessionCommands`, and pressed commands arrive at `onCustomCommand`.
- A legacy custom action's id *and* name are both the command string in media3, so the state is carried
  by the name: publish `com.loosewire.kelp.LIKE` when the track is not liked and
  `com.loosewire.kelp.UNLIKE` when it is; same pairing for `DISLIKE`/`UNDISLIKE`. This is what makes a
  host light the heart without any rating plumbing.
- After a successful write the tool calls `setFeedbackCommands` again so the host redraws; state must
  never wait for the next track.
- Trust: feedback commands mutate the user's TIDAL account, so the SDK accepts them only from controllers
  the tool has allowed. Implementation order: (a) allowlist by controller package (Gearslip's package plus
  the app itself) if media3 surfaces it on the legacy path; (b) otherwise accept while the app's own
  session is foreground; (c) never accept while signed out.

## Phone UI (`:app`)

Now Playing gains two controls in the secondary action row, SDK icons only:

- Like: outline heart, filled when liked; disabled with a tooltip-free subheading when state is unknown.
- Dislike: thumb-down, filled when disliked.
- While a write is in flight the control shows pending and ignores further presses; a failure restores
  the previous state and shows one line of text naming what failed (network, permission, limit).

## Gearslip patch (local fork, AGPL)

`car/PlayerParts.kt`: when a custom action has no icon resource (`icon == 0`, always true from media3),
map keywords to Material glyphs — like/favorite → `Favorite`/`FavoriteBorder` depending on the
`UNLIKE`/`UNDISLIKE` naming, dislike/down → `ThumbDown`, otherwise keep the current text fallback. Keep
the diff small enough to offer upstream; a patched APK distributed to others obliges source publication
under AGPL.

## Verification

- JVM: request/response mapping per endpoint, error classes (401/403/409/429/5xx), cache rollback on
  failure, independent like/dislike states.
- Instrumented: session advertises LIKE then UNLIKE after a like; a press reaches the tool once.
- Gearslip on the LP3: pressing like lights the button, survives a track change, and a dislike skips and
  stays disliked when the track is played again.
- TIDAL truth check: after a like, the track appears in the TIDAL app's My Collection; after a dislike,
  it disappears from a mix.
