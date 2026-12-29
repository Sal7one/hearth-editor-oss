pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "hearth-editor"
include(":app", ":editor-core", ":native-bindings")
include(":core-common", ":core-navigation", ":core-model", ":core-data", ":core-ui", ":core-automation")
include(":feature-home", ":feature-photo", ":feature-video", ":feature-intake", ":feature-export", ":feature-settings", ":feature-workflows")
include(":feature-compare")
project(":native-bindings").projectDir = file("bindings/kmp")

include(":core-ai-models")
include(":core-craft")
include(":feature-craft")
include(":feature-workshop")
