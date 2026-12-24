package com.jcolle.runner.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jcolle.runner.core.LatLon
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * Map data comes from OpenStreetMap, served by OpenFreeMap, which needs no account or key. The
 * style is OpenFreeMap's dark one, with streets, paths and parks made bright enough to run by.
 */
internal const val MAP_STYLE = "asset://map_dark.json"
internal const val TRACK = "track"
internal const val TRACK_COLOR = "#FF6B3D"
private const val PLANNED_COLOR = "#5B9BFF"
private const val PLANNED = "planned"
private const val STOPS = "stops"
private const val FOLLOW_ZOOM = 16.0
private const val MIN_SPAN = 0.002

/**
 * A dark map with the [track] in orange and a [planned] route in blue under it. With [followMe] it
 * stays on the phone's position until the user drags the map, and goes back to it when [recentre]
 * changes. Otherwise it zooms to fit whatever lines it has. With [onTap] the map can be drawn on: it
 * reports taps, marks the [stops], and holds still while the lines change.
 */
@Composable
fun TrackMap(
    track: List<List<LatLon>>,
    modifier: Modifier = Modifier,
    planned: List<LatLon> = emptyList(),
    followMe: Boolean = false,
    recentre: Int = 0,
    stops: List<LatLon> = emptyList(),
    onTap: ((LatLon) -> Unit)? = null,
) {
    if (LocalInspectionMode.current) {
        Box(modifier.background(ComposeColor(0xFF17181C)))
        return
    }
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context.applicationContext)
        MapView(context).apply { onCreate(null) }
    }
    val currentOnTap by rememberUpdatedState(onTap)
    var ready by remember { mutableStateOf<Pair<MapLibreMap, Style>?>(null) }

    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        // Adding the observer replays the events up to the current state.
        lifecycle.addObserver(observer)
        mapView.getMapAsync { map ->
            map.setStyle(
                Style.Builder().fromUri(MAP_STYLE)
                    .withSource(GeoJsonSource(PLANNED))
                    .withSource(GeoJsonSource(TRACK))
                    .withLayer(line(PLANNED, PLANNED_COLOR, 6f))
                    .withLayer(line(TRACK, TRACK_COLOR, 5f))
                    .withSource(GeoJsonSource(STOPS))
                    .withLayer(
                        CircleLayer("$STOPS-circle", STOPS).withProperties(
                            circleRadius(6f),
                            circleColor(Color.WHITE),
                            circleStrokeWidth(3f),
                            circleStrokeColor(Color.parseColor(PLANNED_COLOR)),
                        ),
                    ),
            ) { style -> ready = map to style }
            map.addOnMapClickListener { place ->
                currentOnTap?.invoke(LatLon(place.latitude, place.longitude))
                currentOnTap != null
            }
        }
        onDispose {
            lifecycle.removeObserver(observer)
            ready = null
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)

    LaunchedEffect(ready, track) {
        ready?.second?.getSourceAs<GeoJsonSource>(TRACK)?.setGeoJson(lines(track))
    }
    LaunchedEffect(ready, planned) {
        ready?.second?.getSourceAs<GeoJsonSource>(PLANNED)?.setGeoJson(lines(listOf(planned)))
    }
    LaunchedEffect(ready, stops) {
        ready?.second?.getSourceAs<GeoJsonSource>(STOPS)?.setGeoJson(
            FeatureCollection.fromFeatures(stops.map { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) }),
        )
    }
    LaunchedEffect(ready, followMe, recentre) {
        val (map, style) = ready ?: return@LaunchedEffect
        if (followMe) follow(map, style, context)
    }
    if (!followMe && onTap == null) {
        LaunchedEffect(ready, track, planned) {
            ready?.first?.let { fit(it, track.flatten() + planned) }
        }
    }
}

internal fun line(id: String, color: String, width: Float) = LineLayer("$id-line", id).withProperties(
    lineColor(Color.parseColor(color)),
    lineWidth(width),
    lineCap(Property.LINE_CAP_ROUND),
    lineJoin(Property.LINE_JOIN_ROUND),
)

internal fun lines(parts: List<List<LatLon>>): FeatureCollection = FeatureCollection.fromFeatures(
    parts.filter { it.size >= 2 }.map { part ->
        Feature.fromGeometry(LineString.fromLngLats(part.map { Point.fromLngLat(it.lon, it.lat) }))
    },
)

/** The smallest box around [points], but never so small that the map would zoom in to a doorstep. */
internal fun boundsOf(points: List<LatLon>): LatLngBounds? {
    if (points.size < 2) return null
    val box = LatLngBounds.Builder().includes(points.map { LatLng(it.lat, it.lon) }).build()
    val middle = box.center
    return LatLngBounds.Builder()
        .include(box.northEast)
        .include(box.southWest)
        .include(LatLng(middle.latitude + MIN_SPAN / 2, middle.longitude + MIN_SPAN / 2))
        .include(LatLng(middle.latitude - MIN_SPAN / 2, middle.longitude - MIN_SPAN / 2))
        .build()
}

private fun fit(map: MapLibreMap, points: List<LatLon>) {
    boundsOf(points)?.let { map.moveCamera(CameraUpdateFactory.newLatLngBounds(it, 80)) }
}

@SuppressLint("MissingPermission")
private suspend fun follow(map: MapLibreMap, style: Style, context: Context) {
    val component = map.locationComponent
    if (!component.isLocationComponentActivated) {
        val look = LocationComponentOptions.builder(context)
            .foregroundTintColor(Color.parseColor(PLANNED_COLOR))
            .backgroundTintColor(Color.WHITE)
            .accuracyColor(Color.parseColor(PLANNED_COLOR))
            .build()
        component.activateLocationComponent(
            LocationComponentActivationOptions.builder(context, style).locationComponentOptions(look).build(),
        )
        component.renderMode = RenderMode.NORMAL
    }
    component.isLocationComponentEnabled = true
    // MapLibre ignores the zoom if it doesn't have a position yet, and the whole world stays in view.
    while (component.lastKnownLocation == null) delay(500)
    component.setCameraMode(CameraMode.TRACKING, 750L, FOLLOW_ZOOM, null, null, null)
}
