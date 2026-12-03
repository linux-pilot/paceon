package app.paceon.core.maps

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.paceon.core.model.TrackPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.Point

private const val ROUTE_SOURCE = "paceon-route"
private const val POSITION_SOURCE = "paceon-position"

// Charcoal on a white casing reads on light and dark map styles alike (monochrome brand).
private const val INK = "#2E2F33"
private const val CASING = "#FFFFFF"
private const val FOLLOW_ZOOM = 16.0

/** A growing (recording) route is redrawn at most this often; a replaced route is drawn at once. */
private const val ROUTE_REDRAW_MS = 5_000L

/** The MapLibre style every map uses (the user's map provider setting); null until it is known. */
val LocalMapStyleUrl = compositionLocalOf<String?> { null }

/**
 * MapLibre map drawing [route] (one line per segment, so pauses show as gaps) and an optional
 * [position] dot, in the style of [LocalMapStyleUrl]; nothing is drawn until the style is known.
 * With [followPosition] the camera tracks [position]; otherwise it fits the whole route.
 */
@Composable
fun RouteMap(
    route: List<TrackPoint>,
    modifier: Modifier = Modifier,
    position: TrackPoint? = null,
    followPosition: Boolean = false,
) {
    val styleUrl = LocalMapStyleUrl.current
    if (styleUrl == null) Box(modifier) else key(styleUrl) { StyledRouteMap(styleUrl, route, modifier, position, followPosition) }
}

@Composable
private fun StyledRouteMap(
    styleUrl: String,
    route: List<TrackPoint>,
    modifier: Modifier,
    position: TrackPoint?,
    followPosition: Boolean,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).also { it.onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var zoomedIn by remember { mutableStateOf(false) }

    DisposableEffect(lifecycle) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart().also { started = true }
                Lifecycle.Event.ON_RESUME -> mapView.onResume().also { resumed = true }
                Lifecycle.Event.ON_PAUSE -> mapView.onPause().also { resumed = false }
                Lifecycle.Event.ON_STOP -> mapView.onStop().also { started = false }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        mapView.getMapAsync { m ->
            map = m
            m.setStyle(
                Style.Builder()
                    .fromUri(styleUrl)
                    .withSource(GeoJsonSource(ROUTE_SOURCE))
                    .withSource(GeoJsonSource(POSITION_SOURCE))
                    .withLayers(
                        LineLayer("$ROUTE_SOURCE-casing", ROUTE_SOURCE).withProperties(
                            PropertyFactory.lineColor(CASING),
                            PropertyFactory.lineWidth(7f),
                            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                        ),
                        LineLayer("$ROUTE_SOURCE-line", ROUTE_SOURCE).withProperties(
                            PropertyFactory.lineColor(INK),
                            PropertyFactory.lineWidth(4f),
                            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                        ),
                        CircleLayer("$POSITION_SOURCE-dot", POSITION_SOURCE).withProperties(
                            PropertyFactory.circleRadius(7f),
                            PropertyFactory.circleColor(INK),
                            PropertyFactory.circleStrokeWidth(3f),
                            PropertyFactory.circleStrokeColor(CASING),
                        ),
                    ),
            ) { style = it }
        }
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)

    val loadedMap = map
    val loadedStyle = style
    if (loadedMap != null && loadedStyle != null) {
        val currentRoute by rememberUpdatedState(route)
        val currentFollow by rememberUpdatedState(followPosition)
        LaunchedEffect(loadedStyle) {
            var drawn = emptyList<TrackPoint>()
            var drawnAt = 0L
            // collectLatest: a newer route cancels the pending wait, so the latest state is always drawn.
            snapshotFlow { currentRoute }.collectLatest { r ->
                val grew = drawn.isNotEmpty() && r.size > drawn.size && r[drawn.size - 1] == drawn.last()
                if (grew) delay(drawnAt + ROUTE_REDRAW_MS - SystemClock.uptimeMillis())
                val feature = withContext(Dispatchers.Default) { r.toFeature() }
                loadedStyle.getSourceAs<GeoJsonSource>(ROUTE_SOURCE)?.setGeoJson(feature)
                if (!currentFollow) loadedMap.fit(r)
                drawn = r
                drawnAt = SystemClock.uptimeMillis()
            }
        }
        LaunchedEffect(loadedStyle, position) {
            val source = loadedStyle.getSourceAs<GeoJsonSource>(POSITION_SOURCE)
            if (position == null) {
                source?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
                return@LaunchedEffect
            }
            source?.setGeoJson(Point.fromLngLat(position.lon, position.lat))
            if (followPosition) {
                val target = LatLng(position.lat, position.lon)
                // Zoom in once; afterwards keep the user's zoom level and only re-center.
                loadedMap.animateCamera(
                    if (zoomedIn) CameraUpdateFactory.newLatLng(target) else CameraUpdateFactory.newLatLngZoom(target, FOLLOW_ZOOM),
                )
                zoomedIn = true
            }
        }
    }
}

private fun List<TrackPoint>.toFeature(): Feature {
    val lines = groupBy { it.segment }.values
        .filter { it.size >= 2 }
        .map { segment -> segment.map { Point.fromLngLat(it.lon, it.lat) } }
    return Feature.fromGeometry(MultiLineString.fromLngLats(lines))
}

private fun MapLibreMap.fit(route: List<TrackPoint>) {
    when {
        route.isEmpty() -> Unit
        route.size == 1 -> moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(route[0].lat, route[0].lon), FOLLOW_ZOOM))
        else -> {
            val bounds = LatLngBounds.Builder().includes(route.map { LatLng(it.lat, it.lon) }).build()
            moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 64))
        }
    }
}
