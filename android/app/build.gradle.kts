plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.aswgroup.rfidinventory"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.aswgroup.rfidinventory"
        minSdk = 29          // TC22 ships with Android 13/14; RFD40 needs Android 10+
        targetSdk = 36
        // VERSION_CODE comes from the GitHub workflow (number of commits), so every published APK is newer.
        val vCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
        versionCode = vCode
        versionName = "1.0.$vCode"
    }
    signingConfigs {
        // Fixed key committed with the project: every build (any PC or GitHub run) has the SAME signature,
        // so a new APK installs over the previous one without uninstalling. Keep the repo private.
        getByName("debug") {
            storeFile = file("asw-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES", "/META-INF/LICENSE*", "/META-INF/NOTICE*",
        )
    }
}

dependencies {
    // Zebra RFID SDK for Android 2.0.5.297 (integrated rfidapi3lib .aar in app/libs)
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")

    implementation("androidx.security:security-crypto:1.1.0-alpha06")   // encrypted settings (SMB password)
    implementation("eu.agno3.jcifs:jcifs-ng:2.1.9")                     // Windows shared folder (SMB2/3)

    testImplementation("junit:junit:4.13.2")
}
