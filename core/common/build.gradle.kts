plugins {
    alias(libs.plugins.paceon.jvm.library)
}

dependencies {
    api(project(":core:model"))
    testImplementation(libs.junit)
}
