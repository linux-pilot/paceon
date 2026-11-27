package app.paceon.core.location

import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.paceon.core.common.RecordingTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocationSourceTest {
    private fun location(provider: String, time: Long, ageMs: Long, northM: Double) = Location(provider).apply {
        this.time = time
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - ageMs * 1_000_000
        latitude = 52.0 + northM / 111_195.0
        longitude = 13.0
        accuracy = 10f
    }

    @Test
    fun gpsFixBehindPhoneClock_staysInOrderAfterNetworkFix() {
        val offset = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        val now = System.currentTimeMillis()
        // Phone clock 3 min ahead of satellite time (automatic time off): the Wi-Fi fix carries phone time,
        // the GPS fix one second later carries satellite time.
        val wifi = location(LocationManager.NETWORK_PROVIDER, time = now - 2_000, ageMs = 2_000, northM = 0.0).toTrackPointOrNull(offset)
        val gps = location(LocationManager.GPS_PROVIDER, time = now - 181_000, ageMs = 1_000, northM = 8.0).toTrackPointOrNull(offset)

        assertNotNull(wifi)
        assertNotNull(gps)
        assertEquals((now - 1_000).toDouble(), gps!!.time.toDouble(), 200.0)
        val track = RecordingTrack(maxSpeedMps = 12.0)
        assertNotNull(track.add(wifi!!))
        assertNotNull("GPS fix dropped as out of order", track.add(gps))
    }
}
