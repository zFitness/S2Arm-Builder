package com.s2a.builder

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.Color
import com.s2a.builder.ui.BuildScreen
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {

    private lateinit var paths: AppPaths
    private lateinit var env: Env
    private lateinit var runner: BuildRunner

    /** -1: preparing; 0..99: unpacking the environment; 100: ready (or failed — the page shows the error) */
    private val envProgress = mutableIntStateOf(-1)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        paths = AppPaths(this)
        env = Env(this, paths)
        runner = BuildRunner(this, paths, env)
        // The environment's preparation is a plain background thread, started once — not a composition side effect.
        thread {
            try {
                if (env.needsRebuild()) env.rebuild { p -> envProgress.intValue = p }
            } catch (e: Exception) {
                runner.failEnv(e)
            }
            envProgress.intValue = 100
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Color(0xFF101418))) {
                BuildScreen(env, envProgress.intValue, runner)
            }
        }
    }
}
