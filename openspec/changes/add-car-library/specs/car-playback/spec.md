# Car Playback Spec Delta

## Purpose

Let a car host start playback from anything it can browse, in that item's own context, without
introducing a second player, session or notification. Metadata the host displays comes from the same
session the phone and LightOS already use.

## ADDED Requirements

### Requirement: Play by media id

The service SHALL start playback for a browsed `mediaId` when a host calls `playFromMediaId`. A track id
SHALL start its containing context (album, playlist, artist songs, mix or the loaded songs page) at that
track; a container id SHALL start that container from its first track.

#### Scenario: Album track tapped

- **WHEN** a host calls `playFromMediaId("track:<id>")` inside an opened album
- **THEN** an SDK-owned queue of that album starts at that track and audio begins

#### Scenario: Whole album played

- **WHEN** a host calls `playFromMediaId("albums:<id>")`
- **THEN** the album's tracks start from the first track

#### Scenario: Unknown id

- **WHEN** a host calls `playFromMediaId` with an id that is not in the grammar
- **THEN** nothing plays, the command is refused, and the refusal is logged without a crash

### Requirement: Single queue and session

Playback started from the car SHALL use the SDK's existing queue and media session. The change SHALL NOT
create another player, media session, foreground service or notification.

#### Scenario: Car-started queue behaves like a phone-started one

- **WHEN** playback is started from the car and the app's UI is then closed
- **THEN** playback continues, track transitions and continuous playback still apply, and system
  transport controls drive the same queue

### Requirement: Published metadata

The session SHALL publish title, artist, album, duration and — when the catalog provides one — an
artwork URI for the current track. It SHALL NOT decode artwork bytes for the session.

#### Scenario: Now playing on the host

- **WHEN** a track with cover art plays
- **THEN** the host receives title, artist, album, duration and an artwork URI, and renders its own
  now-playing panel from them

#### Scenario: Track without artwork

- **WHEN** a track has no cover
- **THEN** the host receives no artwork URI and the track still plays and displays

### Requirement: Persistent state on browse

Browsing SHALL NOT disturb playback. Opening folders, paging and searching SHALL leave the current queue,
position and playback state untouched.

#### Scenario: Browse while playing

- **WHEN** the user browses folders and searches while a track plays
- **THEN** the track keeps playing at the correct position and the session state is unchanged
