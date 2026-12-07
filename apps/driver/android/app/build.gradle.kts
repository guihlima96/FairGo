plugins {
    id("com.android.application")
    id("dev.flutter.flutter-gradle-plugin")
}
android {
    namespace = "br.fairgo.driver"
    compileSdk = flutter.compileSdkVersion
    ndkVersion = flutter.ndkVersion
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        applicationId = "br.fairgo.driver"
        testInstrumentationRunner = "br.fairgo.driver.PreviewInstrumentation"
        minSdk = 29
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }
}
dependencies {
    implementation("org.maplibre.gl:android-sdk:11.11.0")
}
flutter { source = "../.." }
