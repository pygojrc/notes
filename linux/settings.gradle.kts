pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal(); google() }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google { content { includeGroupByRegex("androidx.*"); includeGroupByRegex("com.android.*") } }
    }
}
rootProject.name = "XiaoyuDesktop"
include(":core")
project(":core").projectDir = file("../shared/core")
