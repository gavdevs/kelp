# Track Feedback Spec Delta

## Purpose

Let a listener record what they think of a track while it plays, using TIDAL's own storage: My Collection
for like, recommendation blocks for dislike. Both are TIDAL operations, not local bookkeeping, and both
are reversible.

## ADDED Requirements

### Requirement: Like writes to My Collection

A like SHALL add the track to the user's TIDAL collection through the collection-tracks relationship, and
an unlike SHALL remove it. The control SHALL show the new state only once TIDAL has accepted the write, or
report the failure and restore the previous state.

#### Scenario: Like a playing track

- **WHEN** the user likes the track that is playing
- **THEN** the track is added to My Collection and the control shows the liked state

#### Scenario: Unlike

- **WHEN** the user likes an already-liked track
- **THEN** it is removed from My Collection and the control returns to the unliked state

#### Scenario: Write rejected

- **WHEN** TIDAL rejects the write with 401, 403, 429 or a server error
- **THEN** the control returns to its previous state and the failure is stated in user-safe terms; a 403
  is not retried

### Requirement: Dislike writes a recommendation block

A dislike SHALL add the track to the user's TIDAL recommendation blocks, and disliking again SHALL remove
it. Dislike SHALL advance playback to the next track.

#### Scenario: Dislike a playing track

- **WHEN** the user dislikes the track that is playing
- **THEN** the block is written, the control shows the disliked state, and playback moves to the next track

#### Scenario: Undo a dislike

- **WHEN** the user dislikes a track that is already blocked
- **THEN** the block is removed and the control returns to its unblocked state

#### Scenario: Block limit reached

- **WHEN** TIDAL answers with the block-limit error
- **THEN** the user is told the limit is reached, the control is unchanged, and nothing is retried

### Requirement: Like and dislike are independent

The two states SHALL be tracked and shown separately. Liking a disliked track SHALL NOT unblock it, and
disliking a liked track SHALL NOT remove it from the collection.

#### Scenario: Both states at once

- **WHEN** a track is disliked and then liked
- **THEN** it is blocked from recommendations and present in My Collection, shown as two controls

### Requirement: Unknown state is not guessed

When neither a cached set nor a targeted lookup can establish like or dislike state, the control SHALL show
an unknown state and SHALL NOT present the track as unliked or unblocked.

#### Scenario: Cold state

- **WHEN** the control is first shown for a track whose state has not been read
- **THEN** it renders as unknown until the state is known, and a press resolves the true state first

### Requirement: Honest failure and permission states

Where a TIDAL scope the operation needs is not granted, the corresponding control SHALL be shown disabled
with the reason available in settings, instead of accepting presses that cannot succeed.

#### Scenario: Missing write scope

- **WHEN** the app holds no scope to write feedback
- **THEN** both controls are disabled and settings names the missing permission

### Requirement: No credential or list persistence

Track lists cached for state SHALL live in memory only, SHALL be cleared on sign-out, and SHALL NOT be
persisted alongside credentials.

#### Scenario: Sign out

- **WHEN** the user signs out
- **THEN** cached liked and blocked sets are discarded and no feedback state is shown
