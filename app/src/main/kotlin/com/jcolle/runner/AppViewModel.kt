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
import com.jcolle.runner.core.Analysis
import com.jcolle.runner.core.Coach
import com.jcolle.runner.core.CoachContext
import com.jcolle.runner.core.CoachException
import com.jcolle.runner.core.CoachStore
import com.jcolle.runner.core.Effort
import com.jcolle.runner.core.GymWorkout
import com.jcolle.runner.core.HevyClient
import com.jcolle.runner.core.HevyException
import com.jcolle.runner.core.LatLon
import com.jcolle.runner.core.RecorderState
import com.jcolle.runner.core.RouteDraft
import com.jcolle.runner.core.RouteException
import com.jcolle.runner.core.RouteLeg
import com.jcolle.runner.core.RouteService
import com.jcolle.runner.core.Run
import com.jcolle.runner.core.RunReview
import com.jcolle.runner.core.RunSource
import com.jcolle.runner.core.RunSummary
import com.jcolle.runner.core.SavedRoute
import com.jcolle.runner.core.SuggestedRoute
import com.jcolle.runner.core.TrackFileException
import com.jcolle.runner.core.TrackFileParser
import com.jcolle.runner.core.VisitedGround
import com.jcolle.runner.core.toLatLon
import com.jcolle.runner.ui.RouteImages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.random.Random

data class RouteSearch(
    val loading: Boolean = false,
    val routes: List<SuggestedRoute> = emptyList(),
    val error: String? = null,
)

/** The route being drawn. [loading] is true while the way to the last tap is being looked up. */
data class DrawState(val draft: RouteDraft = RouteDraft(), val loading: Boolean = false)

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

/** The coach's word on the open run. */
data class ReviewState(val review: RunReview? = null, val loading: Boolean = false, val error: String? = null)

data class PlanState(val saved: CoachStore.SavedPlan? = null, val loading: Boolean = false, val error: String? = null)

/** The fastest time over a distance, and the run it came from. */
data class Best(val effort: Effort, val timeMs: Long, val run: RunSummary)

/** The run's line on the map, with a gap wherever it was paused. */
fun Run.parts(): List<List<LatLon>> = points.groupBy { it.segment }.values.map { part -> part.map { it.toLatLon() } }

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

    private val _draw = MutableStateFlow(DrawState())
    val draw: StateFlow<DrawState> = _draw

    /** Quick taps wait for each other here, because each leg starts where the last one ended. */
    private val drawing = Mutex()
    private val drawJobs = SupervisorJob(viewModelScope.coroutineContext[Job])

    private val _savedRoutes = MutableStateFlow<List<SavedRoute>>(emptyList())
    val savedRoutes: StateFlow<List<SavedRoute>> = _savedRoutes

    val plannedRoute: StateFlow<SuggestedRoute?> = app.plannedRoute

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val _gym = MutableStateFlow(GymState())
    val gym: StateFlow<GymState> = _gym

    private val _review = MutableStateFlow(ReviewState())
    val review: StateFlow<ReviewState> = _review

    /** Runs the coach is looking at now, so that closing and opening one doesn't pay for a second answer. */
    private val reviewing = mutableSetOf<String>()

    private val _plan = MutableStateFlow(PlanState())
    val plan: StateFlow<PlanState> = _plan

    private val _bests = MutableStateFlow<List<Best>>(emptyList())
    val bests: StateFlow<List<Best>> = _bests
    private val effortsByRun = mutableMapOf<String, Map<Effort, Long>>()

    val healthData = HealthData(application)
    private val _health = MutableStateFlow(HealthState())
    val health: StateFlow<HealthState> = _health

    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()

    init {
        viewModelScope.launch { _savedRoutes.value = withContext(Dispatchers.IO) { app.routes.list() } }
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
                    app.plannedRoute.value = null
                    show(run)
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
        if (run == null) _message.value = "That run couldn't be opened." else show(run)
    }

    private suspend fun show(run: Run) {
        val id = run.summary.id
        _review.value = ReviewState(withContext(Dispatchers.IO) { app.coach.review(id) }, loading = id in reviewing)
        _openRun.value = run
    }

    suspend fun track(id: String): List<List<LatLon>> = withContext(Dispatchers.IO) {
        runCatching { store.load(id) }.getOrNull()?.parts() ?: emptyList()
    }

    /** Puts an old run on the recording map as the route to follow. */
    fun runAgain(run: Run) =
        plan(SuggestedRoute(run.points.map { it.toLatLon() }, run.summary.distanceM, run.summary.ascentM, newShare = 0.0))

    fun loadCoach() = viewModelScope.launch {
        val saved = withContext(Dispatchers.IO) { app.coach.plan() }
        _plan.update { if (it.loading || it.saved != null) it else it.copy(saved = saved) }
        val runs = _runs.value
        _bests.value = withContext(Dispatchers.Default) {
            val efforts = runs.associateWith { run ->
                synchronized(effortsByRun) { effortsByRun[run.id] }
                    ?: runCatching { store.load(run.id) }.getOrNull()?.let { Analysis.bestEfforts(it.points) }.orEmpty()
                        .also { synchronized(effortsByRun) { effortsByRun[run.id] = it } }
            }
            Effort.entries.mapNotNull { effort ->
                efforts.mapNotNull { (run, times) -> times[effort]?.let { Best(effort, it, run) } }.minByOrNull { it.timeMs }
            }
        }
    }

    fun askForReview(run: Run) {
        if (!reviewing.add(run.summary.id)) return
        _review.value = ReviewState(loading = true)
        viewModelScope.launch {
            val answer = ask { coach, context ->
                coach.review(context, run).also { app.coach.saveReview(run.summary.id, it) }
            }
            reviewing -= run.summary.id
            // The answer is saved either way, but another run may be open by now.
            if (_openRun.value?.summary?.id == run.summary.id) {
                _review.value = ReviewState(answer.getOrNull(), error = answer.exceptionOrNull()?.message)
            }
        }
    }

    fun askForPlan() {
        if (_plan.value.loading) return
        _plan.value = _plan.value.copy(loading = true, error = null)
        viewModelScope.launch {
            val answer = ask { coach, context ->
                CoachStore.SavedPlan(System.currentTimeMillis(), coach.plan(context)).also(app.coach::savePlan)
            }
            _plan.value = PlanState(answer.getOrNull() ?: _plan.value.saved, error = answer.exceptionOrNull()?.message)
        }
    }

    /** Failures come back with a message that can be shown. */
    private suspend fun <T> ask(question: (Coach, CoachContext) -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            val context = CoachContext(
                settings.profile.value, store.list(), app.gym.workouts(), settings.unit.value, LocalDate.now(), ZoneId.systemDefault(),
            )
            Result.success(Coach(settings.coachKey.value, app.coachUrl).use { question(it, context) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: CoachException) {
            Log.w("AppViewModel", "The coach didn't answer", e)
            Result.failure(e)
        } catch (e: Exception) {
            Log.w("AppViewModel", "The coach failed", e)
            Result.failure(CoachException("Something went wrong while asking the coach.", e))
        }
    }

    fun planSaved(route: SavedRoute) = plan(SuggestedRoute(route.points, route.distanceM, route.ascentM, newShare = 0.0))

    fun closeRun() {
        _openRun.value = null
    }

    fun delete(id: String) = viewModelScope.launch {
        withContext(Dispatchers.IO) {
            store.delete(id)
            app.coach.deleteReview(id)
            RouteImages.delete(app, id)
        }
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
                    RouteService(http, settings.routeKey.value)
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

    /** Adds a tap to the drawn route: along paths, or in a straight line when [followPaths] is off. */
    fun drawTo(place: LatLon, followPaths: Boolean) {
        viewModelScope.launch(drawJobs) {
            drawing.withLock {
                val draft = _draw.value.draft
                val from = draft.stops.lastOrNull()
                if (from == null) {
                    _draw.value = DrawState(draft.start(place))
                    return@withLock
                }
                _draw.value = DrawState(draft, loading = true)
                val leg = try {
                    if (!followPaths) RouteLeg.straight(from, place)
                    else withContext(Dispatchers.IO) { RouteService(http, settings.routeKey.value).between(from, place) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _message.value = (e as? RouteException)?.message ?: "Something went wrong while drawing the route."
                    null
                }
                _draw.value = DrawState(if (leg == null) draft else draft.plus(leg))
            }
        }
    }

    fun undoDrawing() {
        // While a leg is being looked up, that's the one to take back.
        val waiting = _draw.value.loading
        drawJobs.cancelChildren()
        _draw.update { DrawState(if (waiting) it.draft else it.draft.undo()) }
    }

    fun clearDrawing() {
        drawJobs.cancelChildren()
        _draw.value = DrawState()
    }

    fun saveRoute(name: String, points: List<LatLon>, distanceM: Double, ascentM: Double?) = viewModelScope.launch {
        val now = System.currentTimeMillis()
        val route = SavedRoute("route-$now", name.trim().ifEmpty { "My route" }, now, points, distanceM, ascentM)
        _message.value = try {
            _savedRoutes.value = withContext(Dispatchers.IO) {
                app.routes.save(route)
                app.routes.list()
            }
            "Saved to your routes."
        } catch (e: java.io.IOException) {
            "The route couldn't be saved."
        }
    }

    fun deleteRoute(id: String) = viewModelScope.launch {
        _savedRoutes.value = withContext(Dispatchers.IO) {
            app.routes.delete(id)
            RouteImages.delete(app, id)
            app.routes.list()
        }
    }

    fun plan(route: SuggestedRoute?) {
        app.plannedRoute.value = route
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
