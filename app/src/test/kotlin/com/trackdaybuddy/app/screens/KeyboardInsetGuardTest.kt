package com.trackdaybuddy.app.screens

import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The keyboard covered the field the rider was typing into.
 *
 * Reported from the Pixel on 2026-12-06: typing into "Who is riding?" on the setup guide
 * put the on-screen keyboard over the field, and the column's scroll could not bring it
 * back. The cause is a pairing, which is why neither half looks wrong on its own:
 * `MainActivity` calls `enableEdgeToEdge()`, and an edge-to-edge window is **never
 * resized** for the IME, so `android:windowSoftInputMode="adjustResize"` in the manifest
 * does nothing. The content keeps its full height, the viewport never shrinks, and a
 * `verticalScroll` has nothing extra to scroll to. `Modifier.imePadding()` is what
 * actually reserves the space.
 *
 * **What this layer can and cannot see.** These tests run on a JVM with no display and no
 * input method. They cannot open a keyboard, and they cannot see whether a field ends up
 * above it — that needs a device, and the real check is a person typing on the phone.
 * What they can do is hold the invariant that prevents the defect, read from the source,
 * in the same spirit as [EmbeddedViewGuardTest]. It fails if someone removes the fix, not
 * if the fix stops working.
 */
class KeyboardInsetGuardTest {

    private fun appRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val root = File(dir, "app/src/main")
            if (root.isDirectory) return root
            dir = dir.parentFile
        }
        throw AssertionError("could not find app/src/main from ${File("").absolutePath}: this guard guards nothing")
    }

    private fun sources() = File(appRoot(), "kotlin").walkTopDown()
        .filter { it.isFile && it.extension == "kt" }.toList()

    /** Lines that are not comments, so a mention in KDoc never satisfies a guard. */
    private fun code(file: File) = file.readLines().filter {
        val t = it.trim()
        !t.startsWith("*") && !t.startsWith("//") && !t.startsWith("/*")
    }

    @Test
    fun `the shell every screen is drawn in reserves space for the keyboard`() {
        val shell = File(appRoot(), "kotlin/com/trackdaybuddy/app/screens/AppShell.kt")
        assertTrue(shell.isFile, "AppShell.kt is gone; this guard guards nothing")
        assertTrue(
            code(shell).any { it.contains("imePadding()") },
            "AppShell no longer applies imePadding. enableEdgeToEdge means the window is " +
                "not resized for the keyboard, so without this the IME covers whatever " +
                "field is focused and scrolling cannot reach it.",
        )
    }

    @Test
    fun `every text field is drawn inside that shell`() {
        // The guard above only protects screens the Scaffold in AppShell wraps. A text
        // field on a screen with its own Scaffold — a navigation destination such as
        // SettingsPage or LapDetailPage — would need its own imePadding, and would have
        // exactly the same defect with nothing to catch it.
        val inShell = setOf("RecordScreen.kt", "SetupGuide.kt", "SessionsScreen.kt")
        val withFields = sources()
            .filter { f -> code(f).any { it.contains("TextField(") } }
            .map { it.name }
            .toSet()
        assertTrue(
            withFields.isNotEmpty(),
            "no TextField found anywhere; the search is wrong, so this guard guards nothing",
        )
        val outside = withFields - inShell
        assertTrue(
            outside.isEmpty(),
            "these screens hold a text field but are not drawn inside AppShell's Scaffold, " +
                "so AppShell's imePadding does not cover them: $outside. Give each its own " +
                "imePadding and add it to the list here, or the keyboard will cover the field.",
        )
    }

    @Test
    fun `the record screen can start the phone check without going back through setup`() {
        // Until 2026-12-07 the capability probe was reachable only as setup step
        // PHONE_CHECK, so once setup was finished a rider could not ask for it again
        // unless ProfileQuality independently distrusted the profile.
        val record = File(appRoot(), "kotlin/com/trackdaybuddy/app/screens/RecordScreen.kt")
        assertTrue(record.isFile, "RecordScreen.kt is gone; this guard guards nothing")
        val lines = code(record)
        assertTrue(
            lines.any { it.contains("onRunPhoneCheck") },
            "the record screen no longer offers the phone check; a rider whose setup is " +
                "complete then has no way to run it at all.",
        )
        assertTrue(
            lines.any { it.contains("state.nudge?.step == Readiness.Step.PHONE_CHECK") },
            "the control no longer stands down for the setup nudge, so the phone check " +
                "can be offered twice on one screen.",
        )
    }
}
