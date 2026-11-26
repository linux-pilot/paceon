# Changelog

All notable changes to this project are documented here.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

### Added
- Android project foundation: Gradle wrapper, version catalog, convention plugins (`build-logic`).
- Modules `app`, `core:designsystem`, `core:model`, `core:database`.
- Monochrome Material 3 theme following the system light/dark setting; adaptive app icon.
- Bottom navigation shell: Home, Record, Activities, Analytics, Settings (empty states).
- Room database v1 (`activity`, `track_point`) with exported schema and instrumented DAO test.
- GitHub Actions CI: lint, unit tests, debug build; Room instrumented tests on an emulator when
  database code changes.
- GPL-3.0 license, contributing guide, code of conduct, security policy.
