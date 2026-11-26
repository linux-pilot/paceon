# Paceon

Paceon is an independent, open-source Android app for recording and analysing runs, rides, walks,
hikes and workouts. It records GPS on the phone itself, keeps your data on the device, and needs no
external fitness platform, wearable ecosystem or proprietary map key.

> **Status:** early development (Phase 2 — local activity management). Manual activities, gym
> workouts, activity history and details, and GPX import/export work; GPS recording, maps and
> analytics are not implemented yet.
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
```

The Gradle distribution is pinned by checksum in `gradle/wrapper/gradle-wrapper.properties`;
all dependency versions live in `gradle/libs.versions.toml`.

## Architecture

Native Android, Kotlin, Jetpack Compose + Material 3, MVVM, Hilt for dependency injection.

| Module | Contents |
|---|---|
| `app` | Entry point, navigation shell, Hilt root |
| `core:designsystem` | Monochrome Material 3 theme (light/dark), shared components |
| `core:model` | Pure-Kotlin domain types; per-activity-type metric table |
| `core:common` | Pure-Kotlin statistics engine (distance, moving time, max speed, elevation), formatting, GPX parser/writer |
| `core:database` | Room database, entities, DAOs; schemas exported to `core/database/schemas/` |
| `core:data` | `ActivityRepository`: local source of truth, GPX import (keeps the original file) and export |
| `feature:activities` | Activity list, details, manual create/edit (incl. gym sets), import/export UI |
| `build-logic` | Gradle convention plugins shared by all modules |

Further `core:*` and `feature:*` modules are added when the feature that needs them is built.

Key decisions:

- **minSdk 26**, compile/target SDK 37.
- **SI units internally** (meters, seconds, m/s); conversion only in the UI.
- **Times** stored as epoch millis UTC plus the activity's zone id.
- **Activity ids are device-generated UUIDs**, so future sync can deduplicate by id.
- **GPS track points belong to segments**; a pause or signal loss starts a new segment, so gaps
  never count as distance.
- **No Google Play Services dependency**: location will use the platform `LocationManager`,
  maps will use MapLibre with a configurable tile source.
- **No cloud backup** of app data (`allowBackup=false`): GPS tracks are personal data.
- **Only reliable metrics are shown**: each activity type lists the statistics it can report
  (`ActivityType.metrics` in `core:model`); e.g. indoor activities never show elevation.
- **Elevation gain/loss** uses a 5-sample moving average plus 3 m hysteresis, because raw GPS
  altitude noise would otherwise inflate climbing.
- **GPX import** validates coordinates, timestamps (present, not backwards, not in the future),
  size (50 MB) and point count, and rejects DOCTYPEs (XXE / entity-expansion protection).
  Imported activities are private by default; units are metric only for now.

## Dependencies

| Dependency | Purpose | License |
|---|---|---|
| Android Gradle Plugin, AndroidX (Activity, Compose, Material 3, Navigation, Room, Lifecycle, Hilt integration) | Build, UI, persistence | Apache-2.0 |
| Kotlin, kotlinx.serialization, KSP | Language, route serialization, annotation processing | Apache-2.0 |
| Dagger Hilt | Dependency injection | Apache-2.0 |
| Material Symbols / Material Icons (`ic_nav_*` in `app`, action icons in `feature/activities`) | Icons | Apache-2.0 |
| JUnit 4 | Tests | EPL-1.0 |

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) and
[SECURITY.md](SECURITY.md).

## License

Paceon is licensed under the [GNU General Public License v3.0](LICENSE).
