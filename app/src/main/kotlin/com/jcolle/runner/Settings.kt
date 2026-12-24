package com.jcolle.runner

import android.content.Context
import androidx.core.content.edit
import com.jcolle.runner.core.DistanceUnit
import com.jcolle.runner.core.Profile
import com.jcolle.runner.core.WeightUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json

enum class Look(val label: String) { DARK("Dark"), LIGHT("Light"), PHONE("Same as phone") }

/** Settings stay on the phone, in the app's private storage, and are left out of backups. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _unit = MutableStateFlow(
        DistanceUnit.entries.firstOrNull { it.name == prefs.getString(UNIT, null) } ?: DistanceUnit.KM,
    )
    val unit: StateFlow<DistanceUnit> = _unit

    private val _routeKey = MutableStateFlow(prefs.getString(ROUTE_KEY, null).orEmpty())
    val routeKey: StateFlow<String> = _routeKey

    private val _weightUnit = MutableStateFlow(
        WeightUnit.entries.firstOrNull { it.name == prefs.getString(WEIGHT_UNIT, null) } ?: WeightUnit.KG,
    )
    val weightUnit: StateFlow<WeightUnit> = _weightUnit

    private val _hevyKey = MutableStateFlow(prefs.getString(HEVY_KEY, null).orEmpty())
    val hevyKey: StateFlow<String> = _hevyKey

    private val _coachKey = MutableStateFlow(prefs.getString(COACH_KEY, null).orEmpty())
    val coachKey: StateFlow<String> = _coachKey

    private val _look = MutableStateFlow(
        Look.entries.firstOrNull { it.name == prefs.getString(LOOK, null) } ?: Look.DARK,
    )
    val look: StateFlow<Look> = _look

    private val _profile = MutableStateFlow(
        prefs.getString(PROFILE, null)?.let { runCatching { json.decodeFromString(Profile.serializer(), it) }.getOrNull() } ?: Profile(),
    )
    val profile: StateFlow<Profile> = _profile

    fun setCoachKey(key: String) {
        prefs.edit { putString(COACH_KEY, key.trim()) }
        _coachKey.value = key.trim()
    }

    fun setLook(look: Look) {
        prefs.edit { putString(LOOK, look.name) }
        _look.value = look
    }

    fun setProfile(profile: Profile) {
        prefs.edit { putString(PROFILE, json.encodeToString(Profile.serializer(), profile)) }
        _profile.value = profile
    }

    fun setWeightUnit(unit: WeightUnit) {
        prefs.edit { putString(WEIGHT_UNIT, unit.name) }
        _weightUnit.value = unit
    }

    fun setHevyKey(key: String) {
        prefs.edit { putString(HEVY_KEY, key.trim()) }
        _hevyKey.value = key.trim()
    }

    fun setUnit(unit: DistanceUnit) {
        prefs.edit { putString(UNIT, unit.name) }
        _unit.value = unit
    }

    fun setRouteKey(key: String) {
        prefs.edit { putString(ROUTE_KEY, key.trim()) }
        _routeKey.value = key.trim()
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        const val COACH_KEY = "coach_key"
        const val LOOK = "look"
        const val PROFILE = "profile"
        const val UNIT = "unit"
        const val WEIGHT_UNIT = "weight_unit"
        const val HEVY_KEY = "hevy_key"
        const val ROUTE_KEY = "route_key"
    }
}
