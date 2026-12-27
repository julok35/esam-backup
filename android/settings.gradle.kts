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

rootProject.name = "esam-sauvegarde"

// core : logique pure, sans API Android, testée en JVM.
// app : accès Android (SAF, services, compte Google) et écrans.
include(":core", ":app")
