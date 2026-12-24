package com.jcolle.runner

import android.app.Application
import com.jcolle.runner.core.CoachStore
import com.jcolle.runner.core.GymStore
import com.jcolle.runner.core.RouteStore
import com.jcolle.runner.core.RunStore
import com.jcolle.runner.core.SuggestedRoute
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

class RunnerApp : Application() {
    val store by lazy { RunStore(File(filesDir, "runs")) }
    val gym by lazy { GymStore(File(filesDir, "gym/hevy.json")) }
    val routes by lazy { RouteStore(File(filesDir, "routes")) }
    val coach by lazy { CoachStore(File(filesDir, "coach")) }
    val settings by lazy { Settings(this) }

    /** The route to show on the recording map and to stay on while recording. */
    val plannedRoute = MutableStateFlow<SuggestedRoute?>(null)

    /** Tests point this at a server of their own. */
    var coachUrl: String? = null
}
