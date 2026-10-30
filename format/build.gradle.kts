plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

/**
 * This module runs on the phone, so it may use only the Java APIs Android has.
 *
 * `:core` and `:format` are plain Kotlin/JVM modules, which means Android lint does not
 * analyse them — it reports them as external dependencies and skips them. So the one
 * check that caught the last API-level crash is blind to exactly the code that reads
 * session files.
 *
 * `-Xjdk-release=8` closes that. It compiles against the Java 8 API surface, which is
 * what minSdk 29 can be relied on to provide, and turns a runtime `NoSuchMethodError`
 * on the Note 10 into a compile error here.
 *
 * It was `InputStream.readNBytes` — Java 9, Android API 33 — present since the first
 * commit, so reading a session on an API 31 phone had never once worked. It compiled,
 * every JVM test passed, and the phone threw. See ADR 0009.
 */
kotlin { jvmToolchain(17) }

// Main only. Tests run on this machine's JVM and never reach a phone, so they keep
// Java 17 — JUnit 6 requires it, and restricting them would buy nothing.
tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileKotlin") {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
        freeCompilerArgs.add("-Xjdk-release=8")
    }
}
tasks.named<JavaCompile>("compileJava") {
    sourceCompatibility = "1.8"
    targetCompatibility = "1.8"
}

tasks.test { useJUnitPlatform() }
