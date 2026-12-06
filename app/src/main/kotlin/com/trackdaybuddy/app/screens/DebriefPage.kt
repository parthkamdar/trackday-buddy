package com.trackdaybuddy.app.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.trackdaybuddy.app.R
import com.trackdaybuddy.app.RideLoader
import com.trackdaybuddy.app.components.CautionCard
import com.trackdaybuddy.app.components.DashedRing
import com.trackdaybuddy.app.components.FigureList
import com.trackdaybuddy.app.components.SectionLabel
import com.trackdaybuddy.app.components.WithheldFootnote
import com.trackdaybuddy.app.components.WithheldValue
import com.trackdaybuddy.app.components.UnvalidatedMark
import com.trackdaybuddy.app.theme.Figures
import com.trackdaybuddy.app.theme.semantic
import com.trackdaybuddy.app.ui.DebriefScreen
import com.trackdaybuddy.app.ui.LapLadder
import com.trackdaybuddy.core.map.MapScene
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The debrief, in the order a rider wants it: what to work on, then the laps, then the
 * ride on a map, then the raw numbers last.
 *
 * It used to open on a laps tab with the findings in the middle and a second tab of raw
 * data. That order was inherited, not chosen — the three findings were buried on a data
 * tab until c58b8f2 moved them up — so the page is now one scroll with the findings
 * first. Nothing here is computed: [DebriefScreen] says what to show.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DebriefPage(
    path: String,
    onBack: () -> Unit,
    onOpenLap: (DebriefScreen.LapRow, Int) -> Unit,
    onOpenMap: () -> Unit,
) {
    val context = LocalContext.current
    val loaded by produceState<RideLoader.Debrief?>(initialValue = null, path) {
        value = withContext(Dispatchers.Default) { RideLoader.loadDebrief(context, File(path)) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cd_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        val result = loaded
        val screen = result?.screen
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (screen) {
                null, is DebriefScreen.Loading -> Text(
                    stringResource(R.string.debrief_reading),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
                is DebriefScreen.Failed -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(screen.reason, style = MaterialTheme.typography.titleMedium)
                    if (screen.suggestion.isNotBlank()) {
                        Text(screen.suggestion, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                is DebriefScreen.Ready -> DebriefContent(screen, result.scene, onOpenLap, onOpenMap)
            }
        }
    }
}

@Composable
internal fun DebriefContent(
    screen: DebriefScreen.Ready,
    scene: MapScene?,
    onOpenLap: (DebriefScreen.LapRow, Int) -> Unit,
    onOpenMap: () -> Unit,
) {
    var numbersOpen by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item { Header(screen) }

        if (screen.trust.headline.isNotBlank()) {
            item {
                CautionCard(
                    title = if (screen.trust.canTimeLaps) {
                        stringResource(R.string.debrief_read_first)
                    } else {
                        stringResource(R.string.debrief_cannot_time)
                    },
                    body = (listOf(screen.trust.headline) + screen.trust.reasons).joinToString("\n"),
                )
            }
        }

        if (screen.things.isNotEmpty() || screen.nothingToShow.isNotBlank()) {
            item { Findings(screen) }
        }

        item { Laps(screen, onOpenLap, onOpenMap) }

        item { MapCard(scene, screen.trust.mapWarning, onOpenMap) }

        item {
            Numbers(screen, open = numbersOpen, onToggle = { numbersOpen = !numbersOpen })
        }
    }
}

@Composable
private fun Header(screen: DebriefScreen.Ready) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(screen.trackName, style = MaterialTheme.typography.headlineLarge)
        Text(
            screen.sessionName.removeSuffix(".tdblog"),
            style = Figures.Small,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (screen.trackWarning.isNotBlank()) {
            Text(screen.trackWarning, style = MaterialTheme.typography.bodySmall, color = semantic.caution)
        }
    }
}

@Composable
private fun Findings(screen: DebriefScreen.Ready) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel(stringResource(R.string.debrief_findings))
        if (screen.things.isEmpty()) {
            Text(screen.nothingToShow, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        screen.things.forEachIndexed { index, thing ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(
                        Modifier.size(28.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Text("${index + 1}", style = Figures.Small, color = MaterialTheme.colorScheme.onSurface) }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(thing.headline, style = MaterialTheme.typography.titleMedium)
                        Text(thing.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (thing.isUnvalidated) UnvalidatedMark(Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Laps(screen: DebriefScreen.Ready, onOpenLap: (DebriefScreen.LapRow, Int) -> Unit, onOpenMap: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel(stringResource(R.string.debrief_laps))
        if (screen.lapTable.isEmpty()) {
            NoLaps(screen, onOpenMap)
            return@Column
        }
        // The one big number on the page: the best lap, in the accent.
        screen.tiles.firstOrNull()?.let { best ->
            Column {
                Text(best.value, style = Figures.Hero, color = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(R.string.debrief_best_lap),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (screen.tiles.size > 1) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                for (tile in screen.tiles.drop(1)) {
                    Column {
                        if (tile.isWithheld) {
                            WithheldValue(Modifier.padding(vertical = 6.dp))
                        } else {
                            Text(tile.value, style = Figures.Large)
                        }
                        Text(tile.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            // The reason, once, under the row: "Not shown" without a why is a dash by another name.
            WithheldFootnote(screen.tiles.filter { it.isWithheld }.map { it.why })
        }
        val fractions = LapLadder.fractions(screen.lapTable)
        Column(Modifier.padding(top = 8.dp)) {
            screen.lapTable.forEachIndexed { index, lap ->
                LapRowView(lap, fractions[index], onClick = { onOpenLap(lap, screen.lapTable.size) })
            }
        }
        Text(
            stringResource(R.string.debrief_laps_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LapRowView(lap: DebriefScreen.LapRow, fraction: Float, onClick: () -> Unit) {
    val s = semantic
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${lap.number}",
                style = Figures.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(32.dp),
            )
            Text(
                lap.time,
                style = Figures.Large,
                color = if (lap.isBest) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (lap.isBest) {
                Text(
                    stringResource(R.string.debrief_best_marker),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Box(Modifier.width(72.dp).height(6.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxWidth(fraction).height(6.dp).background(MaterialTheme.colorScheme.onSurfaceVariant, RoundedCornerShape(3.dp)))
                }
                Text(
                    lap.deltaToBest,
                    style = Figures.Body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(64.dp),
                )
            }
            Icon(
                Icons.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
            )
        }
        if (!lap.isClean || lap.note.isNotBlank()) {
            Text(
                lap.note.ifBlank { stringResource(R.string.debrief_not_clean) },
                style = MaterialTheme.typography.bodySmall,
                color = s.caution,
                modifier = Modifier.padding(start = 32.dp, top = 2.dp),
            )
        }
        // A kept lap can still have something worth saying: its time is exact, but part
        // of it went unrecorded. Said quietly, because it is not a doubt about the lap.
        if (lap.keptNote.isNotBlank()) {
            Text(
                lap.keptNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 32.dp, top = 2.dp),
            )
        }
    }
}

@Composable
private fun NoLaps(screen: DebriefScreen.Ready, onOpenMap: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.debrief_no_laps), style = MaterialTheme.typography.titleMedium)
            Text(
                screen.noTrackHere.ifBlank {
                    screen.trust.headline.ifBlank { stringResource(R.string.debrief_no_laps_fallback) }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onOpenMap) { Text(stringResource(R.string.debrief_map_open)) }
        }
    }
}

/** The ride's line, drawn small. The full map, with its backdrop, is one tap away. */
@Composable
private fun MapCard(scene: MapScene?, warning: String, onOpenMap: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel(stringResource(R.string.debrief_map))
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.fillMaxWidth().clickable(enabled = scene != null, onClick = onOpenMap),
        ) {
            Box(Modifier.fillMaxWidth().height(220.dp).padding(20.dp), contentAlignment = Alignment.Center) {
                if (scene == null || scene.trajectory.isEmpty()) {
                    Text(stringResource(R.string.debrief_map_unavailable), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    RideLine(scene)
                }
                if (scene != null) {
                    Text(
                        stringResource(R.string.debrief_map_open),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }
        if (warning.isNotBlank()) {
            Text(warning, style = MaterialTheme.typography.bodySmall, color = semantic.caution)
        }
    }
}

@Composable
private fun RideLine(scene: MapScene) {
    val line = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width.toDouble()
        val h = size.height.toDouble()
        val path = Path()
        scene.trajectory.forEachIndexed { i, p ->
            val (x, y) = scene.bounds.project(p.enu, w, h)
            if (i == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat())
        }
        drawPath(path, line.copy(alpha = 0.85f), style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        scene.timingLines.firstOrNull { it.isStartFinish }?.let { l ->
            val (ax, ay) = scene.bounds.project(l.geometry.a, w, h)
            val (bx, by) = scene.bounds.project(l.geometry.b, w, h)
            drawLine(
                color = line,
                start = Offset(ax.toFloat(), ay.toFloat()),
                end = Offset(bx.toFloat(), by.toFloat()),
                strokeWidth = 4.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

/** Raw data, last, and out of the way until asked for. */
@Composable
private fun Numbers(screen: DebriefScreen.Ready, open: Boolean, onToggle: () -> Unit) {
    Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(stringResource(R.string.debrief_numbers), Modifier.weight(1f))
            TextButton(onClick = onToggle) {
                Text(stringResource(if (open) R.string.debrief_numbers_hide else R.string.debrief_numbers_show))
            }
        }
        if (!open) return@Column

        Subheading(stringResource(R.string.debrief_recorded))
        Text(
            screen.capture.headline,
            style = MaterialTheme.typography.titleMedium,
            color = if (screen.capture.isGood) MaterialTheme.colorScheme.onSurface else semantic.caution,
        )
        if (screen.capture.detail.isNotBlank()) {
            Text(screen.capture.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Subheading(stringResource(R.string.debrief_ride))
        FigureList(screen.ride)
        for (note in screen.rideNotes) {
            Text("· $note", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (screen.laps.isNotEmpty()) {
            Subheading(stringResource(R.string.debrief_session))
            FigureList(screen.card)
        }

        if (screen.corners.isNotEmpty()) {
            Subheading(stringResource(R.string.debrief_corners))
            if (screen.cornersUnvalidated) UnvalidatedMark()
            for (corner in screen.corners) CornerView(corner)
        }

        if (screen.limitations.isNotEmpty()) {
            Subheading(stringResource(R.string.debrief_limits))
            for (note in screen.limitations) {
                Text("· $note", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Subheading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
}

@Composable
private fun CornerView(corner: DebriefScreen.CornerLine) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("T${corner.number}", style = Figures.BodyStrong)
                Text(corner.geometry, style = Figures.Body, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                "min ${corner.minSpeed}   exit ${corner.exitSpeed}   brake ${corner.brakePoint}",
                style = Figures.Small,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (corner.why.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DashedRing()
                    Text(
                        corner.why,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
