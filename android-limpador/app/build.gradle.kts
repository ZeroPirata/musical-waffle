plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.limpa.a54"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.limpa.a54"
        minSdk = 30
        targetSdk = 35
        versionCode = 6
        versionName = "1.5"
    }

    signingConfigs {
        // Chave fixa guardada no projeto: assim as próximas versões instalam por cima
        create("fixa") {
            storeFile = file("limpa-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixa")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all { t ->
            // Pasta local com o android-all do Robolectric (evita download na hora do teste)
            System.getProperty("roboDir")?.let { t.systemProperty("robolectric.offline", "true"); t.systemProperty("robolectric.dependency.dir", it) }
            System.getProperty("shots")?.let { t.systemProperty("shots", it) }
            // capturas de tela (Robolectric) só rodam quando pedidas com -Dshots=<pasta>
            if (System.getProperty("shots") == null) t.exclude("**/ScreenshotTest*")
        }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
