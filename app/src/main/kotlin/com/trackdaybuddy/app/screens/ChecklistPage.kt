package com.trackdaybuddy.app.screens

import android.content.Context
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.trackdaybuddy.app.R
import com.trackdaybuddy.app.components.SectionLabel
import com.trackdaybuddy.app.ui.TrackChecklist

/**
 * The trackday checklist: what to do the night before, at the track and on the way
 * home. The content is `TrackChecklist` (pure, tested); this keeps the ticks.
 *
 * Section titles are shown in sentence case; the source keeps them in capitals because
 * the phase-0 screen drew them that way.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChecklistPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var done by remember { mutableStateOf(prefs.getStringSet(KEY, emptySet()).orEmpty().toSet()) }
    fun save(next: Set<String>) {
        done = next
        prefs.edit().putStringSet(KEY, next).apply()
    }
    val total = TrackChecklist.allItems.size
    val ticked = TrackChecklist.allItems.count { it.id in done }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.checklist_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cd_back)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 12.dp)) {
                    Text(
                        stringResource(R.string.checklist_progress, ticked, total),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    LinearProgressIndicator(
                        progress = { if (total == 0) 0f else ticked / total.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                }
            }
            for (section in TrackChecklist.sections) {
                item {
                    SectionLabel(
                        section.title.lowercase().replaceFirstChar { it.uppercase() },
                        Modifier.padding(top = 16.dp, bottom = 4.dp),
                    )
                }
                items(section.items, key = { it.id }) { item ->
                    val checked = item.id in done
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .clickable { save(if (checked) done - item.id else done + item.id) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Text(
                            item.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                }
            }
            item {
                TextButton(onClick = { save(emptySet()) }, modifier = Modifier.padding(top = 16.dp, bottom = 24.dp)) {
                    Text(stringResource(R.string.checklist_clear))
                }
            }
        }
    }
}

private const val PREFS = "trackday-buddy"
private const val KEY = "checklist_done"
