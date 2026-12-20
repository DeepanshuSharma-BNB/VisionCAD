plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.visioncad"
    compileSdk = 37
    defaultConfig {
        applicationId = "dev.visioncad.scanner"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        release { ndk { abiFilters.addAll(listOf("arm64-v8a", "x86_64")) } }
        debug { ndk { abiFilters.addAll(listOf("arm64-v8a", "x86_64")) } }
    }
    buildFeatures { compose = true }
    androidResources { noCompress += "tflite" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { jniLibs.pickFirsts += "**/libc++_shared.so"; resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

val dat = "1.2.0"
dependencies {
    implementation("com.meta.wearable:mwdat-core:$dat")
    implementation("com.meta.wearable:mwdat-camera:$dat")
    implementation("com.google.ai.edge.litert:litert:1.4.2")
    implementation("org.opencv:opencv:4.12.0")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.fragment:fragment:1.8.9")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")

    testImplementation("junit:junit:4.13.2")
    // Never ship simulated devices or test footage in the personal APK.
    debugImplementation("com.meta.wearable:mwdat-mockdevice:$dat")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.09.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
}
