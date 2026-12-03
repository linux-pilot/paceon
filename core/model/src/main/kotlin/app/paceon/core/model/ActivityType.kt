package app.paceon.core.model

// All enums here are persisted by name: never rename a constant without a database migration.

enum class ActivityType { RUN, RIDE, WALK, HIKE, SWIM, INDOOR_RUN, INDOOR_RIDE, GYM, CUSTOM }

/** Who may see an activity once synced. */
enum class Visibility { PUBLIC, FOLLOWERS, PRIVATE }

/** How an activity entered the app. */
enum class ActivitySource { RECORDED, MANUAL, IMPORTED }

/** State of an unfinished recording. */
enum class RecordingStatus { RECORDING, PAUSED }

/** Statistics an activity type can report reliably, beyond duration which every type has (CLAUDE.md §5). */
enum class Metric { DISTANCE, PACE, SPEED, MAX_SPEED, ELEVATION }

val ActivityType.metrics: Set<Metric>
    get() = when (this) {
        ActivityType.RUN -> setOf(Metric.DISTANCE, Metric.PACE, Metric.MAX_SPEED, Metric.ELEVATION)
        ActivityType.RIDE -> setOf(Metric.DISTANCE, Metric.SPEED, Metric.MAX_SPEED, Metric.ELEVATION)
        ActivityType.WALK, ActivityType.HIKE -> setOf(Metric.DISTANCE, Metric.PACE, Metric.ELEVATION)
        // Pool and indoor distances come from the user or a machine: no GPS speed or elevation.
        ActivityType.SWIM, ActivityType.INDOOR_RUN -> setOf(Metric.DISTANCE, Metric.PACE)
        ActivityType.INDOOR_RIDE -> setOf(Metric.DISTANCE, Metric.SPEED)
        ActivityType.CUSTOM -> setOf(Metric.DISTANCE)
        ActivityType.GYM -> emptySet()
    }

/** Pace types show time per distance, the others speed. */
val ActivityType.usesPace: Boolean get() = Metric.PACE in metrics

val ActivityType.hasPaceOrSpeed: Boolean get() = usesPace || Metric.SPEED in metrics

/** Distance a pace refers to: swimmers use time per 100 m, everyone else time per km. */
val ActivityType.paceDistanceM: Int get() = if (this == ActivityType.SWIM) 100 else 1000

/** A gym workout is a list of exercise sets instead of a distance. */
val ActivityType.hasSets: Boolean get() = this == ActivityType.GYM

/** Outdoor types that can be recorded with GPS, with their default seconds between fixes (slower types need fewer). */
val GPS_RECORDING_INTERVALS_S: Map<ActivityType, Int> = linkedMapOf(
    ActivityType.RUN to 1,
    ActivityType.RIDE to 1,
    ActivityType.WALK to 2,
    ActivityType.HIKE to 2,
)

/** Fastest plausible speed (m/s); anything faster is a GPS jump, not a performance. */
val ActivityType.maxPlausibleSpeedMps: Double
    get() = when (this) {
        ActivityType.RUN -> 12.0
        ActivityType.WALK, ActivityType.HIKE -> 7.0
        else -> 30.0
    }
