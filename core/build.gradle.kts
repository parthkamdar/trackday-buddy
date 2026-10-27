plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":format"))

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

kotlin { jvmToolchain(17) }

tasks.test { useJUnitPlatform() }
