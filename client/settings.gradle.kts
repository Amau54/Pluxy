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
rootProject.name = "Pluxy"
include(":app")
include(":serverapp")
include(":receiver-core")
include(":receiver-dlna")
include(":receiver-cast")
include(":onde")
