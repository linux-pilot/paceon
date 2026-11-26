plugins {
    alias(libs.plugins.paceon.android.library)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.paceon.core.location"
}

dependencies {
    api(project(":core:data"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
