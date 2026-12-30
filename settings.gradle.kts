pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "SpendWise"

// The engine stays a standalone build with its own tests; the app uses it as a library.
includeBuild("spendwise-engine") {
    dependencySubstitution { substitute(module("spendwise:engine")).using(project(":")) }
}
include(":app")
