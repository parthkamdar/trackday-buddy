plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

dependencies {
    implementation(project(":core"))

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

kotlin { jvmToolchain(17) }

application {
    mainClass.set("com.trackdaybuddy.replay.MainKt")
    applicationName = "tdb"
}

tasks.test { useJUnitPlatform() }
