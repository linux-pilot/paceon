plugins {
    alias(libs.plugins.paceon.android.library)
    alias(libs.plugins.paceon.android.compose)
}

android {
    namespace = "app.paceon.core.designsystem"
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))

    testImplementation(libs.junit)
}
