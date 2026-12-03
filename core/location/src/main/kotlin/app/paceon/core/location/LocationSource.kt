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
import app.paceon.core.common.isAccurate
import app.paceon.core.model.TrackPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Cached or delayed fixes would place points at the wrong time. */
private const val MAX_FIX_AGE_MS = 10_000L

/** Without a GPS fix for this long, network (Wi-Fi/cell) positions fill in. */
private const val GPS_STALE_MS = 10_000L

/** How often a stale GPS is checked for, to start the network provider. */
private const val STALE_CHECK_MS = 2_000L

/** Network positions change slowly; asking more often only costs battery. */
private const val NETWORK_INTERVAL_MS = 5_000L

sealed interface LocationEvent {
    /** [fromGps] false: a network position, used only while GPS has no recent fix. */
    data class Fix(val point: TrackPoint, val fromGps: Boolean = true) : LocationEvent {
        val status: GpsStatus
            get() = when {
                !fromGps -> GpsStatus.NETWORK
                point.isAccurate -> GpsStatus.GOOD
                else -> GpsStatus.POOR
            }
    }

    data object ProviderEnabled : LocationEvent
    data object ProviderDisabled : LocationEvent
}

/**
 * Platform location via [LocationManager]: works without Google Play Services. GPS is the source;
 * the network provider (when the device has one) runs only while GPS has no recent fix, e.g.
 * indoors or during a slow first fix, so a good GPS signal costs no network lookups.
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
        var lastGpsFixAt: Long? = null // elapsedRealtime; listeners and the stale check all run on the main thread
        val epochOffsetMs = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        val executor = ContextCompat.getMainExecutor(context)
        // De-Googled devices may have no network provider; requesting it would throw.
        val hasNetwork = LocationManager.NETWORK_PROVIDER in manager.allProviders
        fun gpsFresh() = lastGpsFixAt?.let { SystemClock.elapsedRealtime() - it <= GPS_STALE_MS } == true
        val networkListener = LocationListenerCompat { location ->
            // A network fix may still arrive just after GPS came back.
            if (!gpsFresh()) location.toTrackPointOrNull(epochOffsetMs)?.let { trySend(LocationEvent.Fix(it, fromGps = false)) }
        }
        var networkOn = false
        fun setNetwork(on: Boolean) {
            if (!hasNetwork || on == networkOn) return
            networkOn = on
            if (on) {
                LocationManagerCompat.requestLocationUpdates(
                    manager,
                    LocationManager.NETWORK_PROVIDER,
                    LocationRequestCompat.Builder(maxOf(intervalMs, NETWORK_INTERVAL_MS))
                        .setQuality(LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY)
                        .build(),
                    executor,
                    networkListener,
                )
            } else {
                LocationManagerCompat.removeUpdates(manager, networkListener)
            }
        }
        val gpsListener = object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) {
                val point = location.toTrackPointOrNull(epochOffsetMs) ?: return
                lastGpsFixAt = SystemClock.elapsedRealtime()
                setNetwork(false)
                trySend(LocationEvent.Fix(point))
            }

            override fun onProviderEnabled(provider: String) {
                trySend(LocationEvent.ProviderEnabled)
            }

            override fun onProviderDisabled(provider: String) {
                trySend(LocationEvent.ProviderDisabled)
            }
        }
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
        setNetwork(true) // no GPS fix yet
        launch(Dispatchers.Main) {
            while (true) {
                delay(STALE_CHECK_MS)
                if (!gpsFresh()) setNetwork(true)
            }
        }
        awaitClose {
            LocationManagerCompat.removeUpdates(manager, gpsListener)
            setNetwork(false)
        }
    }

    /** The first fix within [maxAccuracyM]; null after [timeoutMs] or without precise permission. */
    suspend fun accurateFix(maxAccuracyM: Float, timeoutMs: Long): TrackPoint? = try {
        withTimeoutOrNull(timeoutMs) {
            updates(1_000).filterIsInstance<LocationEvent.Fix>().first { (it.point.hAccuracy ?: Float.MAX_VALUE) <= maxAccuracyM }.point
        }
    } catch (_: SecurityException) {
        null
    }
}

/**
 * [epochOffsetMs] (phone clock minus elapsed realtime, taken once per [LocationSource.updates]) dates the fix by
 * its elapsed-realtime stamp. `Location.time` would mix clocks: GPS fixes carry satellite time, network fixes and
 * the activity's start/resume times the phone clock, which may be minutes apart.
 */
internal fun Location.toTrackPointOrNull(epochOffsetMs: Long): TrackPoint? {
    val ageMs = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / 1_000_000
    if (ageMs !in -1_000..MAX_FIX_AGE_MS) return null
    return TrackPoint(
        time = epochOffsetMs + elapsedRealtimeNanos / 1_000_000,
        lat = latitude,
        lon = longitude,
        alt = if (hasAltitude()) altitude else null,
        hAccuracy = if (hasAccuracy()) accuracy else null,
        vAccuracy = if (hasVerticalAccuracy()) verticalAccuracyMeters else null,
        speed = if (hasSpeed()) speed else null,
    )
}
