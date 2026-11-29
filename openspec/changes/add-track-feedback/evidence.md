# Evidence — add-track-feedback

Nothing implemented yet. This file records the checks this change must produce before acceptance.

## Pending

| Check | Command / observation | Result |
| --- | --- | --- |
| Which token may read recommendation blocks | `GET /v2/userRecommendationBlocks/me/relationships/tracks` with developer-app token, then with first-party token | — |
| Scopes grantable | TIDAL developer portal offers `collection.write` and `w_usr` | — |
| JVM gates | `:protocol:test`, `:app:testDebugUnitTest`, `:server:testDebugUnitTest` | — |
| Debug + release builds | `:app:assembleDebug`, `scripts/build-release.sh` | — |
| Session advertises state-dependent commands | instrumented test: `LIKE` before, `UNLIKE` after | — |
| Press handled once | instrumented or logcat count of one write per press | — |
| TIDAL truth | track in My Collection after like; absent from a mix after dislike | — |
| Gearslip glyphs | like button lights, dislike is a thumb-down | — |
| Car session | human drive test: like, dislike, undo | — |

## Notes

- Endpoints and scopes: `/userCollectionTracks/{id}/relationships/items` (POST/DELETE,
  `collection.write`), `/userRecommendationBlocks/{id}/relationships/tracks` (POST/DELETE, `w_usr`;
  GET needs `recommendations.read` + `r_usr`), from TIDAL's published OpenAPI document.
- Car command naming follows media3's legacy custom-action behaviour: id and name are both the command
  string, icon resource is always zero.
