package com.jcolle.runner.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

@Serializable
data class GymSet(
    val type: String = "normal",
    @SerialName("weight_kg") val weightKg: Double? = null,
    val reps: Double? = null,
    @SerialName("distance_meters") val distanceM: Double? = null,
    @SerialName("duration_seconds") val durationS: Double? = null,
    val rpe: Double? = null,
)

@Serializable
data class GymExercise(
    val title: String,
    @SerialName("exercise_template_id") val templateId: String = "",
    val notes: String? = null,
    val sets: List<GymSet> = emptyList(),
)

@Serializable
data class GymWorkout(
    val id: String,
    val title: String = "Workout",
    @SerialName("start_time") val startTime: String,
    @SerialName("end_time") val endTime: String,
    val exercises: List<GymExercise> = emptyList(),
) {
    val startMs: Long get() = OffsetDateTime.parse(startTime).toInstant().toEpochMilli()
    val durationMs: Long get() = OffsetDateTime.parse(endTime).toInstant().toEpochMilli() - startMs
    val workingSets: Int get() = exercises.sumOf { exercise -> exercise.sets.count { it.type != WARMUP } }

    /** Weight times repetitions, added up. Warm-up sets don't count. */
    val volumeKg: Double
        get() = exercises.sumOf { exercise ->
            exercise.sets.filter { it.type != WARMUP }.sumOf { (it.weightKg ?: 0.0) * (it.reps ?: 0.0) }
        }

    private companion object {
        const val WARMUP = "warmup"
    }
}

data class GymWeek(val weekStart: LocalDate, val volumeKg: Double, val workouts: Int)

/** Totals for the last [weeks] weeks, oldest first, with empty weeks included. */
fun gymWeeks(workouts: List<GymWorkout>, today: LocalDate, zone: ZoneId, weeks: Int = 8): List<GymWeek> {
    val byWeek = workouts.groupBy { weekOf(Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate()) }
    return (weeks - 1 downTo 0).map { back ->
        val start = weekOf(today).minusWeeks(back.toLong())
        val inWeek = byWeek[start].orEmpty()
        GymWeek(start, inWeek.sumOf { it.volumeKg }, inWeek.size)
    }
}

class HevyException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** What changed in Hevy since the last sync. */
data class HevyChanges(val updated: List<GymWorkout>, val deletedIds: Set<String>)

/** Reads workouts from Hevy's official API, which needs a key from a Hevy Pro account. Calls block. */
class HevyClient(
    private val http: OkHttpClient,
    private val apiKey: String,
    private val baseUrl: HttpUrl = "https://api.hevyapp.com/".toHttpUrl(),
) {
    @Serializable
    private data class WorkoutPage(
        @SerialName("page_count") val pageCount: Int = 0,
        val workouts: List<GymWorkout> = emptyList(),
    )

    @Serializable
    private data class Event(val type: String, val id: String? = null, val workout: GymWorkout? = null)

    @Serializable
    private data class EventPage(
        @SerialName("page_count") val pageCount: Int = 0,
        val events: List<Event> = emptyList(),
    )

    fun allWorkouts(): List<GymWorkout> {
        val workouts = mutableListOf<GymWorkout>()
        var page = 1
        do {
            val body = get("v1/workouts", page) ?: break
            val result = decode { json.decodeFromString(WorkoutPage.serializer(), body) }
            workouts += result.workouts
        } while (page++ < result.pageCount)
        return workouts
    }

    fun changesSince(since: Instant): HevyChanges {
        val updated = LinkedHashMap<String, GymWorkout>()
        val deleted = HashSet<String>()
        var page = 1
        do {
            val body = get("v1/workouts/events", page, since) ?: break
            val result = decode { json.decodeFromString(EventPage.serializer(), body) }
            // Newest events come first, so the first one for a workout is the one that counts.
            for (event in result.events) {
                val workout = event.workout
                if (event.type == "updated" && workout != null) {
                    if (workout.id !in deleted) updated.putIfAbsent(workout.id, workout)
                } else if (event.type == "deleted" && event.id != null) {
                    if (event.id !in updated) deleted += event.id
                }
            }
        } while (page++ < result.pageCount)
        return HevyChanges(updated.values.toList(), deleted)
    }

    /** Returns null when the page doesn't exist, which is how Hevy answers for an empty account. */
    private fun get(path: String, page: Int, since: Instant? = null): String? {
        val url = baseUrl.newBuilder().addPathSegments(path)
            .addQueryParameter("page", page.toString())
            .addQueryParameter("pageSize", "10")
            .apply { if (since != null) addQueryParameter("since", since.toString()) }
            .build()
        val (code, body) = try {
            http.newCall(Request.Builder().url(url).header("api-key", apiKey).build())
                .execute().use { it.code to it.body?.string().orEmpty() }
        } catch (e: IOException) {
            throw HevyException("Couldn't reach Hevy. Check your connection.", e)
        }
        return when (code) {
            200 -> body
            404 -> null
            401, 403 -> throw HevyException("Hevy didn't accept your key. Check it in Settings.")
            429 -> throw HevyException("Hevy is limiting requests. Try again in a few minutes.")
            else -> throw HevyException("Hevy had a problem (error $code). Try again later.")
        }
    }

    private inline fun <T> decode(block: () -> T): T = try {
        block()
    } catch (e: IllegalArgumentException) {
        throw HevyException("Hevy sent an answer the app can't read.", e)
    }

    private companion object {
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
    }
}

/** A copy of the Hevy workouts on the phone, so they show up offline and syncs stay small. */
class GymStore(private val file: File) {
    @Serializable
    private data class Saved(val syncedAtMs: Long, val workouts: List<GymWorkout>)

    private val json = Json { ignoreUnknownKeys = true }

    private fun read(): Saved? =
        if (!file.exists()) null
        else runCatching { json.decodeFromString(Saved.serializer(), file.readText()) }.getOrNull()

    /** Newest first. */
    @Synchronized
    fun workouts(): List<GymWorkout> = read()?.workouts.orEmpty()

    /** Fetches everything the first time and only changes after that. Blocking. */
    @Synchronized
    fun sync(client: HevyClient, now: Instant): List<GymWorkout> {
        val saved = read()
        val workouts = if (saved == null) {
            client.allWorkouts()
        } else {
            // Overlap a little, in case this phone's clock is ahead of Hevy's.
            val changes = client.changesSince(Instant.ofEpochMilli(saved.syncedAtMs).minusSeconds(OVERLAP_S))
            val replaced = changes.updated.map { it.id }.toSet() + changes.deletedIds
            saved.workouts.filter { it.id !in replaced } + changes.updated
        }.sortedByDescending { it.startMs }

        file.parentFile?.mkdirs()
        val temp = File(file.path + ".tmp")
        temp.writeText(json.encodeToString(Saved.serializer(), Saved(now.toEpochMilli(), workouts)))
        if (!temp.renameTo(file)) throw HevyException("Couldn't save your Hevy workouts on this phone.")
        return workouts
    }

    private companion object {
        const val OVERLAP_S = 600L
    }
}
