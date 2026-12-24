package com.jcolle.runner.core

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.MessageCreateParams
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

@Serializable
data class RunReview(
    val headline: String,
    @SerialName("went_well") val wentWell: List<String>,
    @SerialName("to_improve") val toImprove: List<String>,
    @SerialName("next_run") val nextRun: String,
)

@Serializable
data class PlannedSession(val day: String, val title: String, val details: String)

@Serializable
data class WeekPlan(val summary: String, val recommendations: List<String>, val sessions: List<PlannedSession>)

class CoachException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Everything the coach is told. It has no positions, so nobody can tell where the runner lives. */
class CoachContext(
    private val profile: Profile,
    private val runs: List<RunSummary>,
    private val gym: List<GymWorkout>,
    private val unit: DistanceUnit,
    private val today: LocalDate,
    private val zone: ZoneId,
) {
    fun forRun(run: Run): String = buildString {
        appendLine("Review this run.")
        appendLine()
        appendLine("<run>")
        appendLine(line(run.summary))
        appendLine("Splits: " + RunStats.splits(run.points, unit.meters).joinToString { unit.pace(it.paceMsPerM) })
        val efforts = Analysis.bestEfforts(run.points)
        if (efforts.isNotEmpty()) appendLine("Fastest stretches: " + efforts.entries.joinToString { "${it.key.label} ${formatDuration(it.value)}" })
        profile.maxHeartRate(today.year)?.let { max ->
            Analysis.zoneTimes(run.points, max)?.let { zones ->
                appendLine("Minutes in heart rate zones 1 to 5 (zones use an estimated maximum of $max): " + zones.joinToString { (it / 60_000).toString() })
            }
        }
        appendLine("</run>")
        appendLine()
        // Only what came before, so a review of an old run isn't judged on later ones.
        append(background(runs.filter { it.startMs < run.summary.startMs }))
    }

    fun forWeek(): String = buildString {
        appendLine("Look at my training so far and plan my next 7 days, starting tomorrow.")
        appendLine()
        append(background(runs))
    }

    private fun background(earlier: List<RunSummary>): String = buildString {
        appendLine("<runner>")
        appendLine("Today: ${today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)} $today")
        profile.age(today.year)?.let { appendLine("Age: $it") }
        profile.heightCm?.let { appendLine("Height: ${it.roundToInt()} cm") }
        profile.weightKg?.let { appendLine("Weight: ${it.roundToInt()} kg") }
        profile.experience?.let { appendLine("Has been running: ${it.label.lowercase()}") }
        if (profile.goal.isNotBlank()) appendLine("Goal: ${profile.goal}")
        appendLine("Use ${if (unit == DistanceUnit.KM) "kilometres" else "miles"}.")
        appendLine("</runner>")
        appendLine()
        appendLine("<earlier_runs>")
        val recent = earlier.sortedByDescending { it.startMs }.take(MAX_RUNS)
        if (recent.isEmpty()) appendLine("None recorded in this app.") else recent.forEach { appendLine(line(it)) }
        appendLine("</earlier_runs>")
        val lifting = gym.filter { date(it.startMs) in today.minusDays(GYM_DAYS)..today }
        if (lifting.isNotEmpty()) {
            appendLine()
            appendLine("<gym_last_two_weeks>")
            lifting.forEach { workout ->
                appendLine("${date(workout.startMs)}: ${workout.title}, ${workout.workingSets} sets (${workout.exercises.joinToString { it.title }})")
            }
            appendLine("</gym_last_two_weeks>")
        }
    }

    private fun line(run: RunSummary): String = buildList {
        add("${date(run.startMs)}: ${unit.distance(run.distanceM)} in ${formatDuration(run.durationMs)}")
        add(unit.pace(paceMsPerM(run.distanceM, run.durationMs)))
        add("${unit.elevation(run.ascentM)} climb")
        run.averageHeartRate?.let { add("average heart rate $it") }
    }.joinToString()

    private fun date(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    private companion object {
        const val MAX_RUNS = 30
        const val GYM_DAYS = 14L
    }
}

/** Asks Claude for feedback, with the runner's own Anthropic API key. Calls block. */
class Coach(private val client: AnthropicClient) : AutoCloseable {
    constructor(apiKey: String, baseUrl: String? = null) : this(
        AnthropicOkHttpClient.builder()
            .apiKey(apiKey)
            .timeout(Duration.ofMinutes(3))
            .apply { if (baseUrl != null) baseUrl(baseUrl) }
            .build(),
    )

    fun review(context: CoachContext, run: Run): RunReview =
        ask(context.forRun(run), REVIEW_SCHEMA, RunReview.serializer())

    fun plan(context: CoachContext): WeekPlan =
        ask(context.forWeek(), PLAN_SCHEMA, WeekPlan.serializer())

    override fun close() = client.close()

    private fun <T> ask(question: String, schema: Map<String, Any>, reader: DeserializationStrategy<T>): T {
        val params = MessageCreateParams.builder()
            .model(MODEL)
            .maxTokens(16_000)
            .system(SYSTEM)
            .outputConfig(
                BetaOutputConfig.builder()
                    .effort(BetaOutputConfig.Effort.MEDIUM)
                    .format(
                        BetaJsonOutputFormat.builder()
                            .schema(
                                BetaJsonOutputFormat.Schema.builder()
                                    .putAllAdditionalProperties(schema.mapValues { JsonValue.from(it.value) })
                                    .build(),
                            )
                            .build(),
                    )
                    .build(),
            )
            // If a safety check wrongly turns a question down, another Claude model answers it.
            .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
            .fallbacksDefault()
            .addUserMessage(question)
            .build()
        val response = try {
            client.beta().messages().create(params)
        } catch (e: UnauthorizedException) {
            throw CoachException("Anthropic didn't accept your key. Check it in Settings.", e)
        } catch (e: PermissionDeniedException) {
            throw CoachException("Your Anthropic key isn't allowed to use this model.", e)
        } catch (e: RateLimitException) {
            throw CoachException("The coach is busy. Try again in a minute.", e)
        } catch (e: AnthropicServiceException) {
            val credit = e.message.orEmpty().contains("credit balance", ignoreCase = true)
            throw CoachException(
                if (credit) "Your Anthropic account is out of credit. Add some at platform.claude.com."
                else "The coach had a problem (error ${e.statusCode()}). Try again later.",
                e,
            )
        } catch (e: AnthropicIoException) {
            throw CoachException("Couldn't reach the coach. Check your connection.", e)
        }
        when (response.stopReason().orElse(null)) {
            BetaStopReason.END_TURN -> Unit
            BetaStopReason.REFUSAL -> throw CoachException("The coach couldn't answer that one.")
            else -> throw CoachException("The coach's answer was cut short. Try again.")
        }
        val text = response.content().mapNotNull { it.text().orElse(null)?.text() }.lastOrNull().orEmpty()
        return try {
            json.decodeFromString(reader, text)
        } catch (e: SerializationException) {
            throw CoachException("The coach's answer couldn't be read. Try again.", e)
        }
    }

    private companion object {
        const val MODEL = "claude-opus-5-6"

        val json = Json { ignoreUnknownKeys = true }

        val SYSTEM = """
            You are a running coach inside a personal running app. You write to the runner as "you", in plain, warm, direct language.

            Base every point on the numbers you were given, and quote the ones that matter. Don't guess at things you weren't told, such as weather, sleep or how the run felt. If there is little history, say what you can't judge yet.

            Fit your advice to the runner's age, weight and experience when you have them, and count gym work as training load. Build up gradually and keep most running easy. Judge easy effort by whether they could hold a conversation, because the heart rate zones are only estimates. Never comment on weight as something to change unless their goal is about it.

            You aren't a doctor. Suggest seeing one only when the numbers or the goal give a reason to.

            Keep each point to one or two short sentences.
        """.trimIndent()

        fun string(description: String) = mapOf("type" to "string", "description" to description)
        fun list(description: String, items: Map<String, Any> = mapOf("type" to "string")) =
            mapOf("type" to "array", "description" to description, "items" to items)

        fun record(vararg fields: Pair<String, Map<String, Any>>): Map<String, Any> = mapOf(
            "type" to "object",
            "properties" to mapOf(*fields),
            "required" to fields.map { it.first },
            "additionalProperties" to false,
        )

        val REVIEW_SCHEMA = record(
            "headline" to string("The main takeaway from this run, in one sentence"),
            "went_well" to list("One to three things that went well"),
            "to_improve" to list("One or two things to work on"),
            "next_run" to string("What to do for the next run: distance, effort and when"),
        )

        val PLAN_SCHEMA = record(
            "summary" to string("How training is going, in two or three sentences"),
            "recommendations" to list("Two to four recommendations, most important first"),
            "sessions" to list(
                "One entry for each of the next 7 days, in order, rest days included",
                record(
                    "day" to string("Day of the week"),
                    "title" to string("A few words, such as Easy run or Rest"),
                    "details" to string("Distance and effort, or what to do instead"),
                ),
            ),
        )
    }
}

/** Keeps the coach's answers, so opening a run again doesn't pay for another one. */
class CoachStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    data class SavedPlan(val createdMs: Long, val plan: WeekPlan)

    private fun reviewFile(runId: String) = File(dir, "$runId.review.json")
    private val planFile = File(dir, "plan.json")

    fun review(runId: String): RunReview? = read(reviewFile(runId), RunReview.serializer())
    fun plan(): SavedPlan? = read(planFile, SavedPlan.serializer())

    fun saveReview(runId: String, review: RunReview) = write(reviewFile(runId), json.encodeToString(RunReview.serializer(), review))
    fun savePlan(plan: SavedPlan) = write(planFile, json.encodeToString(SavedPlan.serializer(), plan))

    fun deleteReview(runId: String) {
        reviewFile(runId).delete()
    }

    private fun <T> read(file: File, reader: DeserializationStrategy<T>): T? =
        if (!file.exists()) null else runCatching { json.decodeFromString(reader, file.readText()) }.getOrNull()

    private fun write(file: File, text: String) {
        dir.mkdirs()
        file.writeText(text)
    }
}
