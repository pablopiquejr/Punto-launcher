plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tinta.launcher"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.tinta.launcher"
        minSdk = 26
        targetSdk = 35
        // En GitHub Actions el número de versión sube solo con cada publicación
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 69
        versionName = System.getenv("VERSION_NAME") ?: "7.64"
        // Repositorio del que se actualiza la app (en GitHub Actions, el propio repositorio)
        buildConfigField("String", "UPDATE_REPO", "\"${System.getenv("GITHUB_REPOSITORY") ?: "pablopiquejr/Punto-launcher"}\"")
    }
    buildFeatures { buildConfig = true }
    // Siempre la misma clave: si cambiara, Android no dejaría actualizar sin desinstalar.
    // En GitHub viene del secreto PUNTO_KEYSTORE_B64; en local, de keystore/punto.jks (no se sube).
    val keyFile = System.getenv("PUNTO_KEYSTORE")?.let { file(it) } ?: rootProject.file("keystore/punto.jks")
    signingConfigs {
        create("punto") {
            storeFile = keyFile
            storePassword = System.getenv("PUNTO_KEYSTORE_PASSWORD") ?: "android"
            keyAlias = System.getenv("PUNTO_KEY_ALIAS") ?: "androiddebugkey"
            keyPassword = System.getenv("PUNTO_KEY_PASSWORD") ?: "android"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName(if (keyFile.exists()) "punto" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

android.testOptions.unitTests.isIncludeAndroidResources = true
// las pruebas van en español salvo las que eligen inglés (el idioma por defecto sigue al del móvil)
tasks.withType<Test>().configureEach { systemProperty("punto.lang", "es") }

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

// Capturas con Robolectric: usa el runtime de Android descargado localmente si existe
tasks.withType<Test>().configureEach {
    System.getenv("ROBO_DIR")?.let {
        systemProperty("robolectric.offline", "true")
        systemProperty("robolectric.dependency.dir", it)
    }
}
