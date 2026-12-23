package com.jcolle.runner.ui

import android.annotation.SuppressLint
import android.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jcolle.runner.core.LatLon
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.android.geometry.LatLng

/** Map data comes from OpenStreetMap, served by OpenFreeMap, which needs no account or key. */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val TRACK = "track"
private const val PLANNED = "planned"

/**
 * A map with the [track] in orange and a [planned] route in blue under it. With [followMe] it
 * stays on the phone's position; otherwise it zooms to fit whatever lines it has.
 */
@Composable
fun TrackMap(
    track: List<List<LatLon>>,
    modifier: Modifier = Modifier,
    planned: List<LatLon> = emptyList(),
    followMe: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context.applicationContext)
        MapView(context).apply { onCreate(null) }
    }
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
                Style.Builder().fromUri(STYLE_URL)
                    .withSource(GeoJsonSource(PLANNED))
                    .withSource(GeoJsonSource(TRACK))
                    .withLayer(line(PLANNED, "#2F6FED", 6f))
                    .withLayer(line(TRACK, "#E4572E", 5f)),
            ) { style -> ready = map to style }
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
    LaunchedEffect(ready, followMe) {
        val (map, style) = ready ?: return@LaunchedEffect
        if (followMe) follow(map, style, context)
    }
    if (!followMe) {
        LaunchedEffect(ready, track, planned) {
            ready?.first?.let { fit(it, track.flatten() + planned) }
        }
    }
}

private fun line(id: String, color: String, width: Float) = LineLayer("$id-line", id).withProperties(
    lineColor(Color.parseColor(color)),
    lineWidth(width),
    lineCap(Property.LINE_CAP_ROUND),
    lineJoin(Property.LINE_JOIN_ROUND),
)

private fun lines(parts: List<List<LatLon>>): FeatureCollection = FeatureCollection.fromFeatures(
    parts.filter { it.size >= 2 }.map { part ->
        Feature.fromGeometry(LineString.fromLngLats(part.map { Point.fromLngLat(it.lon, it.lat) }))
    },
)

private fun fit(map: MapLibreMap, points: List<LatLon>) {
    if (points.size < 2) return
    val bounds = LatLngBounds.Builder().includes(points.map { LatLng(it.lat, it.lon) }).build()
    map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 80))
}

@SuppressLint("MissingPermission")
private fun follow(map: MapLibreMap, style: Style, context: android.content.Context) {
    map.locationComponent.apply {
        activateLocationComponent(LocationComponentActivationOptions.builder(context, style).build())
        isLocationComponentEnabled = true
        renderMode = RenderMode.COMPASS
        setCameraMode(CameraMode.TRACKING, 750L, 16.0, null, null, null)
    }
}
