package com.trackdaybuddy.app.screens

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trackdaybuddy.app.AppPrefs
import com.trackdaybuddy.app.BuildConfig
import com.trackdaybuddy.app.HomeController
import com.trackdaybuddy.app.InstallId
import com.trackdaybuddy.app.R
import com.trackdaybuddy.app.SessionsController
import com.trackdaybuddy.app.ToolsController
import com.trackdaybuddy.app.components.SectionLabel
import com.trackdaybuddy.app.theme.semantic
import androidx.compose.ui.platform.LocalContext

/**
 * Everything that is not recording or reading a ride, reached on purpose.
 *
 * The phase-0 screen put these first, because it was a developer tool. They are here
 * now: phone setup and how to redo it, appearance, map downloads, the checklist, and a
 * Developer section that keeps the pre-flight, the raw-log readouts and the technical
 * log working without being on a rider's path.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsPage(
    home: HomeController,
    sessions: SessionsController,
    tools: ToolsController,
    prefs: AppPrefs,
    onOpenChecklist: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cd_back)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Section(stringResource(R.string.settings_setup)) { SetupGuide(home) }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Section(stringResource(R.string.settings_appearance)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_dynamic), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(R.string.settings_dynamic_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = prefs.dynamicColour, onCheckedChange = prefs::useDynamicColour)
                    }
                }
            }

            Section(stringResource(R.string.settings_maps)) {
                Text(
                    stringResource(R.string.tools_maps_why),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(onClick = tools::downloadTrackMaps, enabled = !tools.mapsRunning) {
                    Text(stringResource(R.string.tools_maps))
                }
                tools.maps?.let { StatusText(it) }
            }

            Section(stringResource(R.string.settings_checklist)) {
                FilledTonalButton(onClick = onOpenChecklist) { Text(stringResource(R.string.settings_checklist_open)) }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Section(stringResource(R.string.settings_developer)) {
                Text(
                    stringResource(R.string.settings_developer_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(onClick = tools::runPreflight) { Text(stringResource(R.string.settings_preflight_run)) }
                tools.preflight?.let { StatusText(it) }

                FilledTonalButton(onClick = home::runPhoneCheck, enabled = !home.phoneCheckRunning) {
                    Text(stringResource(R.string.step_check_again))
                }

                val context = LocalContext.current
                Text(stringResource(R.string.settings_inspect), style = MaterialTheme.typography.titleSmall)
                val readable = sessions.rows.filter { !it.entry.isEmpty && it.entry.attempt == null }
                for (row in readable) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(row.entry.fileName, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { tools.inspect(sessions.fileOf(row.entry), row.entry.fileName) }) {
                            Text(stringResource(R.string.settings_inspect_run))
                        }
                    }
                }

                Text(stringResource(R.string.settings_log), style = MaterialTheme.typography.titleSmall)
                SelectionContainer {
                    Text(
                        home.log,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    stringResource(R.string.settings_phone_id, InstallId.get(context)) + "\n" +
                        stringResource(R.string.settings_build) + " " + BuildConfig.VERSION_NAME,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel(title)
        content()
    }
}

@Composable
private fun StatusText(status: ToolsController.Status) {
    Text(
        status.text,
        style = MaterialTheme.typography.bodySmall,
        color = if (status.ok) MaterialTheme.colorScheme.primary else semantic.caution,
    )
}
