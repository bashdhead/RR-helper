plugins { alias(libs.plugins.android.library) }

android {
    namespace = "com.rr.vnc"
    compileSdk = 34
    defaultConfig {
        minSdk = 24
    }
    buildTypes {
        getByName("release") {
            // The helper application performs whole-program shrinking. Keeping
            // this library unshrunk also leaves its direct JVM bridge tests
            // runnable in the release unit-test variant.
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}
dependencies { testImplementation(libs.junit) }
