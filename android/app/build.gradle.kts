import java.util.Properties
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Clé d'essai : hors du dépôt, qui est public. Le fichier de réglages (storeFile,
// storePassword, keyAlias, keyPassword) est donné par la variable d'environnement
// ESAM_KEYSTORE_PROPERTIES, ou posé dans android/keystore.properties (ignoré par git).
// Sans lui, la version release est compilée mais non signée.
val signingFile = System.getenv("ESAM_KEYSTORE_PROPERTIES")?.let { File(it) }
    ?: rootProject.file("keystore.properties")
val signingProperties = Properties().apply {
    if (signingFile.isFile) signingFile.inputStream().use { load(it) }
}

android {
    namespace = "fr.julok.esamsauvegarde"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "fr.julok.esamsauvegarde"
        minSdk = 34
        targetSdk = 36
        versionCode = 11
        versionName = "0.9.1-lot5"
    }

    signingConfigs {
        if (signingProperties.isNotEmpty()) {
            create("essai") {
                storeFile = File(signingProperties.getProperty("storeFile"))
                storePassword = signingProperties.getProperty("storePassword")
                keyAlias = signingProperties.getProperty("keyAlias")
                keyPassword = signingProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("essai")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Robolectric télécharge lui-même l'image d'Android des essais, sans passer par Gradle.
            it.systemProperty("robolectric.dependency.repo.id", "mavenMirror")
            it.systemProperty("robolectric.dependency.repo.url", providers.gradleProperty("mavenMirror").get())
            // Sans cela, GitHub n'affiche qu'une ligne par échec.
            it.testLogging.exceptionFormat = TestExceptionFormat.FULL
            // Android simulé manipule les descripteurs de fichiers de Java.
            it.jvmArgs("--add-opens=java.base/java.io=ALL-UNNAMED")
            // Dossier où ScreensTest garde une image de chaque écran. Rien n'est écrit sans lui.
            System.getenv("ESAM_CAPTURES")?.let { folder -> it.systemProperty("esam.captures", folder) }
        }
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.androidx.core)
    implementation(libs.play.services.auth)
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    testImplementation(libs.junit)
    // Android simulé sur ordinateur : ouvre les vrais écrans et la vraie base, sans téléphone.
    testImplementation(libs.robolectric)
    testImplementation(libs.mockwebserver)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test)
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
}
