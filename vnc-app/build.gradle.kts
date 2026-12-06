plugins { alias(libs.plugins.android.application) }

android {
    namespace = "com.rr.vnc"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.rr.vnc"
        minSdk = 24
        targetSdk = 34
        versionCode = 113
        versionName = "1.1.3"
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    sourceSets {
        getByName("main") {
            java.srcDirs("../vnc/src/main/java")
            res.srcDirs("../vnc/src/main/res")
            assets.srcDirs("../vnc/src/main/assets")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies { testImplementation(libs.junit) }
