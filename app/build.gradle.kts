plugins { id("com.android.application") version "9.0.0" }

android {
    namespace = "ir.hesabyar.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "ir.hesabyar.app"
        minSdk = 28
        targetSdk = 36
        versionCode = 19
        versionName = "1.4.4"
        testInstrumentationRunner = "ir.hesabyar.app.AppChecks"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
