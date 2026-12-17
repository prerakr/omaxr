pluginManagement {
  repositories {
    mavenCentral()
    google()
    gradlePluginPortal()
  }
}

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    mavenCentral()
    google()
    // Termux's terminal-emulator and terminal-view libraries (Apache-2.0)
    maven("https://jitpack.io") { content { includeGroupByRegex("com\\.github\\.termux.*") } }
  }
}

rootProject.name = "omaxr"

include(":app")
include(":owl")
