package app.paceon.core.model

// All enums here are persisted by name: never rename a constant without a database migration.

enum class ActivityType { RUN, RIDE, WALK, HIKE, SWIM, INDOOR_RUN, INDOOR_RIDE, GYM, CUSTOM }

/** Who may see an activity once synced. */
enum class Visibility { PUBLIC, FOLLOWERS, PRIVATE }

/** How an activity entered the app. */
enum class ActivitySource { RECORDED, MANUAL, IMPORTED }
