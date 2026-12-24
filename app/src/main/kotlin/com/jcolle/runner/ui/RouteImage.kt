package com.jcolle.runner.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import com.jcolle.runner.core.LatLon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter
import org.maplibre.android.style.sources.GeoJsonSource
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.cos

/** Map pictures for the list of runs. Each is drawn once and kept in the cache. */
object RouteImages {
    private const val WIDTH = 400
    private const val HEIGHT = 200
    private const val SCALE = 2.5f
    private const val MARGIN = 32
    private const val TIMEOUT_MS = 30_000L

    /** Each picture needs its own map renderer, so they're made one at a time. */
    private val one = Mutex()

    fun file(context: Context, runId: String) = File(context.cacheDir, "maps/$runId.png")

    fun delete(context: Context, runId: String) {
        file(context, runId).delete()
    }

    /** Null when the map can't be drawn now, such as without a connection. */
    suspend fun load(context: Context, runId: String, track: List<List<LatLon>>): Bitmap? {
        val file = file(context, runId)
        read(file)?.let { return it }
        return one.withLock {
            read(file) ?: withTimeoutOrNull(TIMEOUT_MS) { draw(context, track) }?.also { save(file, it) }
        }
    }

    private suspend fun read(file: File): Bitmap? =
        withContext(Dispatchers.IO) { if (file.exists()) BitmapFactory.decodeFile(file.path) else null }

    private suspend fun save(file: File, bitmap: Bitmap) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        // Written aside first, so a half-written picture is never read.
        val part = File(file.path + ".part")
        part.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        part.renameTo(file)
    }

    private suspend fun draw(context: Context, track: List<List<LatLon>>): Bitmap? = withContext(Dispatchers.Main) {
        val bounds = boundsOf(track.flatten()) ?: return@withContext null
        MapLibre.getInstance(context.applicationContext)
        val style = Style.Builder().fromUri(MAP_STYLE)
            .withSource(GeoJsonSource(TRACK, lines(track)))
            .withLayer(line(TRACK, TRACK_COLOR, 4f))
        val snapshotter = MapSnapshotter(
            context.applicationContext,
            MapSnapshotter.Options(WIDTH, HEIGHT)
                .withPixelRatio(SCALE)
                .withStyleBuilder(style)
                .withRegion(bounds)
                .withPadding(MARGIN, MARGIN, MARGIN, MARGIN)
                .withLogo(false),
        )
        suspendCancellableCoroutine { continuation ->
            snapshotter.start(
                { if (continuation.isActive) continuation.resume(it.bitmap) },
                { if (continuation.isActive) continuation.resume(null) },
            )
            continuation.invokeOnCancellation { snapshotter.cancel() }
        }
    }
}

/** A picture of where a run went. Until its map is ready, just the shape of the route. */
@Composable
fun RouteImage(runId: String, loadTrack: suspend (String) -> List<List<LatLon>>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val preview = LocalInspectionMode.current
    val track by produceState(emptyList<List<LatLon>>(), runId) { value = loadTrack(runId) }
    val image by produceState<ImageBitmap?>(null, runId, track) {
        if (track.isNotEmpty() && !preview) value = RouteImages.load(context, runId, track)?.asImageBitmap()
    }
    Box(modifier.background(Color(0xFF17181C))) {
        image?.let { Image(it, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: RouteShape(track, Modifier.fillMaxSize())
    }
}

@Composable
private fun RouteShape(track: List<List<LatLon>>, modifier: Modifier) {
    val all = track.flatten()
    if (all.size < 2) return
    Canvas(modifier) {
        val middleLat = (all.minOf { it.lat } + all.maxOf { it.lat }) / 2
        val middleLon = (all.minOf { it.lon } + all.maxOf { it.lon }) / 2
        val shrink = cos(Math.toRadians(middleLat))
        val wide = (all.maxOf { it.lon } - all.minOf { it.lon }) * shrink
        val tall = all.maxOf { it.lat } - all.minOf { it.lat }
        val margin = 24.dp.toPx()
        val scale = minOf(
            (size.width - 2 * margin) / wide.coerceAtLeast(1e-5),
            (size.height - 2 * margin) / tall.coerceAtLeast(1e-5),
        )
        for (part in track.filter { it.size >= 2 }) {
            val path = Path()
            part.forEachIndexed { i, p ->
                val spot = Offset(
                    (center.x + (p.lon - middleLon) * shrink * scale).toFloat(),
                    (center.y - (p.lat - middleLat) * scale).toFloat(),
                )
                if (i == 0) path.moveTo(spot.x, spot.y) else path.lineTo(spot.x, spot.y)
            }
            drawPath(path, Color(android.graphics.Color.parseColor(TRACK_COLOR)), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
