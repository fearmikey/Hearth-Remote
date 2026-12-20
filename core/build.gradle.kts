import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    api(libs.bouncycastle.bcprov)
    testImplementation(libs.junit)
}

tasks.test {
    useJUnit()
    maxHeapSize = "1g"
    // Opt-in end-to-end tests against pyatv's fake Apple TV: HEARTH_FAKE_ATV=host:companionPort
    System.getenv("HEARTH_FAKE_ATV")?.let { environment("HEARTH_FAKE_ATV", it) }
    testLogging {
        events("failed")
        showStandardStreams = true
    }
}
