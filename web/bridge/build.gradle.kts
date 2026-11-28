// Kotlin/JS bridge between the browser app and the shared engine.
// Engine code is not modified here; this module only sequences the public engine API.
plugins {
    alias(libs.plugins.kotlinMultiplatform)
}

kotlin {
    js(IR) {
        browser {
            webpackTask {
                mainOutputFileName = "game2048-engine.js"
            }
        }
        binaries.executable()
    }

    sourceSets {
        jsMain.dependencies {
            implementation(project(":shared"))
        }
    }
}
