package com.trackdaybuddy.app.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.trackdaybuddy.app.R
import com.trackdaybuddy.app.theme.Figures
import com.trackdaybuddy.app.ui.DebriefScreen
import com.trackdaybuddy.app.ui.FigureText

/**
 * A list of labelled figures, with the withheld ones drawn as what they are.
 *
 * **A suppressed metric is a first-class state here, not an error.** This project ships
 * `Metric.Suppressed(reason)` deliberately and often: a metric nobody has checked says
 * so instead of showing a number, and a rider will meet that a lot. So it must look
 * intentional. A withheld figure keeps its row and its label, replaces the number with a
 * calm "Not shown" beside a dashed ring (the mark for "left empty on purpose", as opposed
 * to a solid one for a value), and the reasons are stated once beneath the list in the
 * rider's words rather than repeated on every line. No red, no warning triangle: nothing
 * has gone wrong.
 */
@Composable
internal fun FigureList(lines: List<DebriefScreen.Line>, modifier: Modifier = Modifier) {
    Column(modifier) {
        lines.forEachIndexed { index, line ->
            FigureRow(line)
            if (index < lines.lastIndex) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
        WithheldFootnote(lines.filter { it.isWithheld }.map { it.why })
    }
}

@Composable
internal fun FigureRow(line: DebriefScreen.Line, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            line.label.replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (line.isWithheld) WithheldValue() else FigureValue(line.value)
    }
}

/** A value with its error bar set small beside it. Tabular, so a column lines up. */
@Composable
internal fun FigureValue(text: String, modifier: Modifier = Modifier) {
    val f = FigureText.of(text)
    Row(modifier, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(f.value, style = Figures.BodyStrong, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End)
        f.uncertainty?.let {
            Text(it, style = Figures.Small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun WithheldValue(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DashedRing()
        Text(
            stringResource(R.string.withheld_value),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The mark for "left empty on purpose". */
@Composable
internal fun DashedRing(modifier: Modifier = Modifier, sizeDp: Int = 14) {
    val colour = MaterialTheme.colorScheme.outline
    Canvas(modifier.size(sizeDp.dp)) {
        drawCircle(
            color = colour,
            style = Stroke(
                width = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.5.dp.toPx(), 3.dp.toPx())),
            ),
        )
    }
}

/** The reasons, stated once under the list. Nothing when nothing is withheld. */
@Composable
internal fun WithheldFootnote(reasons: List<String>, modifier: Modifier = Modifier) {
    val distinct = reasons.filter { it.isNotBlank() }.distinct()
    if (distinct.isEmpty()) return
    Row(modifier.padding(top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DashedRing(Modifier.padding(top = 2.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (distinct.size == 1) {
                Text(
                    stringResource(R.string.withheld_footnote, distinct.first().replaceFirstChar { it.lowercase() }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    stringResource(R.string.withheld_footnote_many, reasons.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                for (r in distinct) {
                    Text("· $r", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** A quiet chip: this finding has not been checked against a reference yet. */
@Composable
internal fun UnvalidatedMark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DashedRing(sizeDp = 12)
        Text(
            stringResource(R.string.unvalidated_chip),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
