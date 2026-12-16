# Paceon API v1

REST + JSON (camelCase), served by `backend/` (NestJS). The generated OpenAPI document is served at
`/api/docs` and committed as `docs/openapi.json`. Times are epoch milliseconds UTC; units are SI.
Enums use the Android names: `ActivityType` (RUN, RIDE, WALK, HIKE, SWIM, INDOOR_RUN, INDOOR_RIDE,
GYM, CUSTOM), `Visibility` (PUBLIC, FOLLOWERS, PRIVATE), `ActivitySource` (RECORDED, MANUAL, IMPORTED).

Errors use Nest's shape plus a machine-readable `code`:
`{ "statusCode": 409, "error": "Conflict", "message": "…", "code": "USERNAME_TAKEN" }`.
Codes: `USERNAME_TAKEN`, `REGISTRATION_CLOSED`, `INVALID_CREDENTIALS`, `EMAIL_NOT_VERIFIED`, `INVALID_TOKEN`,
`VERSION_CONFLICT`, `ACTIVITY_DELETED`, `VALIDATION_FAILED`.

## Authentication

Email + password (argon2id). Access token: JWT, 15 min. Refresh token: opaque random 256 bit,
stored hashed, rotated on every use. A rotated token presented again within 2 min of its rotation
rotates again (a retry whose answer was lost). Later, it rotates again only while no token issued
after it was ever used (the answer was lost and the phone stayed offline); those unused later tokens
are revoked. Once a later token was used, it counts as leaked and revokes the whole session (token
family). So does presenting one of those revoked, never-used later tokens: the client whose answer was
lost never had it, so the "retry" was someone else holding the old token. Auth endpoints (except `/auth/refresh` and `/auth/logout`) and `DELETE /me` are rate limited (10 requests/min/IP, 429). Following and commenting, which notify
someone else, are limited to 30 requests/min per account (429). Everything except `/auth/*` needs
`Authorization: Bearer <accessToken>`.

| Method | Path | Body | Result |
|---|---|---|---|
| POST | `/api/v1/auth/register` | `{email, username, password}` | 201 `{}`; sends a verification mail. A registered email answers the same 201 (no account enumeration) and its owner gets an "account already exists" mail instead; nothing is created. 409 `USERNAME_TAKEN` (an unverified account older than 24 h no longer holds its email or username; it is deleted). 403 `REGISTRATION_CLOSED` while the server sets `REGISTRATION_OPEN=false` |
| GET | `/api/v1/auth/verify-email?token=` | — | HTML page (verified / link expired) |
| POST | `/api/v1/auth/verify-email/resend` | `{email}` | 202 always (no account enumeration) |
| POST | `/api/v1/auth/login` | `{email, password}` | 200 `TokenPair`; 401 `INVALID_CREDENTIALS`; 403 `EMAIL_NOT_VERIFIED` |
| POST | `/api/v1/auth/refresh` | `{refreshToken}` | 200 `TokenPair`; 401 `INVALID_TOKEN` |
| POST | `/api/v1/auth/logout` | `{refreshToken}` | 204 |
| POST | `/api/v1/auth/password-reset` | `{email}` | 202 always; mails a link |
| GET/POST | `/api/v1/auth/password-reset?token=` | form `password` | HTML form / result; a reset revokes all sessions and marks the email verified |

`TokenPair = {accessToken, refreshToken, accessExpiresAt}`.
Validation: `username` `^[a-z0-9_]{3,30}$`, `password` 10–128 characters, email ≤ 254.
Mail links point to `${PUBLIC_BASE_URL}`; verification links live 24 h, reset links 1 h.
Each account gets at most one mail per kind (verification, reset, "account already exists") per 5 minutes;
a request inside that window answers the same but sends nothing, and the previous link stays valid.

## Account and profile

`Me = {id, email, username, displayName, bio, hasPhoto, profileVisibility, defaultActivityVisibility, hideStartFinishM, createdAt}`

| Method | Path | Body | Result |
|---|---|---|---|
| GET | `/api/v1/me` | — | `Me` |
| PATCH | `/api/v1/me` | any of `{username, displayName (≤50), bio (≤300), profileVisibility, defaultActivityVisibility, hideStartFinishM (0–1000)}` | `Me`; 409 `USERNAME_TAKEN` |
| PUT | `/api/v1/me/photo` | raw `image/jpeg`, ≤ 1 MB | 204 |
| DELETE | `/api/v1/me/photo` | — | 204 |
| DELETE | `/api/v1/me` | `{password}` | 204; deletes the account and all its data; 401 `INVALID_CREDENTIALS` |
| GET | `/api/v1/me/export` | — | `application/zip`: `account.json` (Me + privacy zones), `activities.json` (all activities with gym sets), `photo.jpg` (when set), `gpx/<activityId>.gpx` (raw tracks). Streamed: an error midway breaks the connection, so a download that ends normally is complete |
| GET | `/api/v1/me/privacy-zones` | — | `[PrivacyZone]` |
| POST | `/api/v1/me/privacy-zones` | `{lat, lon, radiusM (100–2000)}` | `PrivacyZone` (at most 10 per user) |
| DELETE | `/api/v1/me/privacy-zones/{id}` | — | 204 |
| GET | `/api/v1/users/{userId}` | — | `PublicUser` (see Social) |
| GET | `/api/v1/users/{userId}/photo` | — | `image/jpeg`; 404 when absent or not visible |
| GET | `/api/v1/users/{userId}/activities?cursor=&limit=` | — | `{items: [FeedItem], nextCursor}`, newest first, only activities visible to the caller; empty when the profile is not visible |

`PrivacyZone = {id, lat, lon, radiusM}`.

## Privacy rules (enforced by the server, never by clients)

"Follower" below always means an accepted follow (Social); pending requests grant nothing.

- Profile: visible to its owner; a `PUBLIC` profile to every signed-in user; a `FOLLOWERS`
  profile to its followers; a `PRIVATE` profile to nobody else. A profile that is not visible
  hides its details (display name, bio, photo, counts) and all its activities.
- Activity, for a non-owner whose profile view is allowed: `PUBLIC` is visible; `FOLLOWERS` is
  visible to followers of the owner; `PRIVATE` never.
- An activity that is not visible answers 404, exactly like a missing one; so do its track, kudos
  and comments. Feed, profile lists and notifications apply the same rules.
- Tracks for non-owners are filtered before they leave the API: points within the owner's
  `hideStartFinishM` of the first and of the last point are removed (and of the first and last point
  of the segments with more than one point, so a lone stray fix at either end cannot move the cut),
  points inside any of the owner's privacy zones are removed (PostGIS `ST_DWithin`), and the time,
  accuracy and speed fields are dropped (`PublicTrackPointDto`). Point times would undo the cut: with
  `startTime` and `elapsedTimeS` they tell how long, and so how far, the real start and finish lie
  from the first and last visible points.
  Each of these circles is centred off the real spot by a secret random shift, so the cut edge does not
  reveal the spot, and grows by that shift, so the circle the user chose is always fully removed. A
  zone's shift is a quarter to half its radius (per zone). The start/finish shift is per user, 50–100 m
  whatever `hideStartFinishM` is: a shift that scaled with the setting would move the centre along a line
  through the real spot when it changes. Owners always get their raw track.

## Activities and synchronization

The client generates activity ids (UUID); the server never invents ids, so retries are idempotent.

```text
ActivityDto     = {id, type, title, description, startTime, zoneId, distanceM?, movingTimeS, elapsedTimeS,
                   elevGainM?, elevLossM?, maxSpeedMps?, visibility, source, gymSets: [GymSetDto], updatedAt}
GymSetDto       = {setIndex, exercise, reps, weightKg?}
TrackPointDto   = {time, lat, lon, alt?, hAccuracy?, vAccuracy?, speed?, segment}
PublicTrackPointDto = {lat, lon, alt?, segment}   (another user's track)
RemoteActivity  = {id, version, deleted, hasTrack, activity: ActivityDto?}   (activity is null when deleted)
```

`updatedAt` is the client's time of the last edit and decides conflicts (last writer wins).
`version` is the server's revision counter of that activity.

| Method | Path | Body | Result |
|---|---|---|---|
| PUT | `/api/v1/activities/{id}` | `{activity: ActivityDto, baseVersion: number?, points: [TrackPointDto]?}` | 200 `{id, version}` |
| DELETE | `/api/v1/activities/{id}` | — | 204, idempotent (keeps a tombstone; deleting it again is 204); 404 for an unknown id |
| GET | `/api/v1/activities/{id}` | — | `ActivityDto` (owner or visible) else 404 |
| GET | `/api/v1/activities/{id}/track` | — | `[TrackPointDto]` (raw) for the owner, `[PublicTrackPointDto]` (filtered) for others, 404 when not visible |
| GET | `/api/v1/sync/changes?cursor=&limit=` | — | `{items: [RemoteActivity], nextCursor, hasMore}`: the caller's own activities changed after `cursor`, oldest change first; `limit` ≤ 500 (default 200); no cursor = everything |

PUT rules:
- Unknown id → created with version 1. `points` are stored when given (validated like an import:
  coordinates in range, times present and not backwards, ≤ 300 000 points; request body ≤ 50 MB,
  uncompressed, accepted only with a valid access token — a PUT without one answers 401 before the
  body is read, so clients refresh and retry; other requests are limited to 100 kB).
  Times (`startTime`, `updatedAt`, point `time`) are ≤ 8.64e15; `setIndex`, `reps`, `segment` ≤ 2³¹−1;
  `hAccuracy`, `vAccuracy`, `speed` are finite, 0–3.4e38; out-of-range values → 400 `VALIDATION_FAILED`.
- Known id of the caller and `baseVersion == version` → metadata and gym sets replaced, version + 1.
  A stored track is immutable: `points` are ignored once a track exists, stored if none yet.
- Known id and `baseVersion` missing or different → 409 `VERSION_CONFLICT` with
  `{code, server: RemoteActivity}`; the client resolves by `updatedAt` (newer wins): if its copy is
  newer it repeats the PUT with `baseVersion = server.version`, otherwise it takes the server copy.
- Id deleted by its owner → 410 `ACTIVITY_DELETED`. Id owned by someone else → 404.
- A retry whose content equals the server copy answers 200 with the current version even when
  `baseVersion` is missing or stale (no needless conflict). A path id that differs from
  `activity.id` is 400 `VALIDATION_FAILED`; a malformed UUID is 404.

## Social (Phase 6)

```text
UserSummary  = {id, username, displayName, hasPhoto}   (displayName "" and hasPhoto false when the profile is not visible to the caller)
PublicUser   = {id, username, restricted, followStatus, followsYou,
                displayName?, bio?, hasPhoto?, followerCount?, followingCount?}   (the optional fields only when restricted is false)
FollowStatus = NONE | PENDING | ACCEPTED           (the caller's follow of that user; NONE for the caller themself)
FeedItem     = {activity: ActivityDto, owner: UserSummary, hasTrack, kudosCount, commentCount, kudoed}
Comment      = {id, activityId, author: UserSummary, text, createdAt, canDelete}
Notification = {id, type, actor: UserSummary, activityId?, createdAt, read}
               type: FOLLOW | FOLLOW_REQUEST | FOLLOW_ACCEPTED | KUDOS | COMMENT
Page<T>      = {items: [T], nextCursor}            (nextCursor null on the last page; cursors are opaque)
```

`followsYou` is true when that user is a follower of the caller. `kudoed` is true when the caller
gave kudos. `canDelete` is true for the comment's author and for the activity's owner.

| Method | Path | Body | Result |
|---|---|---|---|
| GET | `/api/v1/users?query=&limit=` | — | `{items: [UserSummary]}`: username starting with or display name containing `query` (case-insensitive, 2–30 characters after trimming), username-prefix matches first, then by username; the caller is excluded; `limit` ≤ 50 (default 20) |
| PUT | `/api/v1/users/{userId}/follow` | — | 200 `{status: FollowStatus}`: `ACCEPTED` for a `PUBLIC` profile, else `PENDING` (the owner decides); idempotent; 400 for oneself |
| DELETE | `/api/v1/users/{userId}/follow` | — | 204: unfollow or withdraw a request; idempotent |
| GET | `/api/v1/users/{userId}/followers?cursor=&limit=` | — | `Page<UserSummary>`, newest first; empty when the profile is not visible |
| GET | `/api/v1/users/{userId}/following?cursor=&limit=` | — | `Page<UserSummary>`, newest first; empty when the profile is not visible |
| GET | `/api/v1/me/follow-requests?cursor=&limit=` | — | `Page<UserSummary>`: pending requests to the caller, newest first |
| POST | `/api/v1/me/follow-requests/{userId}/accept` | — | 204; 404 when there is no such request |
| DELETE | `/api/v1/me/follow-requests/{userId}` | — | 204: decline; idempotent |
| DELETE | `/api/v1/me/followers/{userId}` | — | 204: remove a follower; idempotent |
| GET | `/api/v1/feed?cursor=&limit=` | — | `Page<FeedItem>`: the caller's own activities and those of users they follow that are visible to them, newest `startTime` first |
| GET | `/api/v1/feed/{activityId}` | — | `FeedItem` of one visible activity (any owner); 404 otherwise |
| PUT | `/api/v1/activities/{id}/kudos` | — | 204, idempotent; 400 on one's own activity |
| DELETE | `/api/v1/activities/{id}/kudos` | — | 204, idempotent |
| GET | `/api/v1/activities/{id}/kudos?cursor=&limit=` | — | `Page<UserSummary>`, newest first |
| GET | `/api/v1/activities/{id}/comments?cursor=&limit=` | — | `Page<Comment>`, oldest first |
| POST | `/api/v1/activities/{id}/comments` | `{text}` (1–1000 characters after trimming) | 201 `Comment` |
| DELETE | `/api/v1/activities/{id}/comments/{commentId}` | — | 204 for its author or the activity owner; 404 otherwise |
| GET | `/api/v1/notifications?cursor=&limit=` | — | `Page<Notification>`, newest first |
| GET | `/api/v1/notifications/unread-count` | — | `{count}` |
| POST | `/api/v1/notifications/read` | — | 204: marks all of the caller's notifications read |

Social rules:
- `limit` ≤ 50 (default 20) for feed and user lists, ≤ 100 (default 50) for comments and
  notifications. Kudos and comments on deleted or invisible activities answer 404.
- Setting `profileVisibility` to `PUBLIC` accepts every pending request to that user.
- Notifications go to the affected user, never to the actor themself: FOLLOW (someone followed
  your public profile), FOLLOW_REQUEST, FOLLOW_ACCEPTED (to the requester), KUDOS and COMMENT (to
  the activity owner). Undoing the action (unfollow, withdrawn or declined request, kudos removed,
  comment deleted) removes its notification, so toggling never piles them up.
- Push delivery is not part of v1; clients poll `unread-count`.
- Account deletion removes the user's follows, kudos, comments and notifications. The data export
  adds `social.json`: `{following: [username], followers: [username], comments: [{activityId, text, createdAt}]}`.

Limits not covered above: refresh tokens live 30 days from their last rotation; at most 10
privacy zones (more → 400 `VALIDATION_FAILED`); `users/{id}/activities` takes `limit` ≤ 100
(default 20); validation messages are one string joined with `; `. New accounts start with a
PUBLIC profile, PRIVATE default activity visibility and `hideStartFinishM` 200.

## Android sync semantics (client contract)

- Room v6: `activity.remote_version` (null = never uploaded) and `activity.dirty` (1 = local change
  not yet acknowledged); table `pending_deletion(activity_id)`.
- Saving, editing, importing and finishing a recording set `dirty = 1` and `updated_at = now`.
  The activity still being recorded is never synced.
- Push: dirty activities are PUT with `baseVersion = remote_version`, with points only when
  `remote_version` is null. On 200 the row stores `remote_version = version` and becomes
  `dirty = 0` only if `updated_at` is unchanged since it was read (an edit made meanwhile stays
  dirty and is pushed against the new version). Every local deletion is queued, even of an
  activity this device never uploaded (it may exist remotely); pending deletions are DELETEd and
  204 or 404 clears them. A PUT answered 400 (invalid), 413 (too large for the server or its proxy)
  or 404 (owned by another account) becomes `dirty = 0` and stays on this device only, so its track
  is not re-sent every run; editing it queues it again. Either way
  the run continues with the next one. A 400 or 404 counts only with the API's JSON error body: a
  reverse proxy's own page (e.g. Traefik's "404 page not found" while the API restarts) fails the run
  as a network error and is retried. The Android forms cap texts at the server's limits.
- Conflict (409): the newer copy by `updatedAt` wins. When the local copy is newer it is PUT again
  against the server's version; if that conflicts too (edited elsewhere meanwhile), it stays dirty for
  the next run and this run continues.
- Pull: changes after the stored cursor; deleted → removed locally; unknown → inserted clean, its
  track fetched and best efforts computed; known and clean → metadata updated; known and dirty →
  kept (the next push resolves it by `updatedAt`). The cursor is saved after every page.
- Sync runs in WorkManager (network required): after login, after local changes, on app start,
  every 6 h, and on "Sync now". Only while signed in. Local changes and "Sync now" replace a sync
  waiting in back-off; app start keeps a queued or running one, since WorkManager itself starts the
  process for retries and replacing them would restart the back-off.
- Logout keeps local activities and their sync state (versions, cursor), so signing in to the same
  account again continues incrementally. Signing in to a different account sets every activity to
  `dirty = 0, remote_version = null` (nothing is uploaded to it unasked; editing an activity uploads it
  in full) and clears the cursor. Pending deletions stay either way, so nothing deleted on this device comes back.
