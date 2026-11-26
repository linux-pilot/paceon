# Contributing to Paceon

Thanks for helping. Paceon is a native Android app; please keep contributions within that scope.

## Out of scope

Pull requests adding any of the following will be declined:

- Non-Android clients (web, iOS, desktop, Flutter, React Native, PWA).
- Integrations with external fitness platforms or wearable ecosystems (Garmin, Strava, Google Fit,
  Health Connect, Apple Health, Fitbit, Polar, Suunto, Coros, …). GPX/TCX/FIT *file* import and
  export are in scope.
- Proprietary map providers or hardcoded API keys.

## Workflow

1. Open an issue first for anything larger than a small fix.
2. Branch from `main`; keep pull requests small and focused.
3. Before pushing, run what CI runs:
   ```sh
   ./gradlew lint testDebugUnitTest assembleDebug
   ```
   If you touch the database, also run `./gradlew connectedDebugAndroidTest` on a device or
   emulator.
4. Add tests for new logic (statistics, GPS filtering, parsing, privacy rules need unit tests).
5. Add an entry under **Unreleased** in [CHANGELOG.md](CHANGELOG.md).

## Conventions

- Kotlin official code style (`kotlin.code.style=official`).
- Versions only in `gradle/libs.versions.toml`; shared module setup only in `build-logic/`.
- SI units internally (meters, seconds, m/s).
- Room schema changes: bump the database version, add a migration, and commit the generated JSON in
  `core/database/schemas/`.
- New dependencies need a reason in the pull request and an entry in the README dependency table
  with their license.

## License

By contributing you agree that your contributions are licensed under the
[GPL-3.0](LICENSE).
