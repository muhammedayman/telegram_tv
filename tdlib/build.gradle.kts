// Telegram's official library, built from https://github.com/tdlib/td. Don't edit these sources by hand.
plugins { id("com.android.library") }

android {
    namespace = "org.drinkless.tdlib"
    compileSdk = 36
    defaultConfig {
        minSdk = 23
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies { implementation("androidx.annotation:annotation:1.9.1") }
