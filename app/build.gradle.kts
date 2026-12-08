import java.util.Date

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.rr.helper"
    compileSdk = 34

    buildFeatures {
        viewBinding = true
    }

    defaultConfig {
        applicationId = "com.rr.helper"
        minSdk = 24
        targetSdk = 34
        versionCode = 46
        versionName = "1.10.17"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        getByName("release") {
            isShrinkResources = true
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android.txt"),
                "proguard-rules.pro"
            )
        }
        setProperty("archivesBaseName", "${defaultConfig.versionName}-${defaultConfig.hashCode()}")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {

    implementation(libs.appcompat)
    implementation(libs.material)
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
    implementation(libs.appcompat)
    implementation(libs.androidx.constraintlayout.constraintlayout)
    implementation(libs.material)
    implementation(libs.androidx.databinding.viewbinding)
    implementation(libs.androidx.preference.preference)
    implementation(libs.androidx.palette.palette)
    implementation(libs.androidx.work.work.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.com.github.topjohnwu.libsu.core)
    implementation(libs.com.github.topjohnwu.libsu.service)
    implementation(libs.com.github.topjohnwu.libsu.nio)
}
