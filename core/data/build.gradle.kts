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
    api(project(":core:network"))
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    api(libs.androidx.work.runtime)
    api(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.retrofit.kotlinx.serialization)
    androidTestImplementation(libs.androidx.work.testing)
}
