# Paceon

Paceon is an independent, open-source Android app for recording and analysing runs, rides, walks,
hikes and workouts. It records GPS on the phone itself, keeps your data on the device, and needs no
external fitness platform, wearable ecosystem or proprietary map key.

> **Status:** early development (Phase 6 — social). GPS recording with live map, manual
> activities, gym workouts, activity history and details, GPX/TCX/FIT import and export, the Home
> dashboard, analytics with personal records, the training calendar with planned workouts,
> optional accounts on a self-hosted Paceon server (profiles, privacy, sync), and social features
> (follows, feed, kudos, comments, notifications, people search) work; clubs and challenges are not
> implemented yet.
> See [CHANGELOG.md](CHANGELOG.md).

## Building

Requirements:

- JDK 21 (Temurin recommended)
- Android SDK with platform 37 (Android Studio, or `cmdline-tools`)
- No global Gradle: always use the wrapper

```sh
# Point Gradle at the SDK if ANDROID_HOME is not set
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties   # macOS default path

./gradlew assembleDebug                 # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug                  # install on a connected device/emulator
./gradlew lint testDebugUnitTest        # what CI runs, plus assembleDebug
./gradlew connectedDebugAndroidTest     # instrumented tests (device/emulator required; CI runs core:database)
./gradlew assembleRelease               # app/build/outputs/apk/release/app-release.apk
```

Release builds are signed only when a git-ignored `keystore.properties` sits at the repository root
(otherwise the APK is unsigned):

```properties
storeFile=/absolute/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

### Releases

Pushing a tag `vX.Y.Z` runs `.github/workflows/release.yml`: it checks that the tag matches `versionName`
in `app/build.gradle.kts`, runs the unit tests, builds and signs the release APK, and publishes a GitHub
release with `paceon-X.Y.Z.apk` and the version's `CHANGELOG.md` section as notes. Bump `versionName` and
`versionCode` (Android refuses an update with a lower or equal `versionCode`) before tagging:

```sh
git tag -a v1.1.0 -m "Paceon 1.1.0" && git push origin v1.1.0
```

The workflow needs these repository secrets (Settings → Secrets and variables → Actions); it fails rather
than publish an unsigned APK:

| Secret | Value |
| --- | --- |
| `PACEON_KEYSTORE_BASE64` | the keystore, base64-encoded (`base64 -i release.jks`) |
| `PACEON_KEYSTORE_PASSWORD` | `storePassword` |
| `PACEON_KEY_ALIAS` | `keyAlias` |
| `PACEON_KEY_PASSWORD` | `keyPassword` |

Every release must be signed with the same key, or it will not install over the previous one.

The app updates itself from these releases (Settings → Updates; `core:update`). It reads
`releases/latest` of `UPDATE_REPOSITORY` (`linux-pilot/paceon`; forks change it in
`core/update/.../Releases.kt`), so the repository must be public and each release must carry exactly one
`.apk` asset. Before installing it checks the asset's size and GitHub's SHA-256 digest, that the APK is
`app.paceon` with a higher `versionCode`, and Android checks the signature. With "Automatic updates" on, a
daily job checks while the phone is idle on an unmetered network, never while a recording is open. The first
self-update asks the user to allow "Install unknown apps" for Paceon and to confirm; on Android 12+ later
updates install without a prompt, since Paceon installed the current version itself. Debug builds do not
update (different signing key).

The Gradle distribution is pinned by checksum in `gradle/wrapper/gradle-wrapper.properties`;
all dependency versions live in `gradle/libs.versions.toml`.

## Architecture

Native Android, Kotlin, Jetpack Compose + Material 3, MVVM, Hilt for dependency injection.

| Module | Contents |
|---|---|
| `app` | Entry point, navigation shell, Hilt root |
| `core:designsystem` | "Volt" Material 3 theme (light/dark, four accents, Space Grotesk display type), shared cards, stat tiles and pill tabs, accessible bar chart |
| `core:model` | Pure-Kotlin domain types; per-activity-type metric table |
| `core:common` | Pure-Kotlin statistics engine (distance, moving time, max speed, elevation, best efforts), formatting, GPX/TCX/FIT readers and writers |
| `core:database` | Room database, entities, DAOs; schemas exported to `core/database/schemas/` |
| `core:data` | `ActivityRepository` (local source of truth, GPX/TCX/FIT import keeping the original file, export, planned workouts); `SettingsRepository` (DataStore); `AccountRepository`, sync, `SocialRepository` (online-only follows, feed, kudos, comments, notifications) |
| `core:location` | `LocationSource` (platform `LocationManager`), `Recorder` state machine, `RecordingService` (location foreground service) |
| `core:maps` | `RouteMap`: MapLibre map with route segments and position |
| `core:update` | Self-update from this repository's GitHub releases: `Updater` (check, download, verify, `PackageInstaller`), daily `UpdateWorker` |
| `core:network` | Paceon server API (Retrofit, kotlinx.serialization), Keystore-encrypted token store, token refresh |
| `feature:activities` | Activity list, details with route map, manual create/edit (incl. gym sets), import/export UI, training calendar and planned workouts |
| `feature:auth` | Sign in (server address), registration, password reset |
| `feature:analytics` | Home ("Overview" dashboard with week/month/year/all-time totals and averages; "Feed" tab and top-bar actions supplied by the app) and Analytics (trends per type, personal records) |
| `feature:profile` | Own profile and photo, privacy settings and zones, sync status, data export, sign out, account deletion |
| `feature:recording` | Record screen: permissions, GPS status, live stats and map, pause/resume/finish |
| `feature:settings` | Account entry, theme and accent, map style URL, GPS interval, updates |
| `feature:social` | Feed, activity details with kudos and comments, user profiles with follow requests, followers/following lists, people search, follow requests, notifications |
| `backend/` | Optional self-hostable server: NestJS, PostgreSQL + PostGIS, Docker Compose ([backend/README.md](backend/README.md), API in [docs/API.md](docs/API.md)) |
| `build-logic` | Gradle convention plugins shared by all modules |

Further `core:*` and `feature:*` modules are added when the feature that needs them is built.

Key decisions:

- **minSdk 26**, compile/target SDK 37.
- **SI units internally** (meters, seconds, m/s); conversion only in the UI.
- **Times** stored as epoch millis UTC plus the activity's zone id.
- **Activity ids are device-generated UUIDs**, so future sync can deduplicate by id.
- **GPS track points belong to segments**; a pause, process death or a persistent GPS jump starts a new
  segment, so those gaps never count as distance. A signal gap stays in its segment: its straight line
  never exceeds the real path, and the speed cap still splits implausible jumps. Imported tracks get the same cap:
  a step faster than the type allows starts a new segment, so a spike in a file adds no distance.
- **No Google Play Services dependency**: location uses the platform `LocationManager` (GPS
  provider); maps use MapLibre with a configurable style URL.
- **No cloud backup** of app data (`allowBackup=false`): GPS tracks are personal data.
- **Only reliable metrics are shown**: each activity type lists the statistics it can report
  (`ActivityType.metrics` in `core:model`); e.g. indoor activities never show elevation.
- **Elevation gain/loss** uses a 30-second moving average plus 5 m hysteresis, because raw GPS
  altitude wanders by metres over tens of seconds and would otherwise inflate climbing.
- **Analytics** group activities by their local start date in their own time zone; weeks start on
  the locale's first day of the week. Statistics are per activity type, and distance/elevation sum
  only for types that report them. Averages divide distance by the moving time of activities that
  have a distance.
- **Personal records** come from GPS tracks only (recorded or imported, never manual entries).
  Best efforts (1 km … marathon) are computed once when a track is saved and stored in
  `best_effort` (Room v4). An effort is the
  shortest elapsed time between two fixes covering the distance, without interpolation, so it is
  never faster than what was recorded. Efforts or max speeds above the type's plausible top speed
  are GPS errors and are ignored.
- **Activity file import** (GPX 1.0/1.1, TCX v2, FIT) detects the format from the content and
  applies one validation to all: coordinates, timestamps (present, not backwards, not in the
  future), size (50 MB) and point count. XML formats reject DOCTYPEs (XXE / entity-expansion
  protection); FIT is decoded by Paceon's own reader (no Garmin SDK) with CRC check and bounds on
  every read. Imported activities are private by default; units are metric only for now.
  A file whose track starts in the same second as a track already on the device (the same file again,
  or a Paceon export) is refused, so it never counts twice.
  FIT stores whole seconds and no title, so a FIT export drops both the milliseconds and the name.
- **Training calendar**: planned workouts are stored for a local calendar day (`planned_workout`,
  Room v5) and count as done when an activity of the same type starts that day, so nothing is
  linked by hand; a plan is missed once its day has passed.
- **GPS recording** runs in a `location` foreground service started from the Record screen, so it
  continues with the screen off; no background-location permission is requested. Fixes pass an
  accuracy filter (≤ 20 m), monotonic timestamps, a jitter filter and a per-type speed cap
  (`RecordingTrack` in `core:common`). Points are written to Room in batches (every 10 points or
  10 s) together with a `recording_session` row, so a recording survives process death: a system
  restart of the service resumes it, otherwise the Record screen offers Resume/Finish.
- **Network location fallback**: while GPS has had no fix for 10 s (indoors, slow first fix), the
  platform network provider (Wi-Fi/cell, if the device has one) is switched on and fills in. Its positions
  go through the same filters, so only fixes within 20 m are recorded; it is switched off as soon as GPS locks.
- **Maps**: default style is [OpenFreeMap](https://openfreemap.org) Positron, a near-monochrome style
  (OpenStreetMap data, no API key). Any MapLibre style can be set in Settings (HTTPS only). The tile provider can see which
  map areas are viewed; tracks themselves never leave the device.
- **Accounts and sync are optional**: everything above works without a server. A signed-in app
  syncs through WorkManager; the local database stays the source of truth until the server
  acknowledges a change. Activities carry client UUIDs (idempotent uploads), a server version and a
  dirty flag (Room v6); conflicts are resolved by the newer edit, tracks are immutable once
  uploaded, deletions travel as tombstones. Logout keeps local data and its sync state; signing in
  to a different account uploads nothing unasked: local activities stay on the device until edited.
- **Privacy is enforced by the server**: private and followers-only activities are 404 for other
  users, and tracks shown to others have the start/finish radius and privacy zones cut out in SQL
  (PostGIS) before they leave the API. Owners always get their raw data.
- **Tokens**: access JWT (15 min) + rotating refresh token with reuse detection; on the device
  both are encrypted with an AES-GCM key in the Android Keystore.
- **Local-network servers**: Android 17 blocks connections to LAN addresses unless the app holds
  `ACCESS_LOCAL_NETWORK` ("Nearby devices"); the app asks for it before signing in to a server
  that resolves to a private, link-local or `.local` address. Debug builds also allow cleartext
  HTTP for such test servers; release builds are HTTPS-only.

## Dependencies

| Dependency | Purpose | License |
|---|---|---|
| Android Gradle Plugin, AndroidX (Activity, Compose, Material 3, Navigation, Room, Lifecycle, Hilt integration) | Build, UI, persistence | Apache-2.0 |
| Kotlin, kotlinx.serialization, KSP | Language, route serialization, annotation processing | Apache-2.0 |
| Dagger Hilt | Dependency injection | Apache-2.0 |
| MapLibre Native Android (OpenGL ES variant) | Maps | BSD-2-Clause |
| AndroidX DataStore, AndroidX Core | Settings storage, location/notification compat | Apache-2.0 |
| OkHttp, Retrofit, Timber (via MapLibre) | Server API and tile downloads, logging | Apache-2.0 |
| AndroidX WorkManager, Hilt Work (work-testing in device tests only) | Background sync | Apache-2.0 |
| Backend: NestJS, TypeORM, node-postgres, argon2, nodemailer, archiver, class-validator, @nestjs/swagger, @nestjs/jwt, @nestjs/throttler | Server (see `backend/package.json`) | MIT (nodemailer: MIT-0) |
| Backend: PostgreSQL, PostGIS (Docker images) | Database, spatial queries | PostgreSQL License, GPL-2.0 |
| Material Symbols / Material Icons (`ic_nav_*` in `app`, action icons in `feature/activities`) | Icons | Apache-2.0 |
| Space Grotesk font (`core/designsystem/src/main/res/font/space_grotesk.ttf`, licence in `core/designsystem/SPACE_GROTESK_OFL.txt`) | Display type for headings and numbers | OFL-1.1 |
| JUnit 4 | Tests | EPL-1.0 |

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) and
[SECURITY.md](SECURITY.md).

## License

Paceon is licensed under the [GNU General Public License v3.0](LICENSE).
