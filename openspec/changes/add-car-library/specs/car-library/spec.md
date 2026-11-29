# Car Library Spec Delta

## Purpose

Make the installed Kelp app visible to a car host as a media app, and let that host browse the TIDAL
collection Kelp already shows on the phone. Verified against Gearslip's documented media contract
(`docs/BUILDING_APPS.md` in the Gearslip repo) and its discovery code (`media/MediaCatalog.kt`).

## ADDED Requirements

### Requirement: Car media declaration

The APK SHALL export a service answering `android.media.browse.MediaBrowserService` and SHALL declare
the `com.google.android.gms.car.application` meta-data whose descriptor names `media`. Both SHALL be
present in the merged manifest; either one alone SHALL NOT be treated as sufficient for listing.

#### Scenario: Host lists Kelp

- **WHEN** a car host queries services handling `android.media.browse.MediaBrowserService`
- **THEN** Kelp appears once, labelled with its application label, and its descriptor names `media`

#### Scenario: Declarations merged, not duplicated

- **WHEN** the merged manifest is inspected for the SDK audio service
- **THEN** it is exported, keeps the media3 session action, and gains exactly one legacy browse action

### Requirement: Root tree

The library SHALL expose a root whose children are, in order, Playlists, Artists, Albums, Songs and
Mixes, each browsable. A host subscribing to the root SHALL receive those children without a network
call beyond what the catalog layer already performs for the screen.

#### Scenario: Root

- **WHEN** a host subscribes to the root id
- **THEN** five browsable children arrive in the stated order with human-readable titles

### Requirement: Collection folders and track lists

Each collection folder SHALL list its saved items newest-first where the catalog provides an ordering
(`-addedAt` for albums and songs, name for artists, catalog order for playlists). Album, playlist and
mix folders SHALL list tracks in their native order with a numbered subtitle, and SHALL also be
playable as a whole.

#### Scenario: Playlist opened

- **WHEN** a host opens a playlist folder
- **THEN** its tracks are listed in playlist order as playable leaves with `n` numbering

#### Scenario: Artist opened

- **WHEN** a host opens an artist folder
- **THEN** two browsable children, Albums and Songs, are offered

### Requirement: Paging

Every folder SHALL return at most 50 children per request and SHALL fetch the next catalog page when a
host reaches the end of what has been loaded, rather than silently truncating a collection.

#### Scenario: Large saved-songs collection

- **WHEN** the user's saved songs exceed one catalog page
- **THEN** reaching the end of the delivered children causes the next page to be fetched and appended

### Requirement: Library search

The service SHALL answer host search queries with catalog results as playable or browsable items, in
TIDAL relevance order, and SHALL return an empty result for a blank query without a network call.

#### Scenario: Search hit

- **WHEN** a host searches for a term the catalog matches
- **THEN** results arrive as items that play on selection

#### Scenario: Search failure

- **WHEN** the catalog call fails
- **THEN** the search fails rather than returning results for a different query

### Requirement: Honest empty states

With no authenticated TIDAL session, or when a folder's fetch fails, the service SHALL answer with an
empty child list and log the reason. It SHALL NOT fabricate items, and it SHALL NOT let an exception
reach the host binder.

#### Scenario: Signed out

- **WHEN** the root is subscribed with no valid session
- **THEN** the child list is empty and a reason is logged once per connection

#### Scenario: Folder fetch fails

- **WHEN** a collection fetch throws
- **THEN** the host receives an empty or partial list and the failure is logged without credentials
