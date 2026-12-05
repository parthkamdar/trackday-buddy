package com.trackdaybuddy.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.trackdaybuddy.app.screens.AppNav
import com.trackdaybuddy.app.theme.TrackdayTheme
import kotlinx.coroutines.delay

/**
 * The app's one activity: a Compose host. What the screens show is decided in `ui/`,
 * what they do to the phone is in the controllers, and this class only wires the two.
 */
public class MainActivity : ComponentActivity() {

    private lateinit var home: HomeController
    private lateinit var sessions: SessionsController
    private lateinit var tools: ToolsController
    private lateinit var prefs: AppPrefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        home = HomeController(this)
        sessions = SessionsController(
            activity = this,
            sessionsDir = home::sessionsDir,
            isRecording = { home.recording },
            riderLabel = { home.setup.riderLabel },
            log = home::appendLog,
        )
        tools = ToolsController(this, home)
        prefs = AppPrefs(this)
        setContent {
            TrackdayTheme(dynamicColor = prefs.dynamicColour) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    // The capture service's state is two plain statics, so re-read them on
                    // a short tick while the screen is in front.
                    LifecycleResumeEffect(Unit) {
                        home.onResume()
                        onPauseOrDispose { }
                    }
                    LaunchedEffect(Unit) {
                        while (true) {
                            home.poll()
                            delay(if (home.recording) 500L else 1_000L)
                        }
                    }
                    AppNav(home, sessions, tools, prefs)
                }
            }
        }
    }

    override fun onDestroy() {
        home.onDestroy()
        sessions.onDestroy()
        super.onDestroy()
    }
}
