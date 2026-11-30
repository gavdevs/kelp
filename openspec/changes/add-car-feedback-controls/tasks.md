# Tasks — add-car-feedback-controls (pre-release lane)

Prerequisites: `add-track-feedback` merged (phone writes verified) and `add-car-library` built (exported
session). Gates follow the same JDK/Android SDK setup as the car library work; `:server` tests need Java 21.

## 1. SDK — feedback commands

- [ ] 1.1 `LightAudioQueueSessions.setFeedbackCommands(...)` and `configureFeedbackHandler(...)`, using the
      same registration rules as `configureLibrary`.
- [ ] 1.2 Advertise the commands per controller in `MediaSession.Callback.onConnect`; deliver presses through
      `onCustomCommand` exactly once.
- [ ] 1.3 Trust rules: refuse commands from controllers the tool does not allow, and refuse while signed out.
- [ ] 1.4 Tests: advertisement changes with state; one press → one handler call; refused when signed out.

## 2. Kelp — publish state

- [ ] 2.1 Republish the action set after every successful write, and keep the previous set on failure.
- [ ] 2.2 Map current track state to `LIKE`/`UNLIKE` and `DISLIKE`/`UNDISLIKE`.

## 3. Gearslip — icons

- [ ] 3.1 `car/PlayerParts.kt`: map icon-less custom actions by keyword to heart / heart-outline / thumb-down;
      keep the text fallback for anything unknown.
- [ ] 3.2 Build and run on the LP3; the like button lights when liked and the dislike button is a glyph.

## 4. Verification (car lane)

- [ ] 4.1 Instrumented: `LIKE` advertised, press → write, then `UNLIKE` advertised.
- [ ] 4.2 Gearslip on the phone: like from the car lights the button and survives a track change.
- [ ] 4.3 Car drive test (human): like, dislike, undo.
- [ ] 4.4 Publish as a pre-release only after 4.2 and 4.3 pass.
