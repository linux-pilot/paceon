plugins {
    alias(libs.plugins.paceon.android.library)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.paceon.core.data"
}

dependencies {
    api(project(":core:database"))
    api(project(":core:common"))
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
}
