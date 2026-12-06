package com.trackdaybuddy.app.screens

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Two defects the Pixel showed and 838 passing tests did not.
 *
 * **What this layer can and cannot see.** These tests run on a JVM with no display. They
 * can decide what is *said* (the figures, the reasons, the order). They cannot see what is
 * *drawn*: whether a View's canvas spills outside its box, whether two title bars stack,
 * whether text is dark on dark. A Compose UI test would, but it needs a device or Robolectric,
 * and `:app` has neither (and the brief was no emulator). So there is no test here that
 * renders the lap page and checks a pixel, and none is pretended.
 *
 * What can be tested is the *invariant that prevents each defect*, read from the source, in
 * the same spirit as `checkNoAndroidAll` and `MountChoiceTest`'s guard. That is weaker than
 * a render — it fails if someone bypasses the fix, not if the fix stops working — and is
 * labelled as such. The real check is a person looking at the phone.
 */
class EmbeddedViewGuardTest {

    private fun appRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val root = File(dir, "app/src/main")
            if (root.isDirectory) return root
            dir = dir.parentFile
        }
        throw AssertionError("could not find app/src/main from ${File("").absolutePath}: this guard guards nothing")
    }

    private fun code(file: File) = file.readLines().withIndex().filter {
        val t = it.value.trim()
        !t.startsWith("*") && !t.startsWith("//") && !t.startsWith("/*")
    }

    @Test
    fun `a framework View enters a Compose screen only through EmbeddedView`() {
        val sources = File(appRoot(), "kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(sources.size > 10, "found ${sources.size} sources; the walk is wrong")

        val offenders = sources.filter { it.name != "EmbeddedView.kt" }.flatMap { f ->
            code(f).filter { "AndroidView(" in it.value || "import androidx.compose.ui.viewinterop" in it.value }
                .map { "${f.name}:${it.index + 1}" }
        }
        assertEquals(
            emptyList<String>(), offenders,
            "AndroidView called directly. A View that fills with drawColor paints the whole clip, " +
                "not its own box, and inside a scrolling column the clip is the page " +
                "(the dark-on-dark lap page). Use components/EmbeddedView, which clips to bounds.",
        )

        val wrapper = code(File(appRoot(), "kotlin/com/trackdaybuddy/app/components/EmbeddedView.kt"))
        assertTrue(wrapper.any { "clipToBounds()" in it.value }, "EmbeddedView no longer clips; the spill is back")
    }

    @Test
    fun `the window theme has no action bar in either mode`() {
        for (dir in listOf("values", "values-night")) {
            val xml = File(appRoot(), "res/$dir/themes.xml").readText()
            assertTrue(
                Regex("""name="android:windowActionBar">\s*false""").containsMatchIn(xml),
                "$dir/themes.xml leaves the system action bar on: it stacks a second title above the app's own",
            )
            assertTrue(
                Regex("""name="android:windowNoTitle">\s*true""").containsMatchIn(xml),
                "$dir/themes.xml allows a window title",
            )
        }
    }
}
