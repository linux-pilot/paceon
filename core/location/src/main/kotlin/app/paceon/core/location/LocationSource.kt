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
import app.paceon.core.common.MAX_FIX_ACCURACY_M
import app.paceon.core.model.TrackPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Cached or delayed fixes would place points at the wrong time. */
private const val MAX_FIX_AGE_MS = 10_000L

/** Without a GPS fix for this long, network (Wi-Fi/cell) positions fill in. */
private const val GPS_STALE_MS = 10_000L

/** Network positions change slowly; asking more often only costs battery. */
private const val NETWORK_INTERVAL_MS = 5_000L

sealed interface LocationEvent {
    /** [fromGps] false: a network position, used only while GPS has no recent fix. */
    data class Fix(val point: TrackPoint, val fromGps: Boolean = true) : LocationEvent {
        val status: GpsStatus
            get() = when {
                !fromGps -> GpsStatus.NETWORK
                (point.hAccuracy ?: Float.MAX_VALUE) <= MAX_FIX_ACCURACY_M -> GpsStatus.GOOD
                else -> GpsStatus.POOR
            }
    }

    data object ProviderEnabled : LocationEvent
    data object ProviderDisabled : LocationEvent
}

/**
 * Platform location via [LocationManager]: works without Google Play Services. GPS is the source;
 * the network provider (when the device has one) only fills gaps while GPS has no fix, e.g.
 * indoors or during a slow first fix.
 */
@Singleton
open class LocationSource @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)

    fun hasPrecisePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun isGpsEnabled(): Boolean = manager.isProviderEnabled(LocationManager.GPS_PROVIDER)

    /** Fixes every [intervalMs] while collected; fails with [SecurityException] without precise permission. */
    @SuppressLint("MissingPermission") // checked when the flow starts
    open fun updates(intervalMs: Long): Flow<LocationEvent> = callbackFlow {
        if (!hasPrecisePermission()) throw SecurityException("Precise location permission is missing")
        var lastGpsFixAt: Long? = null // elapsedRealtime; both listeners run on the main executor
        val gpsListener = object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) {
                val point = location.toTrackPointOrNull() ?: return
                lastGpsFixAt = SystemClock.elapsedRealtime()
                trySend(LocationEvent.Fix(point))
            }

            override fun onProviderEnabled(provider: String) {
                trySend(LocationEvent.ProviderEnabled)
            }

            override fun onProviderDisabled(provider: String) {
                trySend(LocationEvent.ProviderDisabled)
            }
        }
        val networkListener = LocationListenerCompat { location ->
            val gpsFresh = lastGpsFixAt?.let { SystemClock.elapsedRealtime() - it <= GPS_STALE_MS } == true
            if (!gpsFresh) location.toTrackPointOrNull()?.let { trySend(LocationEvent.Fix(it, fromGps = false)) }
        }
        val executor = ContextCompat.getMainExecutor(context)
        if (!isGpsEnabled()) trySend(LocationEvent.ProviderDisabled)
        LocationManagerCompat.requestLocationUpdates(
            manager,
            LocationManager.GPS_PROVIDER,
            LocationRequestCompat.Builder(intervalMs)
                .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
                .setMinUpdateIntervalMillis(intervalMs)
                .build(),
            executor,
            gpsListener,
        )
        // De-Googled devices may have no network provider; requesting it would throw.
        val hasNetwork = LocationManager.NETWORK_PROVIDER in manager.allProviders
        if (hasNetwork) {
            LocationManagerCompat.requestLocationUpdates(
                manager,
                LocationManager.NETWORK_PROVIDER,
                LocationRequestCompat.Builder(maxOf(intervalMs, NETWORK_INTERVAL_MS))
                    .setQuality(LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY)
                    .build(),
                executor,
                networkListener,
            )
        }
        awaitClose {
            LocationManagerCompat.removeUpdates(manager, gpsListener)
            if (hasNetwork) LocationManagerCompat.removeUpdates(manager, networkListener)
        }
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
