package com.trackdaybuddy.app

import android.content.Intent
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
import com.trackdaybuddy.app.screens.AppShell
import com.trackdaybuddy.app.theme.TrackdayTheme
import kotlinx.coroutines.delay

/**
 * The app's one activity: a Compose host. What the screens show is decided in `ui/`,
 * what they do to the phone is in the controllers, and this class only wires the two.
 */
public class MainActivity : ComponentActivity() {

    private lateinit var home: HomeController
    private lateinit var sessions: SessionsController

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
        setContent {
            TrackdayTheme {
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
                    AppShell(
                        home = home,
                        sessions = sessions,
                        // Until the Compose debrief lands this opens the phase-0 screen.
                        onOpenSession = { row ->
                            startActivity(
                                Intent(this, DebriefActivity::class.java)
                                    .putExtra(DebriefActivity.EXTRA_SESSION_PATH, sessions.fileOf(row.entry).absolutePath),
                            )
                        },
                        onOpenSettings = {},
                    )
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
