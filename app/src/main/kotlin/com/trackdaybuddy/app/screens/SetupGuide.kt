package com.trackdaybuddy.app.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.trackdaybuddy.app.HomeController
import com.trackdaybuddy.app.PhoneCheck
import com.trackdaybuddy.app.CapabilityProbe
import com.trackdaybuddy.app.R
import com.trackdaybuddy.app.SetupMemory
import com.trackdaybuddy.app.theme.semantic
import com.trackdaybuddy.app.ui.HomeLayout
import com.trackdaybuddy.app.ui.Readiness
import com.trackdaybuddy.app.ui.SetupSteps

/**
 * The setup checklist, as the whole Record screen while something stops a recording.
 *
 * One step is in focus with its button; finished steps recede to a quiet line with a
 * tick; the rest wait. Nothing here decides what a step says — [SetupSteps] does.
 */
@Composable
internal fun SetupGuide(home: HomeController, modifier: Modifier = Modifier) {
    val i = home.inputs
    val progress = HomeLayout.progress(i)
    val cards = Readiness.steps(i).map { (step, status) ->
        SetupSteps.describe(
            step = step,
            rawStatus = status,
            i = i,
            editingRider = home.editingRider,
            riderLabel = home.setup.riderLabel,
            phoneCheckRunning = home.phoneCheckRunning,
            recording = home.recording,
        )
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineMedium)
        Text(
            stringResource(R.string.setup_lead),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(R.string.setup_progress, progress.done, progress.total),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        LinearProgressIndicator(
            progress = { if (progress.total == 0) 0f else progress.done / progress.total.toFloat() },
            modifier = Modifier.fillMaxWidth(),
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        for (card in cards) {
            StepCardView(
                card = card,
                riderInitial = home.setup.riderLabel.orEmpty(),
                progress = home.phoneCheckProgress,
                checkRunning = home.phoneCheckRunning,
                onPrimary = { text -> home.onStepPrimary(card.step, text) },
                onSecondary = { home.onStepSecondary(card.step) },
            )
        }
    }
}

@Composable
internal fun StepCardView(
    card: SetupSteps.StepCard,
    riderInitial: String,
    progress: PhoneCheck.Progress?,
    checkRunning: Boolean,
    onPrimary: (String) -> Unit,
    onSecondary: () -> Unit,
) {
    when (card.tone) {
        SetupSteps.Tone.DONE -> DoneRow(card)
        SetupSteps.Tone.MUTED -> MutedRow(card)
        SetupSteps.Tone.ACTIVE, SetupSteps.Tone.ATTENTION ->
            ActiveCard(card, riderInitial, progress, checkRunning, onPrimary, onSecondary)
    }
}

@Composable
private fun titleOf(card: SetupSteps.StepCard): String =
    if (card.titleArg != null) stringResource(card.titleRes, card.titleArg) else stringResource(card.titleRes)

@Composable
private fun DoneRow(card: SetupSteps.StepCard) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            Icons.Filled.Check,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            titleOf(card),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MutedRow(card: SetupSteps.StepCard) {
    Text(
        titleOf(card),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.fillMaxWidth().padding(start = 30.dp, top = 4.dp, bottom = 4.dp),
    )
}

@Composable
private fun ActiveCard(
    card: SetupSteps.StepCard,
    riderInitial: String,
    progress: PhoneCheck.Progress?,
    checkRunning: Boolean,
    onPrimary: (String) -> Unit,
    onSecondary: () -> Unit,
) {
    val attention = card.tone == SetupSteps.Tone.ATTENTION
    val s = semantic
    Surface(
        color = if (attention) s.cautionContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (attention) s.onCautionContainer else MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(titleOf(card), style = MaterialTheme.typography.titleMedium)
            card.bodyRes?.let { res ->
                Text(
                    text = if (card.bodyTakesProgress) {
                        stringResource(res, progressText(progress))
                    } else {
                        stringResource(res)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (card.step == Readiness.Step.PHONE_CHECK && checkRunning) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            var riderText by remember(card.showsInput) { mutableStateOf(riderInitial) }
            if (card.showsInput) {
                OutlinedTextField(
                    value = riderText,
                    onValueChange = { riderText = it.take(SetupMemory.RIDER_LABEL_MAX) },
                    placeholder = { Text(stringResource(R.string.step_rider_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                card.primaryRes?.let {
                    Button(
                        onClick = { onPrimary(riderText) },
                        enabled = card.primaryEnabled,
                    ) { Text(stringResource(it)) }
                }
                card.secondaryRes?.let {
                    TextButton(onClick = onSecondary) { Text(stringResource(it)) }
                }
            }
        }
    }
}

@Composable
internal fun progressText(p: PhoneCheck.Progress?): String {
    p ?: return stringResource(R.string.check_progress_waiting)
    return when (p.phase) {
        CapabilityProbe.Phase.ACQUIRING ->
            stringResource(R.string.check_progress_acquiring, p.elapsedSeconds, p.satellitesVisible)
        CapabilityProbe.Phase.MEASURING ->
            stringResource(R.string.check_progress_measuring, p.elapsedSeconds)
    }
}
