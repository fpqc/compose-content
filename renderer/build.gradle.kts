plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "dev.contentcompose"
    compileSdk = 37
    defaultConfig { minSdk = 35 }
    buildFeatures { compose = true }
}
dependencies {
    implementation("androidx.savedstate:savedstate-ktx:1.5.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    api(platform("androidx.compose:compose-bom:" + providers.gradleProperty("bom").get()))
    api("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    testImplementation("junit:junit:4.13.2")
}
