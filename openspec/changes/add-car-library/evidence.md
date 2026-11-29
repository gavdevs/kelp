# Evidence — add-car-library

Nothing implemented yet. This file records the checks the change must produce before it is accepted;
each entry names the exact command or observation, not a claim.

## Pending

| Check | Command / observation | Result |
| --- | --- | --- |
| Merged manifest exports the service and adds the legacy browse action | `./gradlew :app:processDebugMainManifest` then read the generated manifest | — |
| Descriptor names `media` | inspect `res/xml/automotive_app_desc.xml` inside the built APK (`aapt dump xmltree`) | — |
| JVM gates | `:protocol:test`, `:app:testDebugUnitTest`, `:server:testDebugUnitTest` | — |
| Debug build | `:app:assembleDebug` | — |
| Release path (server touched) | `scripts/build-release.sh` | — |
| Host sees the library | `MediaBrowserCompat` harness: root, one child per tab, one search hit | — |
| Gearslip log | `media: connected to Kelp, root=…`; no `its library is not shared` | — |
| Playback from the car | browsed album plays; screen-off transitions still pass | — |
| Car session | human drive test | — |

## Notes

- Research that shaped this change: `~/Projects/kelp-gearslip-car-research-2026-11-28.md`.
- Gearslip's media contract: its `docs/BUILDING_APPS.md` § Media apps; discovery in
  `media/MediaCatalog.kt`; browse/play in `media/CarMedia.kt`.
