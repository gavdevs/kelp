# Evidence — add-car-library

## Scope and environment

- Kelp worktree: `feat/car-library`, branched from `main` HEAD `d2dc142`.
- SDK: `/home/gav/Projects/light-sdk-audio-library`, `feat/audio-library`, from `695f9a7`.
- Experimental/local sideload lane only; no hosted-builder compatibility claim.
- Android SDK: `/home/gav/android-sdk`. Gitignored `local.properties` contains only `sdk.dir`.
- Kelp gates run on **Java 21** (`/home/gav/.local/opt/temurin21`): the generated TIDAL models
  (`AlbumsResourceObject`) are Java 21 bytecode (major 65) and Java 17 cannot initialize them.
  Source/bytecode targets stay 17. SDK gates run on Temurin 17.
- No TIDAL credentials exist on this machine: debug build and unit tests only; no release build attempted.

## Gates — passing

Manifest conflict found in the first attempt, and how it was resolved:

```text
> Task :app:processDebugMainManifest FAILED
/home/gav/Projects/light/kelp/app/build/generated/light-sdk/AndroidManifest.xml:44:13-37 Error:
	Attribute service#com.thelightphone.sdk.audio.LightAudioService@exported value=(false) from AndroidManifest.xml:44:13-37
	is also present at [:server] AndroidManifest.xml:21:13-36 value=(true).
	Suggestion: add 'tools:replace="android:exported"' to <service> element at AndroidManifest.xml:41:9-48:19 to override.
```

`tools:replace` can only act on the higher-priority element, and the plugin-generated app manifest is the
highest-priority manifest. The declaration therefore moved into a new opt-in plugin capability
(`car-media`, requiring `detached-audio`) instead of a library-manifest override. After that change:

| Check | Command | Result |
| --- | --- | --- |
| Manifest merge | `:app:processDebugMainManifest` | BUILD SUCCESSFUL |
| App tests | `:app:testDebugUnitTest` | 13 tests, 0 failures |
| Debug APK | `:app:assembleDebug` | BUILD SUCCESSFUL, `app-debug.apk` 83 MB |
| Protocol tests | `:protocol:test` | 10 tests, 0 failures |
| Server tests | `:server:testDebugUnitTest --rerun-tasks` | 67 tests, 0 failures |

## Packaged artifact checks

Read from the built APK, not from source:

```sh
aapt2 dump xmltree app-debug.apk --file AndroidManifest.xml
```

```text
A: android:name="com.thelightphone.sdk.audio.LightAudioService"
A: android:exported=true
A: android:foregroundServiceType=0x00000002        # mediaPlayback
A: android:name="androidx.media3.session.MediaSessionService"
A: android:name="android.media.browse.MediaBrowserService"
```

Merged manifest (`app/build/intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml`):

```xml
<meta-data
    android:name="com.google.android.gms.car.application"
    android:resource="@xml/light_sdk_car_media" />
```

Descriptor resource inside the APK:

```sh
aapt2 dump xmltree app-debug.apk --file res/xml/light_sdk_car_media.xml
```

```text
E: automotiveApp (line=2)
    E: uses (line=3)
      A: name="media" (Raw: "media")
```

The descriptor ships in the SDK client AAR (`sdk/client/src/main/res/xml/light_sdk_car_media.xml`,
present in `client-debug.aar` and its `R.txt` as `xml light_sdk_car_media`), so tools that declare
`car-media` get it without shipping their own resource.

## JVM results

Car queue starts read `playback_continuous` from the phone's existing SDK DataStore via
`SealedLightContext`; no second DataStore was created. A policy-toggle test covers both container and
track starts.

| Suite | Tests | Failures / errors |
| --- | ---: | --- |
| `CarMediaIdTest` | 4 | 0 / 0 |
| `KelpCarLibraryTest` | 35 | 0 / 0 |
| `TidalCatalogMapperTest` | 18 | 0 / 0 |
| `KelpServiceMethodsTest` | 8 | 0 / 0 |
| `CurrentSearchApiTest` | 2 | 0 / 0 |
| Protocol suites combined | 10 | 0 / 0 |

Fakes cover tree ordering/hints, cursor continuation and overflow, blank search without a catalog
lookup, signed-out and sanitized failure paths, complete-container playback, delivered-page track
contexts, saved-songs fallback/refusal, and session cache invalidation. Artwork mapping tests use real
image hrefs and reject absent/non-image artwork.

## Paging adaptation — accepted for M1

`LightAudioLibrary.onGetChildren(parentId)` carries no page/cursor or exhaustion signal, and the SDK
browser slices a provider's returned list locally, so automatic in-place append cannot be expressed
through that interface while also capping a provider response at 50 items.

The implementation publishes a browsable `More` item inside the 50-item limit. Opening it fetches the
next catalog cursor lazily; overflow is retained, repeated requests are stable, and no collection entries
are truncated. IDs append `:page:<positive number>`; search overflow uses
`search:<base64url-query>:page:<number>`. Catalog relevance is retained within each result type.

Accepted for M1 because the only host in scope (Gearslip) subscribes without paginating. Extending the
SDK interface with `page`/`pageSize` and letting a host paginate natively is recorded as follow-up work,
not silently dropped.

Tracks retain their most recently delivered album/playlist/mix/artist-songs/saved-songs page. With no
remembered context, playback uses a matching loaded saved-songs page or checks its first catalog page; an
absent track is refused, never played in an unrelated queue. Containers drain catalog pages and start at
zero through the existing controller/SDK queue. Continuous playback reads the same persisted preference
and applies it at queue start. Signed-out logging is once per signed-out stretch (the provider has no
connection lifecycle callback).

## Not verified — needs a device or a car

- Cold car binding, host browse/play, `MediaBrowserCompat` harness, Gearslip log line with a non-empty tree.
- Emulator/device lifecycle, screen-off transitions, wheel controls, physical car behaviour.
- Authenticated catalog/streaming behaviour: no TIDAL credentials here.
- Release/R8, signing and distribution: `scripts/build-release.sh` not run.

Research context: `~/Projects/kelp-gearslip-car-research-2026-11-28.md`.
