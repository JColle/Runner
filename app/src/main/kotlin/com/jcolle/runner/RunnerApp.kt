package com.jcolle.runner

import android.app.Application
import com.jcolle.runner.core.GymStore
import com.jcolle.runner.core.RunStore
import java.io.File

class RunnerApp : Application() {
    val store by lazy { RunStore(File(filesDir, "runs")) }
    val gym by lazy { GymStore(File(filesDir, "gym/hevy.json")) }
    val settings by lazy { Settings(this) }
}
