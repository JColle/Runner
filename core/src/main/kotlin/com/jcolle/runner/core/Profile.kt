package com.jcolle.runner.core

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
enum class Experience(val label: String) {
    NEW("Just starting"),
    UNDER_YEAR("Under a year"),
    ONE_TO_THREE("1 to 3 years"),
    OVER_THREE("Over 3 years"),
}

/** What the runner told the app about themselves. Everything is optional. */
@Serializable
data class Profile(
    val birthYear: Int? = null,
    val heightCm: Double? = null,
    val weightKg: Double? = null,
    val experience: Experience? = null,
    val goal: String = "",
) {
    /** Can be a year too high before this year's birthday, which is close enough for training advice. */
    fun age(currentYear: Int): Int? = birthYear?.let { currentYear - it }?.takeIf { it in 5..110 }

    /** An estimate from age (Tanaka's formula). Real maximums are often 10 beats higher or lower. */
    fun maxHeartRate(currentYear: Int): Int? = age(currentYear)?.let { (208 - 0.7 * it).roundToInt() }

    /** Running burns close to one kilocalorie for each kilogram and kilometre. */
    fun kcalFor(distanceM: Double): Int? = weightKg?.let { (it * distanceM / 1000).roundToInt() }

    val isEmpty: Boolean get() = this == Profile()
}
