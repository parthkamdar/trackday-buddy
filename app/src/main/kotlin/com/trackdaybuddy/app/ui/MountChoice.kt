package com.trackdaybuddy.app.ui

/**
 * Where the phone is, asked fresh for every session.
 *
 * **This used to be a text field pre-filled from the last answer, and on 2026-11-01
 * that cost the project its first three track sessions.** All three are labelled
 * "In pants pocket" because the field already said so and nobody retyped it; the
 * checklist for that day said breast pocket. Which it actually was is now unknowable
 * (handbook/17-first-trackday-rca.html §1 and §7 item A5).
 *
 * That matters more than it looks. Placement is the largest single error term we have —
 * the receiver loses about 70 % of its satellites once track riding starts, and §F1
 * cannot yet separate how much of that is the pocket and how much is the rider's
 * posture over it. Every answer to that question is a comparison between sessions, and
 * a session whose placement is a guess inherited from a previous day cannot be
 * compared with anything. A wrong label is worse than a blank one, because a blank one
 * is visibly missing.
 *
 * So: **nothing is ever carried over.** There is deliberately no persistence here and
 * no way to add one — no preference key, no last-value field, no default selection.
 * [unanswered] is where every session starts, and [afterCaptureStarted] puts it back
 * there so the second session of a paddock day is asked as freshly as the first.
 *
 * It still has to be fast. This is answered in a paddock, standing up, with gloves
 * either on or about to be, so the common answers are one tap each and free text is
 * there only for the unusual case. The presets are the placements that actually appear
 * in the fixtures and the docs, not a guess at what someone might do:
 * breast pocket and trouser pocket (`tests/fixtures/sessions/README.md`,
 * handbook/13-metrics-feasibility.html §1), thigh bag (the primary road fixture) and tank bag
 * (handbook/03-accuracy-playbook.html §12).
 *
 * Free of any Android type, like [StepState], so the rule that recording is blocked
 * until this is answered can be tested without a phone — which is the part that broke.
 */
internal object MountChoice {

    /** A one-tap answer: what the button says, and what goes into the session manifest. */
    data class Preset(val label: String, val note: String)

    /**
     * The placements we have actually recorded, in the order they are worth offering.
     *
     * Breast pocket first because that is where the phone is supposed to live
     * (handbook/13-metrics-feasibility.html §1), and trouser pocket second because that is
     * where it has mostly been.
     */
    val PRESETS: List<Preset> = listOf(
        Preset("Breast pocket", "breast pocket"),
        Preset("Trouser pocket", "trouser pocket"),
        Preset("Thigh bag", "thigh bag"),
        Preset("Tank bag", "tank bag"),
    )

    /** What the escape hatch says. */
    const val OTHER_LABEL: String = "Something else…"

    /** No answer yet. Not an index into [PRESETS]. */
    const val NOTHING_PICKED: Int = -1

    /** The index that means "free text below". One past the last preset. */
    val OTHER_INDEX: Int = PRESETS.size

    /**
     * What the rider has picked so far, which starts at nothing.
     *
     * A data class with no default for [index] other than [NOTHING_PICKED]: the only
     * way to construct a selection that permits recording is for something to have
     * been chosen.
     */
    data class Selection(
        val index: Int = NOTHING_PICKED,
        val freeText: String = "",
    ) {
        /** Whether the free-text field should be shown and read. */
        val isOther: Boolean get() = index == OTHER_INDEX
    }

    /** Where every session starts, and the only way to start one. */
    fun unanswered(): Selection = Selection()

    /**
     * Where the next session starts.
     *
     * Called when a capture begins, not when it ends: the answer has already been
     * stamped into the manifest by then, and the rider who comes in from a session and
     * taps Record again for the next one must be asked again.
     */
    fun afterCaptureStarted(): Selection = unanswered()

    /**
     * The mount note for [selection], or null if the question is still open.
     *
     * Null rather than an empty string, so that "not answered" cannot be mistaken for
     * "answered with nothing" at a call site — the same reason a metric is
     * `Suppressed` rather than `0.0` (CLAUDE.md).
     */
    fun mountNote(selection: Selection): String? = when {
        selection.index == NOTHING_PICKED -> null
        selection.isOther -> selection.freeText.trim().ifEmpty { null }
        selection.index in PRESETS.indices -> PRESETS[selection.index].note
        // An index from nowhere. Treat it as unanswered rather than guessing.
        else -> null
    }

    /** Whether a capture may start. */
    fun canStartCapture(selection: Selection): Boolean = mountNote(selection) != null

    /**
     * Why the Record button is doing nothing, in the rider's words.
     *
     * Two different reasons, because "pick one" and "now type it" are different
     * mistakes and telling someone to pick one when they already have is how a screen
     * gets ignored.
     */
    fun whyBlocked(selection: Selection): String? = when {
        canStartCapture(selection) -> null
        selection.isOther -> "Type where the phone is"
        else -> "Say where the phone is first"
    }
}
