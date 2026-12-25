import java.text.SimpleDateFormat
import java.util.Date

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    jvmToolchain(21)
}

android {
    namespace = "com.bimmerpulse"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bimmerpulse"
        // 33: companion device presence (car trigger) and runtime notification permission.
        minSdk = 33
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Android Auto (car screen and instrument cluster) lives only in the sideload flavor: app/src/sideload and
    // app/src/testSideload, plus the sideloadImplementation dependency below. The play flavor has none of it, so a
    // Play Store build is just `assemblePlayRelease`; dropping Android Auto for good means deleting those two
    // folders, this block and that dependency line.
    flavorDimensions += "distribution"
    productFlavors {
        create("sideload") {
            dimension = "distribution"
            isDefault = true
        }
        create("play") {
            dimension = "distribution"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlinOptions {
        jvmTarget = "21"
    }

    buildFeatures {
        compose = true
    }

    // APK 이름: BimmerPulse-<빌드 날짜_시간>.apk
    val buildStamp = SimpleDateFormat("yyyyMMdd-HHmmss").format(Date())
    applicationVariants.all {
        outputs.all {
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                "BimmerPulse-$buildStamp.apk"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    // Compose BOM
    implementation(platform("androidx.compose:compose-bom:2024.11.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Dashboard layout persistence and drag-to-reorder. Pinned to releases built for this toolchain
    // (Kotlin 2.0, Compose 1.7 / BOM 2024.11, compileSdk 35); newer ones pull newer Compose/Kotlin.
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("sh.calvin.reorderable:reorderable:2.4.3")

    // The map of a drive's route (OpenStreetMap tiles, no API key).
    implementation("org.osmdroid:osmdroid-android:6.1.20")

    // Android Auto, sideload flavor only (see productFlavors). 1.7.x builds with this toolchain (AGP 8.7, compileSdk 35).
    "sideloadImplementation"("androidx.car.app:app:1.7.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.11.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
