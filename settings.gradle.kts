pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        mavenLocal()
        maven("https://github.com/Suwayomi/Suwayomi-Server/raw/android-jar/") {
            content {
                includeModule("com.github.Suwayomi", "android-jar")
            }
        }
        maven("https://jitpack.io")
    }
}

rootProject.name = "cloudstream-windows"

include(":library")
project(":library").projectDir = file("android-reference/library")

include(":common")
project(":common").projectDir = file("common")

include(":android-stubs")
project(":android-stubs").projectDir = file("engines/cloudstream/android-stubs")

include(":plugin-runtime")
project(":plugin-runtime").projectDir = file("engines/cloudstream/plugin-runtime")

include(":player-abstraction")
project(":player-abstraction").projectDir = file("player-abstraction")

include(":mihon-ipc")
project(":mihon-ipc").projectDir = file("engines/mihon/mihon-ipc")

include(":mihon-compat")
project(":mihon-compat").projectDir = file("engines/mihon/mihon-compat")

include(":mihon-runtime")
project(":mihon-runtime").projectDir = file("engines/mihon/mihon-runtime")

include(":mihon-worker")
project(":mihon-worker").projectDir = file("engines/mihon/mihon-worker")

include(":desktop-app")
project(":desktop-app").projectDir = file("desktop-app")
