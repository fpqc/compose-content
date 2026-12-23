plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "io.github.fpqc.composecontent.sample"
    compileSdk = 37
    compileSdkMinor = providers.gradleProperty("composeSdkMinor").orNull?.toInt() ?: 0
    defaultConfig {
        applicationId = "io.github.fpqc.composecontent.sample"
        minSdk = 35
        targetSdk = 36
    }
    buildFeatures { compose = true }
}
dependencies {
    implementation("androidx.savedstate:savedstate-ktx:1.5.0")
    implementation(project(":renderer"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.13.0")
}
