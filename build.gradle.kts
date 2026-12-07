// Every plugin is declared once here, with its version, and applied in the modules
// that need it. Declaring a versioned plugin only in a subproject fails once another
// subproject has already put the same artifact on the build classpath unversioned.
plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// ---------------------------------------------------------------------------
// Structural rule: the pure-JVM modules must never gain an Android dependency.
// handbook/11-engineering.html §2 calls this the single most important structural rule
// in the repo, because it is what keeps one implementation of the maths running
// unchanged on the phone and in the desktop replay harness.
// ---------------------------------------------------------------------------
val androidFreeModules = setOf(":core", ":format", ":replay")

subprojects {
    if (path !in androidFreeModules) return@subprojects

    // Everything the check needs is captured here, at configuration time. Reaching
    // for `project` inside the action would break the configuration cache.
    // Captured by value. A script-level `val` here would be a script object
    // reference, which the configuration cache cannot serialize.
    val bannedImportPrefixes = listOf("import android.", "import androidx.", "import dalvik.")
    val bannedScriptTokens = listOf("com.android", "androidx", "kotlin-android")
    val modulePath = path
    val sourceDir = layout.projectDirectory.dir("src")
    val buildScript = layout.projectDirectory.file("build.gradle.kts")
    val reportFile = layout.buildDirectory.file("reports/check-no-android.txt")

    val checkNoAndroid = tasks.register("checkNoAndroid") {
        group = "verification"
        description = "Fails if $modulePath references the Android SDK."

        inputs.dir(sourceDir).withPropertyName("sources")
        inputs.file(buildScript).withPropertyName("buildScript")
        outputs.file(reportFile)

        doLast {
            val offenders = mutableListOf<String>()
            val root = sourceDir.asFile

            root.walkTopDown()
                .filter { it.isFile && it.extension in setOf("kt", "java") }
                .forEach { file ->
                    file.readLines().forEachIndexed { index, line ->
                        val trimmed = line.trim()
                        val banned = bannedImportPrefixes.firstOrNull { trimmed.startsWith(it) }
                        if (banned != null) {
                            offenders += "${file.relativeTo(root)}:${index + 1}: $trimmed"
                        }
                    }
                }

            val script = buildScript.asFile.readText()
            bannedScriptTokens.forEach { token ->
                if (script.contains(token)) {
                    offenders += "build.gradle.kts references '$token'"
                }
            }

            if (offenders.isNotEmpty()) {
                throw GradleException(
                    "$modulePath must stay Android-free (handbook/11-engineering.html §2):\n  " +
                        offenders.joinToString("\n  "),
                )
            }

            reportFile.get().asFile.apply {
                parentFile.mkdirs()
                writeText("$modulePath: Android-free OK\n")
            }
        }
    }

    tasks.matching { it.name == "check" }.configureEach { dependsOn(checkNoAndroid) }
}

tasks.register("checkNoAndroidAll") {
    group = "verification"
    description = "Runs the Android-free check across every pure-JVM module."
    dependsOn(androidFreeModules.map { "$it:checkNoAndroid" })
}
