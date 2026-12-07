package com.trackdaybuddy.app.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.trackdaybuddy.app.R
import com.trackdaybuddy.app.SessionsController
import com.trackdaybuddy.app.components.CautionCard
import com.trackdaybuddy.app.theme.Figures
import com.trackdaybuddy.app.ui.SessionGroups
import com.trackdaybuddy.app.ui.SessionListItem
import java.time.ZoneId

/**
 * What the rider recorded, newest first, as something worth scrolling.
 *
 * Each row answers "which ride was that": where, when, how many laps, the best one. The
 * best lap is the one accented figure — it is what a rider looks for first. File names
 * and sizes are not here; they belong to the share sheet.
 */
@Composable
internal fun SessionsScreen(
    sessions: SessionsController,
    onOpen: (SessionsController.Row) -> Unit,
    modifier: Modifier = Modifier,
) {
    var deleting by remember { mutableStateOf<SessionsController.Row?>(null) }
    val sendable = sessions.rows.filter { it.item.kind == SessionListItem.Kind.RIDE }
    val zone = ZoneId.systemDefault()
    val groups = remember(sessions.rows, zone) {
        SessionGroups.of(sessions.rows, zone) { it.entry.startedAtMs }
    }
    var seeded by rememberSaveable { mutableStateOf(groups.isNotEmpty()) }
    var collapsed by rememberSaveable(
        stateSaver = Saver<Set<String>, ArrayList<String>>(
            save = { ArrayList(it) },
            restore = { it.toSet() },
        ),
    ) {
        mutableStateOf(if (groups.isNotEmpty()) SessionGroups.initialCollapsed(groups) else emptySet())
    }
    LaunchedEffect(groups.isNotEmpty()) {
        if (!seeded && groups.isNotEmpty()) {
            collapsed = SessionGroups.initialCollapsed(groups)
            seeded = true
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.sessions_title),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
            if (sendable.size >= 2) {
                TextButton(
                    onClick = { sessions.send(sendable.map { it.entry }) },
                    enabled = !sessions.busy,
                ) { Text(stringResource(R.string.sessions_send_all_action, sendable.size)) }
            }
        }

        sessions.message?.let {
            CautionCard(
                title = it,
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp).clickable { sessions.dismissMessage() },
            )
        }

        if (sessions.rows.isEmpty() && sessions.unreadable.isEmpty()) {
            EmptyState()
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (group in groups) {
                    val groupKey = SessionGroups.key(group)
                    val expanded = groupKey !in collapsed
                    item(key = "header:$groupKey") {
                        val dateLabel = group.date?.let {
                            SessionListItem.dateText(group.items.first().entry.startedAtMs, zone)
                        } ?: stringResource(R.string.sessions_group_undated)
                        val countLabel = pluralStringResource(
                            R.plurals.sessions_in_group,
                            group.items.size,
                            group.items.size,
                        )
                        SessionGroupHeader(
                            title = "$dateLabel · $countLabel",
                            expanded = expanded,
                            onToggle = { collapsed = SessionGroups.toggle(collapsed, groupKey) },
                        )
                    }
                    if (expanded) {
                        items(group.items, key = { it.entry.fileName }) { row ->
                            SessionRowView(
                                item = row.item,
                                busy = sessions.busy,
                                onOpen = { onOpen(row) },
                                onSend = { sessions.send(listOf(row.entry)) },
                                onSave = { sessions.save(row.entry) },
                                onDelete = { deleting = row },
                            )
                        }
                    }
                }
                items(sessions.unreadable) { name ->
                    Text(
                        stringResource(R.string.sessions_not_a_recording, name),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }
    }

    deleting?.let { row ->
        val attempt = row.item.kind != SessionListItem.Kind.RIDE
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(if (attempt) R.string.delete_attempt_title else R.string.delete_title)) },
            text = {
                Text(
                    if (attempt) {
                        stringResource(R.string.delete_attempt_body, row.item.whenText)
                    } else {
                        stringResource(
                            R.string.delete_body,
                            row.item.whenText,
                            "%.1f MB".format(java.util.Locale.ROOT, row.entry.sizeBytes / 1_048_576.0),
                        )
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = { sessions.delete(row.entry); deleting = null }) {
                    Text(stringResource(R.string.delete_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.delete_keep)) }
            },
        )
    }
}

@Composable
private fun EmptyState() {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(R.string.sessions_empty_title), style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(R.string.sessions_empty_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun SessionGroupHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onToggle)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = if (expanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = stringResource(
                if (expanded) R.string.cd_group_expanded else R.string.cd_group_collapsed,
            ),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun SessionRowView(
    item: SessionListItem,
    busy: Boolean,
    onOpen: () -> Unit,
    onSend: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    val ride = item.kind == SessionListItem.Kind.RIDE
    var menu by remember { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
        onClick = { if (ride) onOpen() },
        enabled = ride,
    ) {
        Row(
            Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (ride) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(item.timeText, style = Figures.Small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val facts = listOfNotNull(item.lapsText, item.durationText).joinToString(" · ")
                if (facts.isNotEmpty()) {
                    Text(facts, style = Figures.Small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (ride && item.lapsText == null) {
                    Text(
                        stringResource(R.string.sessions_reading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
                item.problemText?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item.bestLap?.let { best ->
                Column(horizontalAlignment = Alignment.End) {
                    Text(best, style = Figures.Large, color = MaterialTheme.colorScheme.primary)
                    Text(
                        stringResource(R.string.sessions_best),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (ride) {
                IconButton(onClick = onSend, enabled = !busy) {
                    Icon(Icons.Filled.Share, stringResource(R.string.cd_send))
                }
            }
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Filled.MoreVert, stringResource(R.string.cd_more))
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (ride) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.session_menu_save)) },
                            onClick = { menu = false; onSave() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.session_menu_delete)) },
                        onClick = { menu = false; onDelete() },
                    )
                }
            }
        }
    }
}
