# Car Feedback Controls Spec Delta

## Purpose

Expose like and dislike to a car host through the media session's custom actions, in the shape hosts
already understand, and keep the host's view truthful after every write.

## ADDED Requirements

### Requirement: Feedback commands are advertised

The session SHALL advertise like and dislike actions to connected controllers, and SHALL express each
action's current state through the command identity itself: `LIKE` while the track is not liked,
`UNLIKE` while it is; likewise `DISLIKE` and `UNDISLIKE`.

#### Scenario: Unliked track

- **WHEN** a host reads the session's custom actions for a track that is not liked
- **THEN** it sees `LIKE` and `DISLIKE` (or their undisliked counterpart) and no `UNLIKE`

#### Scenario: Liked track

- **WHEN** the track is liked
- **THEN** the session publishes `UNLIKE` in place of `LIKE`

### Requirement: Presses reach the tool once

A press of a feedback action SHALL invoke the tool's handler exactly once per press and SHALL perform the
same operation, with the same error handling, as the on-device control.

#### Scenario: Like from the car

- **WHEN** the driver presses the like action
- **THEN** the like is written to TIDAL once, and the phone's control and the list state agree afterwards

### Requirement: State is republished after a write

After a successful feedback write the session SHALL republish its actions so the host shows the new state
without waiting for the next track.

#### Scenario: Button lights immediately

- **WHEN** a like succeeds
- **THEN** the host's next render shows the liked state on the same track

#### Scenario: Write fails

- **WHEN** the write fails
- **THEN** the session keeps the previous action set and the host shows no false success

### Requirement: Only trusted controllers may write

Feedback commands SHALL be accepted only from controllers the app allows, and SHALL be refused while
signed out.

#### Scenario: Foreign controller

- **WHEN** a controller the app does not allow sends a feedback command
- **THEN** the command is refused and nothing is written to TIDAL

#### Scenario: Signed out

- **WHEN** any controller sends a feedback command with no session
- **THEN** the command is refused
