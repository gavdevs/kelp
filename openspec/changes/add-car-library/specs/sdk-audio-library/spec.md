# SDK Audio Library Spec Delta

## Purpose

Define the SDK-side contract a tool implements to give its single audio session a browsable library, and
the guarantee that a tool which does not implement it sees no behavioural change. Applies to the
`gavdevs/light-sdk` fork's `:sdk:client` module.

## ADDED Requirements

### Requirement: Opt-in library provider

The SDK SHALL accept a library provider registered before the first session starts, mirroring the
existing streaming-resolver registration. Registration SHALL be idempotent for the same instance and
SHALL fail loudly when a different provider is registered after one is already set.

#### Scenario: Provider registered

- **WHEN** a tool registers a provider and a car host subscribes to the library root
- **THEN** the SDK serves the provider's root children, children, search results and play commands

#### Scenario: No provider

- **WHEN** a tool never registers a provider
- **THEN** the root is empty, playback, notification, session extras and per-usage command rules are
  byte-for-byte the behaviour of the current release

### Requirement: Library served from the existing session

The audio service SHALL serve the library from the same session that owns playback. It SHALL NOT create a
second session, player, service or notification for browsing.

#### Scenario: One session on the device

- **WHEN** a host browses and plays while the phone UI is open
- **THEN** one media session exists for the app and it is the one both surfaces control

### Requirement: Provider isolation

Provider calls SHALL run off the main thread, SHALL be marshalled back by the SDK, and SHALL NOT be able
to crash the service: an exception yields an empty result and a logged line.

#### Scenario: Provider throws

- **WHEN** the provider throws while answering children
- **THEN** the host receives an empty list, the service stays alive, and the exception is logged once

#### Scenario: Slow provider

- **WHEN** a provider takes longer than a host's own timeout to answer
- **THEN** the SDK does not deadlock the session or the audio thread; the host's timeout governs the
  user-visible failure

### Requirement: Layout hints and artwork URI

The SDK SHALL translate an item's grid flag and group title into browse layout extras, and SHALL publish
a provided artwork URI on the played media item without downloading image bytes.

#### Scenario: Grid folder

- **WHEN** a provider marks a folder's children as grid and gives a group title
- **THEN** the emitted media items carry the corresponding browse hints

#### Scenario: Artwork URI

- **WHEN** queue metadata carries an artwork URI
- **THEN** the session publishes that URI and no bitmap

### Requirement: Unsupported commands are refused, not ignored

With no provider registered, a `playFromMediaId` request SHALL be refused as unsupported rather than
silently accepted.

#### Scenario: Play by id without a library

- **WHEN** a controller sends `playFromMediaId` and no provider is registered
- **THEN** the request is refused and nothing starts playing
