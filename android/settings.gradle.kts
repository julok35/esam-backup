pluginManagement {
    val mavenMirror: String by settings
    repositories {
        google()
        maven(mavenMirror)
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    val mavenMirror: String by settings
    repositories {
        google()
        maven(mavenMirror)
        mavenCentral()
    }
}

rootProject.name = "esam-sauvegarde"

// core : logique pure, sans API Android, testée en JVM.
// app : accès Android (SAF, services, compte Google) et écrans.
include(":core", ":app")
