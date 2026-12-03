plugins {
    alias(libs.plugins.paceon.android.library)
    alias(libs.plugins.paceon.android.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.paceon.feature.recording"
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:location"))
    implementation(project(":core:maps"))
    implementation(libs.androidx.activity.compose)
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
}
