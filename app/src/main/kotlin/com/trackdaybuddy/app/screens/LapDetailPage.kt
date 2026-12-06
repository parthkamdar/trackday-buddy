package com.trackdaybuddy.app.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.trackdaybuddy.app.R
import com.trackdaybuddy.app.RideLoader
import com.trackdaybuddy.app.components.CautionCard
import com.trackdaybuddy.app.components.EmbeddedView
import com.trackdaybuddy.app.components.FigureList
import com.trackdaybuddy.app.components.SectionLabel
import com.trackdaybuddy.app.theme.Figures
import com.trackdaybuddy.app.ui.Backdrops
import com.trackdaybuddy.app.ui.LapDetailScreen
import com.trackdaybuddy.app.ui.MapView
import com.trackdaybuddy.core.map.MapScene
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One lap: its time first and large, where it stands against the best, the lap's own
 * line on the map, then the figures. The map here is one of the two places the page
 * earns visual weight (the other is the lap list on the debrief).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LapDetailPage(
    path: String,
    lapIndex: Int,
    position: Int,
    total: Int,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val loaded by produceState<RideLoader.Lap?>(initialValue = null, path, lapIndex) {
        value = withContext(Dispatchers.Default) { RideLoader.loadLap(context, File(path), lapIndex, position, total) }
    }
    val pictureNotes = remember(path, lapIndex) { mutableStateListOf<String>() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.lap_title, position, total)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cd_back)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        val result = loaded
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val screen = result?.screen) {
                null, is LapDetailScreen.Loading -> Text(
                    stringResource(R.string.lap_loading),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
                is LapDetailScreen.Failed -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(screen.reason, style = MaterialTheme.typography.titleMedium)
                    if (screen.suggestion.isNotBlank()) {
                        Text(screen.suggestion, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                is LapDetailScreen.Ready -> LapContent(screen, result.scene, result, pictureNotes)
            }
        }
    }
}

@Composable
private fun LapContent(
    screen: LapDetailScreen.Ready,
    scene: MapScene?,
    loaded: RideLoader.Lap,
    pictureNotes: MutableList<String>,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (scene != null) {
            val activity = LocalContext.current.findActivity()
            EmbeddedView(
                factory = { ctx ->
                    MapView(ctx).also { view ->
                        view.scene = scene
                        val session = loaded.session
                        if (session != null) {
                            val frame = session.frame
                            val geo = scene.trajectory.map { frame.toGeo(it.enu) } + scene.centreline.map { frame.toGeo(it) }
                            Backdrops.bind(
                                activity = activity,
                                mapView = view,
                                ride = geo,
                                track = if (scene.centreline.isEmpty()) null else loaded.match?.track,
                                frame = frame,
                                note = { pictureNotes.add(it) },
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(320.dp),
            )
        }
        Column(
            Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(screen.time, style = Figures.Hero)
                Text(screen.trackName, style = MaterialTheme.typography.titleMedium)
                if (screen.standing.isNotBlank()) {
                    Text(screen.standing, style = Figures.Body, color = MaterialTheme.colorScheme.primary)
                }
            }
            if (screen.warning.isNotBlank()) CautionCard(screen.warning)
            if (screen.keptNote.isNotBlank()) {
                Text(screen.keptNote, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            for (section in screen.sections) {
                Column {
                    SectionLabel(section.title.lowercase().replaceFirstChar { it.uppercase() })
                    FigureList(section.lines)
                }
            }
            if (screen.notes.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SectionLabel(stringResource(R.string.lap_read_with))
                    for (n in screen.notes) {
                        Text("· $n", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionLabel(stringResource(R.string.lap_map_notes))
                Text(
                    MapScene.SAMPLING_NOTE,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                for (n in pictureNotes) {
                    Text(n, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
