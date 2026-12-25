plugins {
    id("com.android.application")
    id("com.chaquo.python")
}
android {
    namespace = "com.group7.eventtodo"
    compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig {
        applicationId = if (providers.gradleProperty("qaApp").isPresent) "com.group7.eventtodo.qa" else "com.group7.eventtodo"
        manifestPlaceholders["appLabel"] = "SnaPlan"
        minSdk = 28
        targetSdk = 35
        testInstrumentationRunner = if (providers.gradleProperty("reviewUiTest").isPresent) "com.group7.eventtodo.ReviewDeviceProbe" else if (providers.gradleProperty("iconUiTest").isPresent) "com.group7.eventtodo.IconDeviceProbe" else if (providers.gradleProperty("plannerUiTest").isPresent) "com.group7.eventtodo.PlannerDeviceProbe" else "com.group7.eventtodo.QualityProbe"
        versionCode = 29
        versionName = "0.11.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    if (providers.gradleProperty("qaApp").isPresent) {
        sourceSets.getByName("main") {
            java.srcDir("src/qa/java")
            manifest.srcFile("src/qa/AndroidManifest.xml")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    androidResources { noCompress += "traineddata" }
    buildTypes { release { isMinifyEnabled = false } }
    signingConfigs {
        getByName("debug") {
            val localKey = rootProject.file("build/mobile-debug.keystore")
            if (localKey.exists()) {
                storeFile = localKey
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }
}
chaquopy {
    defaultConfig {
        version = "3.12"
        buildPython(providers.environmentVariable("EVENT_TODO_BUILD_PYTHON").getOrElse("python3"))
    }
}
dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
