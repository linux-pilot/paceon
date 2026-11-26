package app.paceon.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import app.paceon.core.model.TrackPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Cached or delayed fixes would place points at the wrong time. */
private const val MAX_FIX_AGE_MS = 10_000L

sealed interface LocationEvent {
    data class Fix(val point: TrackPoint) : LocationEvent
    data object ProviderEnabled : LocationEvent
    data object ProviderDisabled : LocationEvent
}

/** Platform GPS via [LocationManager]: works without Google Play Services. */
@Singleton
class LocationSource @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)

    fun hasPrecisePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun isGpsEnabled(): Boolean = manager.isProviderEnabled(LocationManager.GPS_PROVIDER)

    /** GPS fixes every [intervalMs] while collected; fails with [SecurityException] without precise permission. */
    @SuppressLint("MissingPermission") // checked when the flow starts
    fun updates(intervalMs: Long): Flow<LocationEvent> = callbackFlow {
        if (!hasPrecisePermission()) throw SecurityException("Precise location permission is missing")
        val listener = object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) {
                location.toTrackPointOrNull()?.let { trySend(LocationEvent.Fix(it)) }
            }

            override fun onProviderEnabled(provider: String) {
                trySend(LocationEvent.ProviderEnabled)
            }

            override fun onProviderDisabled(provider: String) {
                trySend(LocationEvent.ProviderDisabled)
            }
        }
        if (!isGpsEnabled()) trySend(LocationEvent.ProviderDisabled)
        val request = LocationRequestCompat.Builder(intervalMs)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .setMinUpdateIntervalMillis(intervalMs)
            .build()
        LocationManagerCompat.requestLocationUpdates(
            manager,
            LocationManager.GPS_PROVIDER,
            request,
            ContextCompat.getMainExecutor(context),
            listener,
        )
        awaitClose { LocationManagerCompat.removeUpdates(manager, listener) }
    }
}

private fun Location.toTrackPointOrNull(): TrackPoint? {
    val ageMs = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / 1_000_000
    if (ageMs !in -1_000..MAX_FIX_AGE_MS) return null
    return TrackPoint(
        time = time,
        lat = latitude,
        lon = longitude,
        alt = if (hasAltitude()) altitude else null,
        hAccuracy = if (hasAccuracy()) accuracy else null,
        vAccuracy = if (hasVerticalAccuracy()) verticalAccuracyMeters else null,
        speed = if (hasSpeed()) speed else null,
    )
}
