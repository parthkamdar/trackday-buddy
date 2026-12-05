package com.trackdaybuddy.app.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.trackdaybuddy.app.HomeController
import com.trackdaybuddy.app.R
import com.trackdaybuddy.app.SessionsController

private enum class Tab { RECORD, SESSIONS }

/**
 * The two places a rider lives: Record, and what they recorded. Everything else is
 * reached from one of them.
 *
 * The bar disappears while recording, so there is nothing to wander into with the phone
 * about to go in a pocket, and nothing competing with Stop.
 */
@Composable
internal fun AppShell(
    home: HomeController,
    sessions: SessionsController,
    onOpenSession: (SessionsController.Row) -> Unit,
    onOpenSettings: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.RECORD) }
    LaunchedEffect(tab, home.recording, home.justStopped) {
        if (!home.recording) sessions.refresh()
    }
    Scaffold(
        bottomBar = {
            if (!home.recording) {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == Tab.RECORD,
                        onClick = { tab = Tab.RECORD },
                        icon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                        label = { Text(stringResource(R.string.tab_record)) },
                    )
                    NavigationBarItem(
                        selected = tab == Tab.SESSIONS,
                        onClick = { tab = Tab.SESSIONS },
                        icon = { Icon(Icons.Filled.List, contentDescription = null) },
                        label = { Text(stringResource(R.string.tab_sessions)) },
                    )
                }
            }
        },
    ) { padding ->
        when (tab) {
            Tab.RECORD -> RecordScreen(
                home = home,
                onOpenSessions = { tab = Tab.SESSIONS },
                onOpenSettings = onOpenSettings,
                modifier = Modifier.padding(padding),
            )
            Tab.SESSIONS -> SessionsScreen(sessions, onOpenSession, Modifier.padding(padding))
        }
    }
}
