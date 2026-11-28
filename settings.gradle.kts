pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ultimate-2048"

include(":shared")
include(":web-bridge")
project(":web-bridge").projectDir = file("web/bridge")
include(":android")
