package com.trackdaybuddy.app.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.trackdaybuddy.app.HomeController
import com.trackdaybuddy.app.PhoneCheck
import com.trackdaybuddy.app.R
import com.trackdaybuddy.app.SetupMemory
import com.trackdaybuddy.app.components.CautionCard
import com.trackdaybuddy.app.components.StatusDot
import com.trackdaybuddy.app.theme.Figures
import com.trackdaybuddy.app.theme.semantic
import com.trackdaybuddy.app.ui.HomeLayout
import com.trackdaybuddy.app.ui.MountChoice
import com.trackdaybuddy.app.ui.Readiness
import com.trackdaybuddy.app.ui.RecordAction
import com.trackdaybuddy.app.ui.SetupSteps
import com.trackdaybuddy.app.ui.elapsedLabel

/** Everything the ready screen draws, as plain values, so it can be previewed. */
internal class ReadyState(
    val banner: Readiness.Banner,
    val action: RecordAction.Resolved,
    val mount: MountChoice.Selection,
    val failure: String?,
    val nudge: SetupSteps.StepCard?,
    /** True while the capability probe is running, so the control reports instead of offering. */
    val checkRunning: Boolean = false,
    /** The probe's own progress, drawn by [progressText]; null when it is not running. */
    val checkProgress: PhoneCheck.Progress? = null,
)

internal class ReadyActions(
    val onPickMount: (Int) -> Unit,
    val onTypeMount: (String) -> Unit,
    val onStart: () -> Unit,
    val onOpenSessions: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onNudgePrimary: (SetupSteps.StepCard, String) -> Unit,
    val onNudgeSecondary: (SetupSteps.StepCard) -> Unit,
    val onRunPhoneCheck: () -> Unit = {},
)

/**
 * Home. One job: press this, put the phone away.
 *
 * While recording it says almost nothing — recording, the clock, how to stop — because
 * the phone is about to go in a breast pocket and a screen that grows a speed readout
 * has become the live UI that binding principle 5 rules out. No speed, no laps, no map.
 */
@Composable
internal fun RecordScreen(
    home: HomeController,
    onOpenSessions: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (home.recording) {
        RecordingView(home.elapsedMs, home::stopCapture, modifier)
        return
    }
    when (HomeLayout.mode(home.inputs)) {
        HomeLayout.Mode.SETUP -> Column(modifier.fillMaxSize()) {
            TopRow(onOpenSettings)
            SetupGuide(home, Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp))
        }
        HomeLayout.Mode.RECORD -> {
            val i = home.inputs
            val nudgeStep = HomeLayout.nudge(i)
            ReadyView(
                state = ReadyState(
                    banner = Readiness.banner(i, home.recording, home.captureFailure != null, home.justStopped),
                    action = home.resolveAction(),
                    mount = home.mount,
                    failure = home.startFailure ?: home.captureFailure,
                    nudge = nudgeStep?.let {
                        SetupSteps.describe(
                            it, Readiness.StepStatus.NEXT, i, home.editingRider, home.setup.riderLabel,
                            home.phoneCheckRunning, home.recording,
                        )
                    },
                    checkRunning = home.phoneCheckRunning,
                    checkProgress = home.phoneCheckProgress,
                ),
                actions = ReadyActions(
                    onPickMount = home::pickMount,
                    onTypeMount = home::typeMount,
                    onStart = home::startCapture,
                    onOpenSessions = onOpenSessions,
                    onOpenSettings = onOpenSettings,
                    onNudgePrimary = { card, text -> home.onStepPrimary(card.step, text) },
                    onNudgeSecondary = { card -> home.onStepSecondary(card.step) },
                    onRunPhoneCheck = home::runPhoneCheck,
                ),
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun TopRow(onOpenSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onOpenSettings) {
            Icon(Icons.Filled.Settings, stringResource(R.string.cd_settings))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReadyView(state: ReadyState, actions: ReadyActions, modifier: Modifier = Modifier) {
    val action = state.action
    val blockedBy = MountChoice.whyBlocked(state.mount)

    Column(modifier.fillMaxSize()) {
        TopRow(actions.onOpenSettings)

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            StatusLine(state.banner)
            Text(stringResource(R.string.placement_title), style = MaterialTheme.typography.headlineMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MountChoice.PRESETS.forEachIndexed { index, preset ->
                    FilterChip(
                        selected = state.mount.index == index,
                        onClick = { actions.onPickMount(index) },
                        label = { Text(preset.label) },
                    )
                }
                FilterChip(
                    selected = state.mount.isOther,
                    onClick = { actions.onPickMount(MountChoice.OTHER_INDEX) },
                    label = { Text(MountChoice.OTHER_LABEL) },
                )
            }
            if (state.mount.isOther) {
                OutlinedTextField(
                    value = state.mount.freeText,
                    onValueChange = actions.onTypeMount,
                    label = { Text(stringResource(R.string.placement_other_label)) },
                    placeholder = { Text(stringResource(R.string.record_mount_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Outcome(state.banner, state.failure, actions.onOpenSessions)
            state.nudge?.let { Nudge(it, actions) }
            PhoneCheckControl(state, actions.onRunPhoneCheck)
            Spacer(Modifier.height(8.dp))
        }

        Column(
            Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ProblemNote(action)
            RecordButton(action, onClick = actions.onStart)
            if (blockedBy != null && action.kind != RecordAction.Kind.BLOCKED) {
                Text(
                    blockedBy,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** The one line of readiness above the action. */
/**
 * Run the capability probe again, from the screen the rider is already on.
 *
 * The probe is what writes the device profile, and until 2026-12-07 it existed only as
 * setup step [Readiness.Step.PHONE_CHECK]: once setup finished it was offered again
 * only when [com.trackdaybuddy.app.ui.ProfileQuality] independently distrusted the
 * profile. A rider who simply wanted to warm the receiver up before a session — or who
 * suspected the sky was poor where they had parked — had no way to ask, and the first
 * three Pixel sessions were recorded without anyone being able to.
 *
 * **This is not live UI.** Binding principle 5 rules out a screen the rider reads while
 * riding; this is read in the paddock with the phone in hand, before it goes in a
 * pocket, and it disappears entirely while recording along with the rest of this view.
 *
 * It is deliberately low emphasis. The screen has one job — press Start, put the phone
 * away — and a second filled button next to Start would compete with it.
 *
 * It does **not** decide for itself whether coverage is poor. That needs a threshold
 * measured on this receiver, and the one number we have (12 m) was derived at 1 Hz on a
 * different phone. Offering the check is honest; judging the sky with an unmeasured
 * number would not be.
 */
@Composable
private fun PhoneCheckControl(state: ReadyState, onRun: () -> Unit) {
    // The setup nudge already shows this exact step with its own button; two of them on
    // one screen is a bug, not a reminder.
    if (state.nudge?.step == Readiness.Step.PHONE_CHECK) return
    if (state.checkRunning) {
        Text(
            stringResource(R.string.step_check_running, progressText(state.checkProgress)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    TextButton(onClick = onRun, contentPadding = PaddingValues(0.dp)) {
        Text(stringResource(R.string.record_check_gps))
    }
}

@Composable
private fun StatusLine(banner: Readiness.Banner) {
    val s = semantic
    val (colour, text) = when (banner) {
        Readiness.Banner.READY, Readiness.Banner.SAVED ->
            MaterialTheme.colorScheme.primary to stringResource(R.string.status_ready)
        Readiness.Banner.CHECK_AGAIN -> s.caution to stringResource(R.string.status_check_again)
        Readiness.Banner.CHECKING_PHONE -> s.caution to stringResource(R.string.status_checking)
        Readiness.Banner.FAILED -> MaterialTheme.colorScheme.error to stringResource(R.string.status_failed)
        else -> MaterialTheme.colorScheme.outline to stringResource(R.string.status_ready)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusDot(colour)
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What just happened, if anything: a saved ride, or a recording that left nothing. */
@Composable
private fun Outcome(banner: Readiness.Banner, failure: String?, onOpenSessions: () -> Unit) {
    when {
        failure != null -> CautionCard(
            title = stringResource(R.string.status_failed),
            body = failure,
        )
        banner == Readiness.Banner.SAVED -> Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.status_saved), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.status_saved_body), style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onClick = onOpenSessions) { Text(stringResource(R.string.status_saved_action)) }
            }
        }
    }
}

/** Notes that explain why the button says "Record anyway", in the caution colour. */
@Composable
private fun ProblemNote(action: RecordAction.Resolved) {
    when {
        action.problem != null -> CautionCard(
            title = stringResource(R.string.record_problem, action.problem),
            body = stringResource(R.string.record_problem_anyway),
        )
        action.suspectProfile -> CautionCard(
            title = stringResource(R.string.record_suspect),
        )
    }
}

/** The record action: the one place the accent is spent on the home screen. */
@Composable
private fun RecordButton(action: RecordAction.Resolved, onClick: () -> Unit) {
    val label = when (action.kind) {
        RecordAction.Kind.START_ANYWAY -> R.string.record_cta_anyway
        RecordAction.Kind.WAITING_FOR_PREFLIGHT ->
            if (action.sayChecking) R.string.record_cta_checking else R.string.record_cta
        else -> R.string.record_cta
    }
    val anyway = action.kind == RecordAction.Kind.START_ANYWAY
    val modifier = Modifier.fillMaxWidth().height(72.dp)
    if (anyway) {
        FilledTonalButton(onClick = onClick, enabled = action.enabled, modifier = modifier, shape = MaterialTheme.shapes.extraLarge) {
            Text(stringResource(label), style = MaterialTheme.typography.titleLarge)
        }
    } else {
        Button(onClick = onClick, enabled = action.enabled, modifier = modifier, shape = MaterialTheme.shapes.extraLarge) {
            StatusDot(LocalContentColor.current, size = 12)
            Spacer(Modifier.size(12.dp))
            Text(stringResource(label), style = MaterialTheme.typography.titleLarge)
        }
    }
}

/** A step worth doing that does not block recording, offered quietly. */
@Composable
private fun Nudge(card: SetupSteps.StepCard, actions: ReadyActions) {
    var text by remember { mutableStateOf("") }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.nudge_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(stringResource(card.titleRes), style = MaterialTheme.typography.titleSmall)
            card.bodyRes?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
            if (card.showsInput) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(SetupMemory.RIDER_LABEL_MAX) },
                    placeholder = { Text(stringResource(R.string.step_rider_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                card.primaryRes?.let {
                    FilledTonalButton(onClick = { actions.onNudgePrimary(card, text) }) { Text(stringResource(it)) }
                }
                TextButton(onClick = { actions.onNudgeSecondary(card) }) {
                    Text(stringResource(card.secondaryRes ?: R.string.nudge_skip))
                }
            }
        }
    }
}

/** Recording, the clock, how to stop. Nothing else, ever. */
@Composable
internal fun RecordingView(elapsedMs: Long, onStop: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 24.dp).padding(bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatusDot(MaterialTheme.colorScheme.primary, size = 12, pulsing = true)
                Text(stringResource(R.string.recording_title), style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.height(16.dp))
            Text(elapsedLabel(elapsedMs), style = Figures.Hero)
            Spacer(Modifier.height(24.dp))
            Text(
                stringResource(R.string.recording_hint),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        Button(
            onClick = onStop,
            modifier = Modifier.fillMaxWidth().height(72.dp),
            shape = MaterialTheme.shapes.extraLarge,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        ) {
            Spacer(Modifier.size(14.dp).background(MaterialTheme.colorScheme.onSurface))
            Spacer(Modifier.size(12.dp))
            Text(stringResource(R.string.record_cta_stop), style = MaterialTheme.typography.titleLarge)
        }
    }
}
