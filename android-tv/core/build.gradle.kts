plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    api(libs.okhttp)
    api(libs.serialization.json)
    api(libs.coroutines.core)
    implementation(libs.quickjs.kt)
    implementation(libs.newpipe.extractor)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

tasks.test {
    val liveTest = providers.gradleProperty("liveTest").orElse("false").get()
    systemProperty("mytube.liveTest", liveTest)
    testLogging {
        showStandardStreams = liveTest.equals("true", ignoreCase = true)
    }
}
