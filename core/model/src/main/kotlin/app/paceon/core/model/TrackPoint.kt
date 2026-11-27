package app.paceon.core.model

/**
 * One GPS fix. [time] is epoch millis UTC, [alt] meters above the WGS84 ellipsoid, accuracies in
 * meters, [speed] in m/s. [segment] changes on pause, process death or a GPS jump, so those gaps never count as distance.
 */
data class TrackPoint(
    val time: Long,
    val lat: Double,
    val lon: Double,
    val alt: Double? = null,
    val hAccuracy: Float? = null,
    val vAccuracy: Float? = null,
    val speed: Float? = null,
    val segment: Int = 0,
)
