package com.jcolle.runner

import android.content.Context
import android.content.Intent
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import java.time.LocalDate
import java.time.Period

/** One day of steps and food. A null value means that no app recorded any that day. */
data class HealthDay(
    val date: LocalDate,
    val steps: Long? = null,
    val kcal: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
)

data class Meal(val label: String, val time: Instant, val kcal: Double?)

/**
 * Reads steps and meals from Health Connect, the shared health store on Android. MyFitnessPal
 * puts meals there, and Health Sync can put steps from a Huawei watch there. This app only reads.
 */
class HealthData(private val context: Context) {
    enum class Availability { READY, NEEDS_UPDATE, MISSING }

    val availability: Availability
        get() = when (HealthConnectClient.getSdkStatus(context)) {
            HealthConnectClient.SDK_AVAILABLE -> Availability.READY
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Availability.NEEDS_UPDATE
            else -> Availability.MISSING
        }

    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    suspend fun granted(): Set<String> = client.permissionController.getGrantedPermissions()

    fun manageIntent(): Intent = HealthConnectClient.getHealthConnectManageDataIntent(context)

    /** The [count] days up to and including [today], oldest first. */
    suspend fun days(today: LocalDate, count: Int, granted: Set<String>): List<HealthDay> {
        val first = today.minusDays(count - 1L)
        val steps = if (READ_STEPS in granted) byDay(first, today, setOf(StepsRecord.COUNT_TOTAL)) else emptyMap()
        val food = if (READ_NUTRITION in granted) byDay(first, today, FOOD_METRICS) else emptyMap()
        return (0L until count).map { offset ->
            val date = first.plusDays(offset)
            HealthDay(
                date = date,
                steps = steps[date]?.get(StepsRecord.COUNT_TOTAL),
                kcal = food[date]?.get(NutritionRecord.ENERGY_TOTAL)?.inKilocalories,
                proteinG = food[date]?.get(NutritionRecord.PROTEIN_TOTAL)?.inGrams,
                carbsG = food[date]?.get(NutritionRecord.TOTAL_CARBOHYDRATE_TOTAL)?.inGrams,
                fatG = food[date]?.get(NutritionRecord.TOTAL_FAT_TOTAL)?.inGrams,
            )
        }
    }

    suspend fun meals(date: LocalDate, granted: Set<String>): List<Meal> {
        if (READ_NUTRITION !in granted) return emptyList()
        val request = ReadRecordsRequest(
            NutritionRecord::class,
            TimeRangeFilter.between(date.atStartOfDay(), date.plusDays(1).atStartOfDay()),
        )
        return client.readRecords(request).records.map { record ->
            Meal(record.name?.takeIf { it.isNotBlank() } ?: mealName(record.mealType), record.startTime, record.energy?.inKilocalories)
        }
    }

    /** Health Connect adds up each day itself, and doesn't count steps twice if two apps report them. */
    private suspend fun byDay(first: LocalDate, last: LocalDate, metrics: Set<AggregateMetric<*>>): Map<LocalDate, AggregationResult> =
        client.aggregateGroupByPeriod(
            AggregateGroupByPeriodRequest(
                metrics = metrics,
                timeRangeFilter = TimeRangeFilter.between(first.atStartOfDay(), last.plusDays(1).atStartOfDay()),
                timeRangeSlicer = Period.ofDays(1),
            ),
        ).associate { it.startTime.toLocalDate() to it.result }

    private fun mealName(type: Int) = when (type) {
        MealType.MEAL_TYPE_BREAKFAST -> "Breakfast"
        MealType.MEAL_TYPE_LUNCH -> "Lunch"
        MealType.MEAL_TYPE_DINNER -> "Dinner"
        MealType.MEAL_TYPE_SNACK -> "Snack"
        else -> "Meal"
    }

    companion object {
        val READ_STEPS = HealthPermission.getReadPermission(StepsRecord::class)
        val READ_NUTRITION = HealthPermission.getReadPermission(NutritionRecord::class)
        val PERMISSIONS = setOf(READ_STEPS, READ_NUTRITION)

        private val FOOD_METRICS = setOf(
            NutritionRecord.ENERGY_TOTAL,
            NutritionRecord.PROTEIN_TOTAL,
            NutritionRecord.TOTAL_CARBOHYDRATE_TOTAL,
            NutritionRecord.TOTAL_FAT_TOTAL,
        )
    }
}
