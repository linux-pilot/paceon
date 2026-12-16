# Changelog

All notable changes to this project are documented here.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

## [1.1.0] - 2026-12-17

### Added
- Automatic updates from Paceon's GitHub releases (Settings → Updates). "Check for updates" shows a newer
  release and its notes; "Download and install" downloads the APK, checks its size, GitHub's SHA-256 digest,
  package name and version, and hands it to Android's installer. With "Automatic updates" on (the default), a
  daily background job does the same while the phone is idle on Wi-Fi. It never installs while a recording is
  open. The first update asks you to allow "Install unknown apps" for Paceon; on Android 12+ later updates
  install without asking. Updating from 1.0.0 is manual once: 1.0.0 has no updater.
- Release workflow: pushing a `vX.Y.Z` tag builds a signed release APK and publishes it as a GitHub release.

## [1.0.0] - 2026-12-17

First release. The Android APK is attached to the GitHub release.

### Security
- Backend: another user's track no longer carries point times (`PublicTrackPointDto`: lat, lon, alt, segment).
  With the activity's start and elapsed time they told how long, and so how far, the real start and finish lay
  from the first and last visible points; a few activities pinpointed a hidden home.
- Backend: the hidden start/finish circles are also cut around the ends of the track's multi-point segments, so a
  lone stray first or last fix (a cold-start GPS fix, a wrong Wi-Fi position) no longer moves the cut off the real
  start or finish.
- Backend: following and commenting are limited to 30 requests a minute per account (429), so one account can no
  longer flood another's notifications with comments. Counted per account, not per IP, so phones on shared Wi-Fi
  keep separate limits.

### Fixed
- Android: a 400 or 404 from a reverse proxy instead of the Paceon API (e.g. Traefik's "404 page not found" while
  the API container restarts) no longer counts as the server's answer. It cleared queued deletions, so an activity
  deleted on the phone stayed on the server and visible to followers, and parked pending uploads as local-only for
  good. Only the API's own JSON error is final now; anything else is retried like an unreachable server.
- Android: buffered GPS points reach the database within 10 s even when no new fix arrives (a tunnel) or the
  phone clock moved back during a pause; before, they could wait in memory for the next 10 points.
- Android: app start no longer replaces a sync that is queued or running. WorkManager starts the app's process for
  sync retries and the 6-hour sync, so replacing the job there restarted its back-off at 30 s: with the server down,
  the phone retried every few minutes all night instead of backing off.
- Android: when an upload conflicts again after its conflict was resolved (edited on another device meanwhile), the
  activity waits for the next sync instead of failing the run, so the other uploads and the download still happen.
- Backend: the feed selects activities by the owners the caller follows, so it reads only their activities through
  the per-user index instead of scanning every activity on the server (0.3 ms instead of 25 ms with 100k activities).
- Android: elevation gain and loss smooth altitude over 30 seconds instead of five fixes, with a 5 m instead of
  3 m threshold, so slow GPS altitude drift on flat routes no longer counts as climbing. Applies to activities
  saved, imported or synced from now on; stored activities keep their values.

### Changed
- Android: the default map style is OpenFreeMap Positron instead of Liberty. Its near-monochrome base matches
  Paceon's look and keeps the route line the strongest thing on the map. Still OpenStreetMap data with no API key;
  phones on the default switch automatically, and a style URL chosen in Settings is kept.

### Changed (design — "Volt")
- Android: new look. Dark-first ink and paper surfaces with one bright accent (Volt lime by default; Lilac, Mint
  or Peach in Settings → Look), Space Grotesk for headings and numbers, rounded cards and tiles, pill tabs and
  chips. Settings → Look also picks System, Light or Dark regardless of the phone's setting.
- Android: Record moved to the middle of the bottom bar as a raised accent button; tab order is now Home,
  Activities, Record, Analytics, Settings.
- Android: Home leads with a "This week" card (distance, a bar per day, time and climb) above month, pace, year and
  all-time climb tiles and the latest activity. Activity lists, details, calendar, analytics, recording, profile,
  privacy, settings and sign-in use the same cards and stat tiles.

### Changed (structure)
- Android: what an activity measured is one model concept (`MeasuredActivity` in core:model, implemented by the
  database entity and the wire DTO). Which metrics count for a type, "0 m is no measurement" and average speed are
  defined there; tracks store 0 m as no distance through `TrackStats.measuredDistanceM`. Pace-or-speed formatting
  lives in core:common, its labels, the "type · date" line and week starts in core:designsystem.
- Android: shared screen parts (error and loading states, avatars, chips, notices, delete dialogs, gym sets) come
  from core:designsystem; the activity and plan forms share their field helpers. Duplicated string resources that
  Android silently merged across modules exist once.
- Android: maps take the user's map style from one place (set by the app), the map URL rules live in
  `SettingsRepository`, profile photos share one cache that changing one's own photo clears, and sync starts
  explicitly at app start.
- Backend: wire types and tables sit next to their feature (`*/…dto.ts`, `*/…entities.ts`, shared enums in
  `domain.ts`); visibility rules live in `visibility.ts`; every cursor-paged list uses one `keysetPage` helper, and
  page sizes are documented from the same numbers that are enforced.

### Fixed (structure)
- Android: Back from an activity opened on a user's profile reloads that card, as in the feed, so kudos and comments
  given there show. An imported track that never moved is stored without a distance, like a recording, and a
  distance of 0 m is no longer listed as "0.00 km" in the activity list and calendar. Error screens on user profiles
  and remote activities are centred like the others.
- Backend: only `PUT /activities/:id` gets the 50 MB body limit; other requests below it (kudos) keep 100 kB.
  Malformed ids answer with the same 404 body as missing ones, and every 401 has the documented error shape.

### Fixed (audit 10)
- Sign-in: a token refresh that finishes after signing out and back in (possibly as another account) no longer
  overwrites the new session's tokens or signs it out. Before, a slow refresh of account A could leave the app
  showing account B while uploading into A.
- Sync: a refresh that fails for a passing reason (server restart, rate limit) now fails the request like a network
  error. Sync retries with backoff and screens say the server cannot be reached; before, this counted as a 401,
  showed "Your session ended", and stopped sync until the next periodic run (up to 6 h).
- Backend: `/auth/refresh` and `/auth/logout` are no longer rate limited. They take an unguessable token, and the
  limit of 10 per minute per IP made phones sharing an IP (club Wi-Fi, carrier NAT) fail to refresh.
- Import: a GPS spike in a GPX, TCX or FIT file no longer adds distance. A step faster than the activity type's
  plausible speed starts a new segment, as the speed cap does while recording; the original file is kept as it was.
  Before, one point 30 km off added about 60 km and could hold the "Longest" record.

### Fixed (audit 9)
- Statistics: a recording that never moved (one GPS point, e.g. a treadmill run recorded as Run) is saved without
  a distance instead of 0 km, and a distance of 0 no longer counts in average pace and speed. Before, its whole
  time was added to the pace base with no distance, so Home and Analytics showed a slower average pace.
- TCX import: a new lap no longer starts a new segment. Watches write one `Track` per lap, so a run with 1 km
  auto-laps lost the step between laps (distance, moving time and climb) and differed from the same run as FIT.
  A second `Track` within one lap (a pause, as in Paceon's own export) still starts a new segment.
- Backend data export: control characters XML forbids are removed from activity titles in the GPX files, as the
  Android export already did; such a title made the GPX unreadable for every importer, Paceon's included.
- Test for the account-switch guard: signing in as another account resets the sync state once, signing in again
  as the same account does not, and the previous account is remembered across a restart.

### Fixed (audit 8)
- GPS recording: elapsed time ends at the last GPS fix even when Finish is tapped late without pausing.
  The earlier fix only covered process death; a late tap while still recording still counted the wait.
- Sign-in: a refresh whose answer was lost (signal dropped mid-request) no longer signs the user out when
  the phone stays offline for more than 2 minutes. An old refresh token now counts as leaked only once a
  token issued after it was used; until then the server rotates it again and revokes the unused ones.
  If one of those revoked tokens is presented later, the "retry" came from someone holding a stolen old
  token: the whole session is revoked, so a thief can no longer take it over and sign the owner out.
- GPS recording: when location was switched off (or its permission revoked) before Finish, elapsed time keeps the
  recording time instead of ending at the last fix.
- Privacy: changing "Hide start/finish" no longer reveals the real start. The secret shift of the cut circle
  scaled with the radius, so the centres seen before and after a change lay on a line through the real spot and
  pinpointed it. The shift is now 50–100 m whatever the radius (the default 200 m cut is unchanged).

### Fixed (audit 7)
- Privacy: the circles cut out of tracks shown to others (hidden start/finish, privacy zones) are no longer
  centred on the real spot, whose position the first visible points of two runs revealed. Each user and
  zone gets a secret random shift of a quarter to half the radius (backend migration `1766000000000`), and
  the cut grows by the same amount, so nothing inside the radius the user chose is ever shown. The zone
  centres are computed once per request instead of once per track point.
- Data export: an error midway through the zip now breaks the download. Before, the server ended it
  normally and the app saved a truncated zip as if the export had succeeded.
- Import: a file whose track starts in the same second as one already on the device (the same file twice,
  or a Paceon export imported back) is refused instead of doubling totals and appearing twice in feeds.
- GPS recording: a signal gap over 60 s (tunnel, underpass, forest) no longer drops the distance and moving
  time between its two fixes; the straight line counts, as it already did for imported files.
- GPS recording: all track points use the phone clock (from the fix's elapsed-realtime stamp). GPS fixes
  carried satellite time, so with a phone clock minutes off, GPS fixes after a network fix were discarded
  as out of order, and recovery after process death lost recording time.

### Fixed (audit 6)
- Opening a gym workout with a weighted set from the feed no longer crashes: two modules shared the
  string name `gym_set_weighted` with different arguments. One gym set row (design system) replaces both copies.
- Other strings sharing a name across modules now show their own text: the Record screen timer reads
  "Time" (not "Moving time"), profile and social errors no longer ask "Is this a Paceon server?", and the
  data export says "Data exported".
- A distance like `1e306` in the manual activity form no longer turns into Infinity and stops sync for
  every activity; distance, elevation and weight are limited to 1,000,000.
- Imported files are always private, as documented, instead of using the account's default visibility.
- Sign-in, saving or deleting an activity or plan, finishing a recording and activity export keep working
  when the phone rotates mid-request (results reach the new screen instead of the destroyed one).
- The network location provider now runs only while GPS has no recent fix, not for the whole recording.
- Record screen: after a dismissed permission dialog "Allow" stays available next to "Open settings".
- Profile: edited name and bio survive process death; a failed export write says "Export failed" instead of
  "Cannot reach the server"; a wrong password on account deletion still shows after rotation.
- Kudos taps during a running request are ignored, so the server can no longer end up out of step with the button.

### Fixed (audit 5)
- GPS recording: a fix at the last position now resets the jump counter, so GPS spikes alternating
  with normal fixes (e.g. waiting at a traffic light) no longer open a stray one-point segment and drop
  the next real fixes.
- Android sync: signing in to a different account no longer uploads every local activity to it (with
  that account's privacy zones instead of the owner's); activities stay local until edited.
- Backend: at most one verification, reset or "account exists" mail per account and kind every
  5 minutes, so the auth endpoints can no longer mail-bomb an address and burn the SMTP quota.
- Backend: one advisory-lock helper replaces two copies; README status updated to Phase 6.
- Recorder test for resuming a recording when Android restarts the service after killing the app.

### Fixed (audit 4)
- Social screens (activity, profile, lists, notifications, search) leave when the account changes,
  so a tab's saved back stack can no longer show the previous account's data after signing out or in.
- Android sync: an activity the server rejects (400, or 413 from a proxy body limit) is no longer
  re-uploaded with its whole track on every run; editing it or signing in to another account queues it again.
- Manual activity and planned workout forms keep typed text when Android kills the app in the background.
- Profile leaves the screen when the session ended while Privacy or a followers list covered it.
- The remote activity map no longer reloads while scrolling comments; feed cards update after kudos
  or comments in the detail screen; text typed while a comment is sending is kept; a changed own
  profile photo shows at once.
- One shared error-to-message mapping (core:data) and one activity stat row (design system) replace
  drifted copies; `weekStart` is shared by calendar and analytics; unused API error constants removed.

### Fixed (audit 3)
- Record screen no longer crashes when an interrupted recording is restored after the clock moved
  backwards (reboot, network time correction).
- Backend: `REGISTRATION_OPEN=false` closes sign-ups (403 `REGISTRATION_CLOSED`, shown by the app).
- Track imports and uploads are limited to 300 000 points (was 500 000), so every importable track
  fits the server's 50 MB upload limit instead of failing with 413 and being re-sent on every sync.
- Android: signing in no longer keeps a stale "previous account", which could later mark every
  activity for a full re-upload after a Keystore reset.
- Recorder test for start, pause, resume and finish (flush on pause, new segment after resume).

### Fixed (audit 2)
- Android sync: an activity the server refuses as too large (413, e.g. a reverse proxy body limit)
  stays marked for upload and no longer stops the run, so the other activities and the pull still sync.
- Backend: registering with an email that already has an account answers like a new sign-up and
  mails the owner instead (`EMAIL_TAKEN` is gone), so sign-up no longer reveals who has an account.
- Record screen: the GPS status no longer flickers between "Searching" and "Poor"/"network" while
  only inaccurate fixes arrive; "Searching" now means no fix at all for 10 s.
- Recording keeps the live route as stored batches (one list copy per flush instead of per fix);
  the position dot still follows every accepted fix.
- Removed the best-effort backfill (only pre-release databases needed it) and the single-use
  `SessionProvider` interface; `BackTopBar`, the back arrow and the delete icon live only in the
  design system.

### Fixed (audit)
- Backend: activity uploads with an expired access token answered 413 instead of 401, so the app
  never refreshed its token and large recorded tracks never synced. Mail is sent without blocking
  the request; SMTP with a user requires STARTTLS; expired refresh tokens are pruned; unverified
  accounts older than 24 h release their email and username and are hidden from search; a
  password reset verifies the email; the data export includes `photo.jpg`; a repeated `token`
  query parameter answers 400 instead of 500; a follow racing an unfollow no longer answers 500.
- Android: GPS points being written when recording pauses or finishes are no longer lost; Record
  asks for the notification permission (Android 13+) on Start when location was granted elsewhere;
  a manual distance of 0 is stored as no distance (it skewed average pace); a manual start time
  cannot be in the future; retry after a failed refresh reloads the first page of social lists;
  answering a follow request twice no longer shows an error; a typed map style URL survives
  rotation; the live route map redraws a growing route at most every 5 s, off the main thread.
- `SyncEngineTest` now runs in the emulator CI job; FIT compressed timestamps have a test. Shared
  `Section`, `BackTopBar`, `formatDateTime` and `formatWeight` replace per-feature copies.

### Added (Phase 6 — social)
- Backend: follows with requests for non-public profiles (accept, decline, remove follower;
  switching to PUBLIC accepts pending requests), user search, activity feed with keyset pagination,
  kudos, comments, in-app notifications (unread count, read all; undoing an action removes its
  notification). Followers-only activities and profiles now open to accepted followers, enforced in
  SQL for every list. `GET /users/{id}` returns follow status and counts; `GET /users/{id}/activities`
  returns feed items. Data export adds `social.json`; account deletion and activity tombstones remove
  follows, kudos, comments and notifications. New migration `Social1765000000000`.
- Android: Home has "Overview | Feed" tabs; the feed (pull to refresh, endless scrolling) shows
  activity cards with kudos and comment counts. New `feature:social` module: activity details as the
  server shows them (filtered route map, kudos, comments with delete), user profiles with
  follow / requested / following states, follower and following lists (remove a follower), people
  search, follow requests (accept, decline) and notifications. Home's top bar gets search and a
  notifications badge (unread count polled every 60 s while Home is visible). The own profile shows
  follower counts and opens follow requests. Social data is online only; `SocialRepository` in
  `core:data` caches profile photos in memory per account.

### Added (Phase 5 — backend + accounts)
- `backend/`: optional self-hostable server (NestJS, TypeORM, PostgreSQL + PostGIS, Docker
  Compose for amd64 and arm64): registration with email verification, login with rotating refresh
  tokens, password reset, profiles with photo, privacy settings and zones, activity sync API with
  versions and tombstones, account deletion, data export (zip with JSON + GPX), OpenAPI at
  `/api/docs` and `docs/openapi.json`. Contract in `docs/API.md`; unit and e2e tests; CI workflow.
- Server-side privacy: private and followers-only activities are never returned to other users;
  tracks shown to others lose the start/finish radius and privacy-zone points (PostGIS).
- Android: sign in / register / forgot password (server address chosen by the user), profile and
  privacy screens, sync status and "Sync now", sign out, account deletion, data export.
- Android sync (WorkManager): dirty activities upload with their track, server changes are pulled
  page by page, conflicts go to the newer edit, deletions propagate; Room v6 (`remote_version`,
  `dirty`, `pending_deletion`). New activities use the account's default visibility.
- Tokens are stored encrypted with a Keystore AES-GCM key; access tokens refresh automatically.
- Android 17 local network permission is requested before signing in to a server on the LAN.

### Fixed (Phase 5 audit)
- Backend: only authenticated activity uploads get the 50 MB, uncompressed body parser (an anonymous
  gzip body could exhaust memory); `TRUST_PROXY=1` by default behind the required reverse proxy;
  upper bounds on times and numbers (an out-of-range time broke data export); the placeholder JWT
  secret is refused; account deletion is rate limited; refresh-token rotation and revocation are
  serialized per token family.
- Android sync: deleted activities no longer come back (every deletion is queued, also across
  sign-out); one rejected activity no longer blocks all later syncs; a cold-started background sync
  waits for the stored session; "Sync now" replaces a run waiting in backoff; a late token refresh
  after sign-out is discarded; sign-out completes even when its screen closes; the account-switch
  reset still works after the Keystore key is lost.

### Fixed (Phase 5 re-audit)
- An activity whose time zone id this device does not know (synced from a device with a newer tz
  database, or sent by another client) no longer crashes Home, Analytics, the calendar and the
  activity screens; it is shown in the device's zone.
- Titles, descriptions and exercise names are capped at the server's limits (1000, 50 000, 200
  characters); a longer text, e.g. a long GPX track name, made the activity fail to sync forever.
- Signing out and back in to the same account no longer re-uploads every activity with its track;
  only signing in to a different account marks local activities for upload.
- An activity the server refuses as another account's (404) is no longer re-uploaded with its track
  on every sync; it stays on the device.
- A refresh token presented again within 2 minutes of its rotation (a retry whose answer was lost
  on a flaky connection) rotates again instead of signing the user out everywhere.

### Added (Phase 4 — completion)
- Training calendar (Activities → calendar icon): month and week views, activities and planned
  workouts per day, training volume and "planned done" for the visible range.
- Planned workouts: type, title, date, target distance and duration, notes; done when an activity
  of the same type starts that day, missed after the day. Room v5 `planned_workout` table.
- TCX and FIT import and export next to GPX; the format is detected from the file content and the
  original file is kept. FIT is read and written by Paceon's own implementation.

### Added (Phase 4 — analytics)
- Home dashboard: this week / month / year totals, all-time totals (activities, distance, moving
  time, elevation gain) and average pace or speed per activity type.
- Analytics screen per activity type: weekly (12), monthly (12) and yearly (5) bar charts of
  distance, time, elevation, activity count and pace/speed; tap a bar for that period's statistics.
- Personal records from GPS tracks: longest distance, most elevation gain, max speed, and fastest
  1 km, 5 km, 10 km, half marathon and marathon; each record opens its activity.
- Room v4 `best_effort` table (auto-migration), filled when a track is saved.

### Added
- Network location fallback while GPS has no fix (Record screen shows "network location");
  network fixes pass the same 20 m accuracy filter before they are recorded.

### Fixed
- Recording commands (start, pause, resume, finish) run one at a time: resuming while a finish
  was saving could hide the saved activity from history and leave GPS running.
- Elapsed time of a recorded activity ends at its last GPS fix (as for imports), not when Finish
  is tapped; a late tap or an overnight process death no longer inflates it.
- Track points from a failed database write can no longer leak into the next recording.
- When Android refuses to restart recording in the background, a notification says so.
- Cleartext HTTP is disabled app-wide (map tiles on Android 8 included).
- Analytics no longer offers personal records for gym workouts, which can never set one.
- CI fails when an exported Room schema is not committed (it broke the database tests once).

### Added (Phase 3 — GPS recording)
- GPS recording (run, ride, walk, hike) with the platform `LocationManager`: start, pause,
  resume, finish (save or discard), live time/distance/pace or speed, GPS status, live route map.
- Location foreground service with a persistent notification (pause/resume/finish); recording
  continues with the screen locked. No background-location permission.
- Point pipeline: accuracy filter, monotonic timestamps, jitter filter, per-type speed cap, new
  segment after pause, signal gaps over 60 s or a persistent position jump.
- Incremental persistence (Room v3 `recording_session`, batched track points) and recovery after
  process death: resumed when the system restarts the service, otherwise offered as paused.
- MapLibre maps (`core:maps`): live map while recording, route map on activity details;
  configurable style URL (default OpenFreeMap).
- Settings screen: map style URL (HTTPS only), GPS interval (Auto / 1 s / 2 s / 5 s).

### Added (Phase 2 — local activity management)
- Per-activity-type metric table: only statistics a type can report reliably are shown.
- `core:common` statistics engine: haversine distance, moving time, max speed (10 s window),
  elevation gain/loss with smoothing and hysteresis; pace/speed/duration formatting.
- GPX 1.0/1.1 import with validation (coordinates, timestamps, size, point count, no DOCTYPE)
  and GPX 1.1 export; the imported file is kept unchanged on the device.
- Manual activities and gym workouts (exercises, sets, reps, weight, notes); edit and delete.
- Activity history and detail screens (`feature:activities`).
- Room database v2 (auto-migration): `gym_set` table, `activity.original_file`, nullable
  `track_point.h_accuracy`; migration and DAO instrumented tests.

### Added
- Android project foundation: Gradle wrapper, version catalog, convention plugins (`build-logic`).
- Modules `app`, `core:designsystem`, `core:model`, `core:database`.
- Monochrome Material 3 theme following the system light/dark setting; adaptive app icon.
- Bottom navigation shell: Home, Record, Activities, Analytics, Settings (empty states).
- Room database v1 (`activity`, `track_point`) with exported schema and instrumented DAO test.
- GitHub Actions CI: lint, unit tests, debug build; Room instrumented tests on an emulator when
  database code changes.
- GPL-3.0 license, contributing guide, code of conduct, security policy.
