pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "ThorTracker"
includeBuild("libs/cartridge-ui")
include(":app", ":core", ":deck", ":linux-arm64", ":brick")
