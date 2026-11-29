# Design — add-car-library

## Context

Two hard facts from the research drive everything below.

1. Gearslip talks to media apps through the **legacy** `android.media.browse.MediaBrowser` and a
   `android.media.session.MediaController` built from the browser's session token. It browses by
   subscription and plays by `transportControls.playFromMediaId(mediaId)`.
2. In media3 1.10.1 (the version the SDK fork pins), `MediaSessionService.onBind` already answers the
   legacy `android.media.browse.MediaBrowserService` action and delegates to
   `MediaSession.getLegacyBrowserServiceBinder()`, while only `MediaLibraryService` +
   `MediaLibrarySession` serve `onGetLibraryRoot` / `onGetChildren` / `onSearch` /
   `onPlayFromMediaId` through `MediaLibraryServiceLegacyStub`.

So the change is: same service, same session, add a library to it, and let the tool answer the
library questions.

## SDK shape (`:sdk:client`)

New types, deliberately parallel to `LightAudioQueueSessions`:

```kotlin
/** One node of a tool's browse tree. */
class LightAudioLibraryItem(
    val mediaId: String,
    val title: String,
    val subtitle: String? = null,
    val artworkUri: String? = null,
    val browsable: Boolean,
    val playable: Boolean,
    val grid: Boolean = false,
    val groupTitle: String? = null,
)

/** Answers browse and search, and starts playback for a browsed id. */
interface LightAudioLibrary {
    fun onGetRoot(): List<LightAudioLibraryItem>
    fun onGetChildren(parentId: String): List<LightAudioLibraryItem>
    /** Empty list when the query is blank; never called with a blank query. */
    fun onSearch(query: String): List<LightAudioLibraryItem>
    /** Return true once a queue has been started for [mediaId]. */
    fun onPlayMediaId(mediaId: String): Boolean
}

object LightAudioQueueSessions {
    /** Register before the first session; mirrors configure(resolver). */
    fun configureLibrary(library: LightAudioLibrary)
}
```

Rules:

- The provider is called on a worker thread from the session executor; it must not touch UI. Answers are
  marshalled to the main thread by the SDK. A provider that throws produces an empty result and a log
  line, never a broken binder.
- `onPlayMediaId` runs synchronously from the SDK's perspective; it is expected to stage the queue with
  `LightAudioQueueSessions.start(...)` from its own scope and return `true` immediately.
- `artworkUri` joins `LightAudioMetadata` (nullable). `ResolvingSessionPlayer.mediaItem()` sets
  `setArtworkUri(...)` when present and never decodes bytes in the SDK.
- Browsable/playable flags map onto `MediaItem.Builder.setIsBrowsable/setIsPlayable`; `grid` and
  `groupTitle` become `MediaDescriptionCompat` extras
  (`CONTENT_STYLE_BROWSABLE_HINT`, `CONTENT_STYLE_GROUP_TITLE_HINT`).
- With no library registered, `onGetLibraryRoot` returns an empty root and `onPlayFromMediaId` reports an
  unsupported command. Nothing else about the service changes, including idle-stop, session extras,
  notification and per-usage command trimming.

## Kelp (`:server`)

`KelpCarLibrary` implements the interface against the existing catalog layer. `mediaId` grammar:

| id | children / behaviour |
| --- | --- |
| `root` | the five areas, in order: Playlists, Artists, Albums, Songs, Mixes |
| `playlists` | saved playlists (cursor-paged, ≤50 per page) |
| `artists` | saved artists |
| `albums` | saved albums (grid hint) |
| `songs` | saved tracks, `-addedAt`, cursor-paged |
| `mixes` | daily / discovery / new-release mixes, grouped |
| `playlists:<id>` | playlist tracks by `itemIndex`, numbered subtitles |
| `albums:<id>` | album tracks, numbered subtitles; the folder itself is also playable |
| `artists:<id>` | sub-folders `Albums`, `Songs` |
| `artists:<id>:albums`, `artists:<id>:tracks` | those folders' contents |
| `mixes:<id>` | mix tracks, numbered subtitles; the folder is also playable |
| `track:<id>` | playable leaf |

`onPlayMediaId` parses the id, resolves the containing context (album → its tracks, playlist → its
tracks, `songs` → the loaded page, mix → its tracks, `track:` → the leaf's context when known, else the
saved-songs page), then calls the same `LightAudioQueueSessions.start` path the phone UI uses, with
`startIndex` at the chosen track. Continuous playback stays queue policy, unchanged.

Registration happens in `KelpBootstrapProvider`, whose `onCreate` already runs in every process start —
a car bind that cold-starts the process is therefore authenticated before the first browse. Signed out,
the root is empty and a log line records why.

## Manifest and resources (`:server`)

```xml
<application>
    <meta-data android:name="com.google.android.gms.car.application"
               android:resource="@xml/automotive_app_desc" />
    <service android:name="com.thelightphone.sdk.audio.LightAudioService"
             android:exported="true"
             tools:replace="android:exported">
        <intent-filter>
            <action android:name="androidx.media3.session.MediaSessionService" />
            <action android:name="android.media.browse.MediaBrowserService" />
        </intent-filter>
    </service>
</application>
```

`res/xml/automotive_app_desc.xml` → `<automotiveApp><uses name="media" /></automotiveApp>`.

Merging is the reason this lives in `:server` at all: the plugin writes the app manifest
(`LightSdkPlugin` rejects a hand-written one), but library manifests still merge, and `:server` already
declares its bootstrap provider and login activity there. Verify the merged result with
`./gradlew :app:processDebugMainManifest` and read the generated manifest before trusting it.

## Why not the alternatives

- **Browse service inside Kelp, session from the SDK.** Needs the SDK to hand out its session token and
  still needs `playFromMediaId` hooks in the SDK, leaving two services to keep in sync for no gain.
- **Second MediaSession owned by Kelp.** Two "playing" sessions on one device: the lock screen, Bluetooth
  and LightOS would pick one of them, and AGENTS.md forbids it. Rejected.
- **Gearslip-native screen (its "Gearslip apps" protocol v1).** Specified upstream but unimplemented, and
  it would put Kelp's UI in someone else's project.

## Verification

- JVM: `mediaId` parse/format, tree builder paging and ordering, blank-query search, signed-out root.
- Instrumented: a `MediaBrowserCompat` client binds the installed APK and asserts a non-empty root, each
  tab's children, one search result, and one `onPlayMediaId` reaching the queue.
- Gearslip on the LP3: log lines `media: connected to Kelp, root=…`, `media: app buttons: …` and a
  browsed album playing; `media: controlling … through its session; its library is not shared` is the
  failure signature to rule out.
- Device: existing screen-off transition bar must still pass, including a queue started from the car.
