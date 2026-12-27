plugins {
    kotlin("jvm") version "2.2.20"
    kotlin("plugin.serialization") version "2.2.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20"
    application
}
version = "0.1.3"
project(":core").layout.buildDirectory.set(layout.buildDirectory.dir("shared-core"))
kotlin { compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
dependencies {
    implementation(project(":core"))
    implementation("org.jetbrains.compose.desktop:desktop-jvm-linux-x64:1.9.1")
    implementation("org.xerial:sqlite-jdbc:3.50.3.0")
    testImplementation(kotlin("test-junit"))
}
application { mainClass.set("fish.MainKt"); applicationName = "xiaoyu-notes" }
tasks.test {
    systemProperty("test.runtime",sourceSets.test.get().runtimeClasspath.asPath)
    inputs.dir("../shared/fixtures")
}
allprojects {
    tasks.withType<Jar>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}
