package com.jcolle.runner

import android.annotation.SuppressLint
import android.app.Application
import android.location.LocationManager
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jcolle.runner.core.GymWorkout
import com.jcolle.runner.core.HevyClient
import com.jcolle.runner.core.HevyException
import com.jcolle.runner.core.LatLon
import com.jcolle.runner.core.RecorderState
import com.jcolle.runner.core.RouteException
import com.jcolle.runner.core.RouteSuggester
import com.jcolle.runner.core.Run
import com.jcolle.runner.core.RunSource
import com.jcolle.runner.core.RunSummary
import com.jcolle.runner.core.SuggestedRoute
import com.jcolle.runner.core.TrackFileException
import com.jcolle.runner.core.TrackFileParser
import com.jcolle.runner.core.VisitedGround
import com.jcolle.runner.core.toLatLon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.random.Random

data class RouteSearch(
    val loading: Boolean = false,
    val routes: List<SuggestedRoute> = emptyList(),
    val error: String? = null,
)

data class GymState(val workouts: List<GymWorkout> = emptyList(), val syncing: Boolean = false, val error: String? = null)

data class HealthState(
    /** Null until the first check is done. */
    val availability: HealthData.Availability? = null,
    val canReadSteps: Boolean = false,
    val canReadMeals: Boolean = false,
    val days: List<HealthDay> = emptyList(),
    val meals: List<Meal> = emptyList(),
    val error: String? = null,
)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as RunnerApp
    private val store = app.store
    val settings = app.settings

    private val _runs = MutableStateFlow<List<RunSummary>>(emptyList())
    val runs: StateFlow<List<RunSummary>> = _runs

    private val _openRun = MutableStateFlow<Run?>(null)
    val openRun: StateFlow<Run?> = _openRun

    private val _search = MutableStateFlow(RouteSearch())
    val search: StateFlow<RouteSearch> = _search

    /** The route to show on the recording map. */
    private val _plannedRoute = MutableStateFlow<SuggestedRoute?>(null)
    val plannedRoute: StateFlow<SuggestedRoute?> = _plannedRoute

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val _gym = MutableStateFlow(GymState())
    val gym: StateFlow<GymState> = _gym

    val healthData = HealthData(application)
    private val _health = MutableStateFlow(HealthState())
    val health: StateFlow<HealthState> = _health

    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()

    init {
        viewModelScope.launch {
            if (RecordingService.live.value.state == RecorderState.IDLE) {
                val recovered = withContext(Dispatchers.IO) { store.recoverUnfinished() }
                if (recovered != null) _message.value = "Saved a run that was cut off when the app closed."
            }
            refresh()
        }
        viewModelScope.launch {
            RecordingService.finished.collect { finished ->
                if (finished == null) return@collect
                RecordingService.clearFinished()
                val run = finished.run
                if (run == null) {
                    _message.value = finished.error ?: "That run was too short to save."
                } else {
                    _plannedRoute.value = null
                    _openRun.value = run
                    refresh()
                }
            }
        }
    }

    /** Shows the saved workouts at once, then brings in what changed in Hevy. */
    fun syncGym() {
        if (_gym.value.syncing) return
        val key = settings.hevyKey.value
        _gym.value = _gym.value.copy(syncing = key.isNotBlank(), error = null)
        viewModelScope.launch {
            _gym.value = _gym.value.copy(workouts = withContext(Dispatchers.IO) { app.gym.workouts() })
            if (key.isBlank()) return@launch
            _gym.value = try {
                GymState(withContext(Dispatchers.IO) { app.gym.sync(HevyClient(http, key), Instant.now()) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: HevyException) {
                _gym.value.copy(syncing = false, error = e.message)
            } catch (e: Exception) {
                _gym.value.copy(syncing = false, error = "Something went wrong while syncing with Hevy.")
            }
        }
    }

    fun loadHealth() = viewModelScope.launch {
        val availability = healthData.availability
        if (availability != HealthData.Availability.READY) {
            _health.value = HealthState(availability)
            return@launch
        }
        _health.value = try {
            val granted = healthData.granted()
            val today = LocalDate.now()
            HealthState(
                availability = availability,
                canReadSteps = HealthData.READ_STEPS in granted,
                canReadMeals = HealthData.READ_NUTRITION in granted,
                days = healthData.days(today, HEALTH_DAYS, granted),
                meals = healthData.meals(today, granted),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AppViewModel", "Could not read Health Connect", e)
            _health.value.copy(availability = availability, error = "Health Connect couldn't be read. Try again in a moment.")
        }
    }

    private suspend fun refresh() {
        _runs.value = withContext(Dispatchers.IO) { store.list() }
    }

    fun open(id: String) = viewModelScope.launch {
        val run = withContext(Dispatchers.IO) { runCatching { store.load(id) }.getOrNull() }
        if (run == null) _message.value = "That run couldn't be opened." else _openRun.value = run
    }

    fun closeRun() {
        _openRun.value = null
    }

    fun delete(id: String) = viewModelScope.launch {
        withContext(Dispatchers.IO) { store.delete(id) }
        _openRun.value = null
        refresh()
    }

    fun import(uris: List<Uri>) = viewModelScope.launch {
        var added = 0
        var known = 0
        val problems = mutableListOf<String>()
        withContext(Dispatchers.IO) {
            for (uri in uris) {
                try {
                    val points = TrackFileParser.parse(readFile(uri))
                    val run = Run.from(points, RunSource.IMPORT, Run.defaultTitle(points.first().timeMs))
                    if (store.contains(run.summary.id)) {
                        known++
                    } else {
                        store.save(run)
                        added++
                    }
                } catch (e: TrackFileException) {
                    problems += e.message.orEmpty()
                } catch (e: Exception) {
                    problems += "A file couldn't be read."
                }
            }
        }
        refresh()
        _message.value = buildList {
            if (added > 0) add(if (added == 1) "Imported 1 run." else "Imported $added runs.")
            if (known > 0) add(if (known == 1) "1 run was already here." else "$known runs were already here.")
            addAll(problems.distinct())
        }.joinToString(" ")
    }

    private fun readFile(uri: Uri): String {
        val stream = app.contentResolver.openInputStream(uri) ?: throw TrackFileException("A file couldn't be opened.")
        val bytes = stream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > MAX_FILE_BYTES) throw TrackFileException("A file is too big to be one run.")
            }
            out.toByteArray()
        }
        return bytes.toString(Charsets.UTF_8)
    }

    /** Needs location permission. */
    fun suggestRoutes(distanceM: Double) {
        if (_search.value.loading) return
        _search.value = RouteSearch(loading = true)
        viewModelScope.launch {
            _search.value = try {
                val start = currentLocation()
                    ?: throw RouteException("Your phone doesn't know where you are yet. Turn on location and try again outside.")
                val routes = withContext(Dispatchers.IO) {
                    val past = store.list().mapNotNull { summary ->
                        runCatching { store.load(summary.id) }.getOrNull()?.points?.map { it.toLatLon() }
                    }
                    RouteSuggester(http, settings.routeKey.value)
                        .suggest(start, distanceM, Random.nextInt(0, 100_000), VisitedGround(past))
                }
                RouteSearch(routes = routes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouteException) {
                RouteSearch(error = e.message)
            } catch (e: Exception) {
                RouteSearch(error = "Something went wrong while looking for routes.")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun currentLocation(): LatLon? {
        val manager = app.getSystemService<LocationManager>() ?: return null
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { it in manager.allProviders && manager.isProviderEnabled(it) }
        return try {
            val recent = providers.mapNotNull { manager.getLastKnownLocation(it) }
                .filter { System.currentTimeMillis() - it.time < RECENT_MS }
                .maxByOrNull { it.time }
            val location = recent ?: providers.firstNotNullOfOrNull { provider ->
                withTimeoutOrNull(20_000) {
                    suspendCancellableCoroutine { continuation ->
                        LocationManagerCompat.getCurrentLocation(
                            manager, provider, null as android.os.CancellationSignal?, ContextCompat.getMainExecutor(app),
                        ) { if (continuation.isActive) continuation.resume(it) }
                    }
                }
            }
            location?.let { LatLon(it.latitude, it.longitude) }
        } catch (e: SecurityException) {
            null
        }
    }

    fun plan(route: SuggestedRoute?) {
        _plannedRoute.value = route
    }

    fun show(message: String) {
        _message.value = message
    }

    fun messageShown() {
        _message.value = null
    }

    private companion object {
        const val MAX_FILE_BYTES = 25 * 1024 * 1024
        const val HEALTH_DAYS = 7
        const val RECENT_MS = 2 * 60 * 1000L
    }
}
