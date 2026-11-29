# Roadmap

Owns delivery sequencing for Kelp. A change is only accepted when its scenarios are evidenced on
the device; car scenarios additionally need a Gearslip session and, at a milestone's end, a real
drive.

## M1 — Library on the car screen (`add-car-library`)

Gearslip lists Kelp as a media app, browses Playlists / Artists / Albums / Songs / Mixes, searches
the library, and starts playback from any browsed item. Requires the Light SDK fork to serve a
media library from the existing single session, and Kelp `:server` to provide the tree and start
queues from `mediaId`s. No TIDAL scope changes.

## M2 — Like and dislike (`add-track-feedback`)

Like/unlike writes to TIDAL My Collection; dislike writes a TIDAL recommendation block (with undo);
both reachable from Kelp's Now Playing and from Gearslip's button row. Depends on M1 for the car
surface and on TIDAL granting `collection.write` and `w_usr` to the app; if a scope is refused the
affected half ships disabled with an explanatory settings row.

## Later (not scheduled)

- Artist- and video-level recommendation blocks.
- "Works with Gearslip" metadata and an upstream PR for the Gearslip icon fallback.
- Promoting the car-media declaration into a Light SDK `car-media` capability so other audio tools
  can opt in without hand-patching their manifests.
- Bitmap artwork if the car screen proves to need bytes rather than URLs.
