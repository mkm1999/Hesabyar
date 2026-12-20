pluginManagement {
    repositories {
        google()
        mavenCentral()
        providers.gradleProperty("googleMavenMirror").orNull?.let { mirror ->
            maven(mirror) {
                content {
                    includeGroupByRegex("com\\.android(\\..*)?")
                    includeGroupByRegex("androidx(\\..*)?")
                    includeGroup("com.google.testing.platform")
                }
            }
        }
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        providers.gradleProperty("googleMavenMirror").orNull?.let { mirror ->
            maven(mirror) {
                content {
                    includeGroupByRegex("com\\.android(\\..*)?")
                    includeGroupByRegex("androidx(\\..*)?")
                    includeGroup("com.google.testing.platform")
                }
            }
        }
    }
}

rootProject.name = "HesabYar"
include(":app")
