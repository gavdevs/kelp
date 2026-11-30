# Roadmap

Owns delivery sequencing for Kelp. A change is only accepted when its scenarios are evidenced on the device;
car scenarios additionally need a Gearslip session and, at a milestone's end, a real drive.

Two release lanes, decided by the owner:

- **Normal releases** carry only behaviour that has been verified on the phone.
- **Pre-releases** carry the car surface until it has been driven with Gearslip. Obtainium should not replace
  a working build with one whose car behaviour is unproven.

## M1 — Like and dislike on the phone (`add-track-feedback`) → normal release

Like/unlike writes to TIDAL My Collection; dislike writes a recommendation block (with undo). Reached from
Kelp's player surface, with honest pending, failed, unknown and limit states. No SDK change, no car surface.
Blocked on TIDAL granting `collection.write` and `w_usr` (+ `recommendations.read`) to the app, one re-consent
for existing users; a refused scope ships that control disabled with the reason stated.

## M2 — Library and buttons in the car (`add-car-library` + `add-car-feedback-controls`) → pre-release

Built: the SDK serves a media library from the single existing session, the plugin's `car-media` capability
exports the service and adds the AA descriptor, Kelp `:server` provides the tree and starts queues from
`mediaId`s. Remaining before a pre-release: the car feedback commands, the Gearslip icon patch, and device
evidence — a `MediaBrowserCompat` harness run, Gearslip's log showing a non-empty tree, screen-off
transitions from a car-started queue, and a drive test.

`add-car-library` is code-complete and gate-green; it is held in this lane, not shipped in the normal release.

## Later (not scheduled)

- Artist- and video-level recommendation blocks.
- "Works with Gearslip" metadata and an upstream PR for the Gearslip icon fallback.
- Bitmap artwork if the car screen proves to need bytes rather than URLs.
- SDK library paging (`page`/`pageSize`) so hosts can paginate natively instead of following a `More` row.
