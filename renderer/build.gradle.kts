plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}
group = "io.github.fpqc.composecontent"

android {
    namespace = "io.github.fpqc.composecontent"
    compileSdk = 37
    compileSdkMinor = providers.gradleProperty("composeSdkMinor").orNull?.toInt() ?: 0
    defaultConfig { minSdk = 35 }
    buildFeatures { compose = true }
}
dependencies {
    implementation("androidx.savedstate:savedstate-ktx:1.5.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    api(platform("androidx.compose:compose-bom:" + providers.gradleProperty("bom").getOrElse("2026.06.01")))
    api("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    testImplementation("junit:junit:4.13.2")
}
