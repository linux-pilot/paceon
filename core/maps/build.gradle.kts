plugins {
    alias(libs.plugins.paceon.android.library)
    alias(libs.plugins.paceon.android.compose)
}

android {
    namespace = "app.paceon.core.maps"
}

dependencies {
    api(project(":core:model"))
    implementation(libs.maplibre.android)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
