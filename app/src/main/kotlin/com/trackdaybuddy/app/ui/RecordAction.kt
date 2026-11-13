package com.trackdaybuddy.app.ui

/**
 * What the big button under "Record" is, decided without any view.
 *
 * The button is always exactly one of these, and the screen only paints it. Held here so
 * the resolution the rider asked for — pre-flight runs by itself, and what you see is
 * either START or the one thing blocking it — is pinned by tests instead of by a phone.
 */
internal object RecordAction {

    enum class Kind {
        /** A capture is running. Red, always enabled. */
        STOP,

        /** Everything passes: green, the one dominant action on the screen. */
        START,

        /**
         * Recording is allowed but is not the thing to do first: the phone check is
         * distrusted ([Readiness.startIsPrimary]) or pre-flight found a problem. Enabled,
         * labelled START ANYWAY, never green.
         */
        START_ANYWAY,

        /** Setup must finish first; [Resolved.blockingStep] says which step. Disabled. */
        BLOCKED,

        /** The automatic pre-flight has not landed yet. Disabled. */
        WAITING_FOR_PREFLIGHT,
    }

    data class Resolved(
        val kind: Kind,
        val enabled: Boolean,
        /** For [Kind.BLOCKED]. */
        val blockingStep: Readiness.Step? = null,
        /** For [Kind.START_ANYWAY] from pre-flight: the first problem, in its own words. */
        val problem: String? = null,
        /** For [Kind.START_ANYWAY] from a distrusted phone check. */
        val suspectProfile: Boolean = false,
        /**
         * For [Kind.WAITING_FOR_PREFLIGHT]: whether to say "checking". Only once the
         * work has outlasted a flicker; before that the button is just disabled START.
         */
        val sayChecking: Boolean = false,
    )

    /**
     * @param preflightProblems the STOP lines of the last automatic pre-flight, or null
     *   while it has not landed.
     * @param preflightSlow the pre-flight has outlasted the flicker threshold.
     * @param mountAnswered the placement question has an answer. Only gates *enabled*:
     *   the screen shows the question and its own hint above the button.
     */
    fun resolve(
        i: Readiness.Inputs,
        recording: Boolean,
        phoneCheckRunning: Boolean,
        preflightProblems: List<String>?,
        preflightSlow: Boolean,
        mountAnswered: Boolean,
    ): Resolved = when {
        recording -> Resolved(Kind.STOP, enabled = true)
        !Readiness.canRecord(i) || phoneCheckRunning -> Resolved(
            Kind.BLOCKED,
            enabled = false,
            blockingStep = Readiness.whyCannotRecord(i) ?: Readiness.Step.PHONE_CHECK,
        )
        preflightProblems == null ->
            Resolved(Kind.WAITING_FOR_PREFLIGHT, enabled = false, sayChecking = preflightSlow)
        preflightProblems.isNotEmpty() ->
            Resolved(Kind.START_ANYWAY, enabled = mountAnswered, problem = preflightProblems.first())
        !Readiness.startIsPrimary(i) ->
            Resolved(Kind.START_ANYWAY, enabled = mountAnswered, suspectProfile = true)
        else -> Resolved(Kind.START, enabled = mountAnswered)
    }
}
