package com.trackdaybuddy.app.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.trackdaybuddy.app.MapController
import com.trackdaybuddy.app.R
import com.trackdaybuddy.app.components.CautionCard
import com.trackdaybuddy.app.components.EmbeddedView
import com.trackdaybuddy.app.theme.semantic
import com.trackdaybuddy.app.ui.MapView
import com.trackdaybuddy.app.ui.StartFinishText
import java.io.File
import kotlin.concurrent.thread

/**
 * The ride on a map. The map itself is the existing [MapView], wrapped as it is: the
 * tiled backdrop, the speed-coloured line and the pinch and drag handling were built and
 * checked over several sessions, and the alignment of line to imagery in particular was
 * hard won, so none of it is redrawn here. This page is the chrome around it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapPage(path: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = context.findActivity()
    val controller = remember(path) { MapController(context) }
    LaunchedEffect(path) {
        thread(name = "map") { controller.load(File(path), activity) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.map_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cd_back)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // The drawing surface is the one the map has always had, so it keeps its
                // own dark ground in either theme: a satellite picture and a speed colour
                // scale read the same whichever way the system is set.
                EmbeddedView(
                    factory = { ctx -> MapView(ctx).also { controller.view = it } },
                    modifier = Modifier.fillMaxSize(),
                )
                if (controller.tilesAvailable) {
                    Column(
                        Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalIconButton(onClick = { controller.zoom(1) }, enabled = controller.canZoomIn) {
                            Icon(Icons.Filled.Add, stringResource(R.string.map_zoom_in))
                        }
                        FilledTonalIconButton(onClick = { controller.zoom(-1) }, enabled = controller.canZoomOut) {
                            Text("−", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            }
            Controls(controller)
        }
    }
}

@Composable
private fun Controls(c: MapController) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val saved = c.savedMessage
            val panel = c.panel
            when {
                c.failed -> CautionCard(stringResource(R.string.map_failed), body = c.caption)
                saved != null -> {
                    Text(saved.first, style = MaterialTheme.typography.titleMedium)
                    Text(saved.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                c.placing && panel == null -> {
                    Text(stringResource(R.string.map_place_prompt), style = MaterialTheme.typography.bodyMedium)
                    c.placeProblem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = semantic.caution) }
                }
                c.placing && panel != null -> {
                    Text(panel.headline, style = MaterialTheme.typography.titleMedium)
                    Text(panel.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (w in panel.warnings) Text(w, style = MaterialTheme.typography.bodySmall, color = semantic.caution)
                }
                else -> {
                    if (c.caption.isNotBlank()) Text(c.caption, style = MaterialTheme.typography.titleSmall)
                    for (n in c.notes) {
                        Text(n, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (c.offerImagery) {
                FilledTonalButton(onClick = c::loadImagery) { Text(stringResource(R.string.map_load_imagery)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (c.tilesAvailable) {
                    OutlinedButton(onClick = c::toggleStyle) {
                        Text(stringResource(if (c.styleIsSatellite) R.string.map_style_roads else R.string.map_style_satellite))
                    }
                    TextButton(onClick = c::wholeRide) { Text(stringResource(R.string.map_whole_ride)) }
                }
                Box(Modifier.weight(1f))
                if (c.placing && c.panel?.worthSaving == true) {
                    FilledTonalButton(onClick = c::save) { Text(stringResource(R.string.map_place_save)) }
                }
                if (!c.failed) {
                    TextButton(onClick = c::togglePlacing) {
                        Text(stringResource(StartFinishText.button(c.existingStartFinish, c.placing)))
                    }
                }
            }
        }
    }
}

internal tailrec fun android.content.Context.findActivity(): android.app.Activity = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> error("no activity in this context")
}
