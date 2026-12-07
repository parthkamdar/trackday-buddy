package com.trackdaybuddy.app.screens

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.trackdaybuddy.app.CapabilityProbe
import com.trackdaybuddy.app.PhoneCheck
import com.trackdaybuddy.app.components.CautionCard
import com.trackdaybuddy.app.components.FigureList
import com.trackdaybuddy.app.theme.TrackdayTheme
import com.trackdaybuddy.app.ui.DebriefScreen
import com.trackdaybuddy.app.ui.MountChoice
import com.trackdaybuddy.app.ui.Readiness
import com.trackdaybuddy.app.ui.RecordAction
import com.trackdaybuddy.app.ui.SessionListItem
import com.trackdaybuddy.app.ui.SetupSteps

/*
 * One preview per screen, light and dark, on realistic content: real-looking lap times,
 * a withheld metric, an empty state. They are the only way to see a layout without a
 * phone, and they are written to be captured in one pass when a device is available.
 *
 * Never uses dynamic colour, so what renders is the app's own scheme, the one the
 * Galaxy Note 10 shows.
 */

@Preview(name = "light", uiMode = Configuration.UI_MODE_NIGHT_NO, widthDp = 393, heightDp = 852, showBackground = true)
@Preview(name = "dark", uiMode = Configuration.UI_MODE_NIGHT_YES, widthDp = 393, heightDp = 852, showBackground = true)
internal annotation class LightDark

@Composable
private fun Frame(content: @Composable () -> Unit) {
    val dark = (androidx.compose.ui.platform.LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    TrackdayTheme(dynamicColor = false, darkTheme = dark) {
        Surface(color = MaterialTheme.colorScheme.background) { content() }
    }
}

private val actions = ReadyActions({}, {}, {}, {}, {}, { _, _ -> }, {})

private fun inputs(
    check: Readiness.PhoneCheck = Readiness.PhoneCheck.PASSED,
    notifications: Readiness.Notifications = Readiness.Notifications.GRANTED,
) = Readiness.Inputs(
    location = Readiness.LocationAccess.PRECISE,
    locationAskBlocked = false,
    locationServicesOn = true,
    notifications = notifications,
    phoneCheck = check,
    battery = Readiness.Battery.UNRESTRICTED,
    rider = Readiness.Rider.GIVEN,
)

private fun ready(
    banner: Readiness.Banner = Readiness.Banner.READY,
    mount: MountChoice.Selection = MountChoice.Selection(index = 0),
    problem: String? = null,
    failure: String? = null,
    nudge: SetupSteps.StepCard? = null,
) = ReadyState(
    banner = banner,
    action = RecordAction.resolve(inputs(), false, false, problem?.let { listOf(it) } ?: emptyList(), false, MountChoice.whyBlocked(mount) == null),
    mount = mount,
    failure = failure,
    nudge = nudge,
)

@LightDark
@Composable
private fun RecordReady() = Frame { ReadyView(ready(), actions) }

@LightDark
@Composable
private fun RecordNothingPickedYet() = Frame { ReadyView(ready(mount = MountChoice.unanswered()), actions) }

@LightDark
@Composable
private fun RecordWithAProblem() = Frame {
    ReadyView(ready(problem = "Only 80 MB free; a recording needs about 100 MB. Free some space first."), actions)
}

@LightDark
@Composable
private fun RecordJustSaved() = Frame { ReadyView(ready(banner = Readiness.Banner.SAVED), actions) }

@LightDark
@Composable
private fun RecordFailed() = Frame {
    ReadyView(
        ready(banner = Readiness.Banner.FAILED, failure = "Location was switched off on the phone."),
        actions,
    )
}

@LightDark
@Composable
private fun RecordWithANudge() = Frame {
    val i = inputs(notifications = Readiness.Notifications.NOT_ASKED)
    val card = SetupSteps.describe(
        Readiness.Step.NOTIFICATIONS, Readiness.StepStatus.NEXT, i, false, null, false, false,
    )
    ReadyView(ready(nudge = card), actions)
}

@LightDark
@Composable
private fun Recording() = Frame { RecordingView(elapsedMs = 754_000L, onStop = {}) }

@LightDark
@Composable
private fun SetupChecklist() = Frame {
    val i = Readiness.Inputs(
        location = Readiness.LocationAccess.PRECISE,
        locationAskBlocked = false,
        locationServicesOn = true,
        notifications = Readiness.Notifications.GRANTED,
        phoneCheck = Readiness.PhoneCheck.NOT_RUN,
        battery = Readiness.Battery.NOT_ASKED,
    )
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((step, status) in Readiness.steps(i)) {
            val card = SetupSteps.describe(step, status, i, false, null, false, false)
            StepCardView(card, "", null, false, {}, {})
        }
        StepCardView(
            SetupSteps.describe(Readiness.Step.PHONE_CHECK, Readiness.StepStatus.NEXT, i.copy(phoneCheck = Readiness.PhoneCheck.RUNNING), false, null, true, false),
            "", PhoneCheck.Progress(CapabilityProbe.Phase.ACQUIRING, 22, 14), true, {}, {},
        )
    }
}

// ---- Sessions ---------------------------------------------------------------------

private val sampleItems = listOf(
    SessionListItem(
        "a", SessionListItem.Kind.RIDE, "Aruani Grid", "Sat 5 Dec · 10:42", "20 min", "5 laps", "1:31.84", null,
        "10:42",
    ),
    SessionListItem(
        "b", SessionListItem.Kind.RIDE, "Ride", "Sat 28 Nov · 16:05", "34 min", "No laps timed", null, null,
        "16:05",
    ),
    SessionListItem(
        "c", SessionListItem.Kind.RIDE, "Aruani Grid", "Sun 15 Nov · 09:12", "12 min", null, null, null,
        "09:12",
    ),
    SessionListItem(
        "d", SessionListItem.Kind.ATTEMPT, "Nothing recorded", "Fri 13 Nov · 07:30", null, null, null,
        "Location was switched off on the phone.", "07:30",
    ),
)

@LightDark
@Composable
private fun SessionsFilled() = Frame {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (item in sampleItems) SessionRowView(item, false, {}, {}, {}, {})
    }
}

// ---- Debrief ----------------------------------------------------------------------

internal fun sampleDebrief(withLaps: Boolean = true) = DebriefScreen.Ready(
    sessionName = "20261205-104200.tdblog",
    trackName = "Aruani Grid",
    trackWarning = "",
    capture = DebriefScreen.Capture("Recorded 20m 03s, 1,063 GPS fixes", "No dropouts.", true),
    trust = DebriefScreen.Trust("", emptyList(), true, ""),
    noTrackHere = if (withLaps) "" else "No laps: you never crossed Aruani Grid's start/finish line. Open the map to check the line is where you think it is.",
    things = if (withLaps) listOf(
        DebriefScreen.Thing("Your lap times are spread over 2.6 s", "Laps 3 and 5 were the slow ones; the other three were within 0.4 s of each other."),
        DebriefScreen.Thing("You lose most of your time in the second half", "It is in the right-left chicane that your laps differ most.", isUnvalidated = true),
        DebriefScreen.Thing("Top speed is steady", "Within 3 km/h on every lap."),
    ) else emptyList(),
    nothingToShow = "",
    ride = listOf(
        DebriefScreen.Line("distance", "5.56 km ±0.12"),
        DebriefScreen.Line("top speed", "87 km/h ±2"),
        DebriefScreen.Line("moving", "18m 41s"),
        DebriefScreen.Line("hardest brake", "—", "Not checked against a reference at a track yet"),
        DebriefScreen.Line("hardest turn (unvalidated)", "0.94 g ±0.10"),
    ),
    rideNotes = listOf("Speeds are the receiver's own Doppler figure."),
    card = emptyList(),
    laps = emptyList(),
    tiles = if (withLaps) listOf(
        DebriefScreen.Tile("1:31.84", "best lap"),
        DebriefScreen.Tile("4/5", "clean laps"),
        DebriefScreen.Tile("87", "top km/h"),
        DebriefScreen.Tile("5.56 km", "ridden"),
    ) else emptyList(),
    lapTable = if (withLaps) listOf(
        lap(1, 1, "1:32.40", "+0.56", 0.56, true, false, ""),
        lap(2, 2, "1:31.84", "", 0.0, true, true, ""),
        lap(3, 3, "1:34.46", "+2.62", 2.62, true, false, ""),
        lap(4, 4, "1:32.01", "+0.17", 0.17, true, false, ""),
        lap(5, 5, "1:35.20", "+3.36", 3.36, false, false, "GPS dropped out during this lap."),
    ) else emptyList(),
    corners = listOf(
        DebriefScreen.CornerLine(1, "right · 18 m · 5 laps", "—", "—", "—", "—", "Not checked against a reference at a track yet"),
    ),
    limitations = listOf("Corner speeds and braking points are not shown until they have been checked at a track."),
    cornersUnvalidated = false,
)

private fun lap(n: Int, idx: Int, time: String, delta: String, d: Double, clean: Boolean, best: Boolean, note: String) =
    DebriefScreen.LapRow(n, idx, time, delta, "84", "1.11 km", clean, best, note, d)

@LightDark
@Composable
private fun DebriefWithLaps() = Frame { DebriefContent(sampleDebrief(), null, { _, _ -> }, {}) }

@LightDark
@Composable
private fun DebriefWithoutLaps() = Frame { DebriefContent(sampleDebrief(withLaps = false), null, { _, _ -> }, {}) }

@LightDark
@Composable
private fun WithheldFigures() = Frame {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        FigureList(sampleDebrief().ride)
        CautionCard("Read this first", body = "The receiver lost the signal for 8 s on lap 5.")
    }
}
