import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// La clave vive fuera del repositorio. Sin ella solo se pueden compilar variantes de depuración.
val signing = File(System.getProperty("user.home"), ".android-keys/ig-stickers/keystore.properties")
    .takeIf(File::exists)?.let { file -> Properties().apply { file.inputStream().use(::load) } }

android {
    namespace = "app.igstickers"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    // La misma que en :media. Sin ella Gradle no encuentra `strip` y el APK conserva los símbolos de depuración.
    ndkVersion = "27.1.12297006"

    defaultConfig {
        applicationId = "app.igstickers"
        minSdk = 34
        targetSdk = 37
        versionCode = 3
        versionName = "1.0.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
    }
    androidResources { localeFilters += "es" }
    signingConfigs {
        if (signing != null) {
            create("release") {
                storeFile = File(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        debug {
            // Misma clave que release: se puede actualizar de una a otra sin perder datos.
            if (signing != null) signingConfig = signingConfigs.getByName("release")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (signing != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    packaging { resources.excludes += setOf("META-INF/**", "kotlin/**", "DebugProbesKt.bin") }
    lint {
        abortOnError = true
        checkDependencies = true
    }
}

dependencies {
    implementation(project(":media"))
    implementation(project(":instagram"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.runtime)
    implementation(libs.work.runtime)
    implementation(libs.splashscreen)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext)
    androidTestImplementation(libs.test.uiautomator)
}
