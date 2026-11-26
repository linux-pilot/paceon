import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.kotlin.dsl.configure

/** Pure-Kotlin module (no Android): fast plain-JUnit tests. */
class JvmLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.jvm")
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JAVA_VERSION
            targetCompatibility = JAVA_VERSION
        }
        // CI and README run `testDebugUnitTest` across all modules; pure-JVM modules call it `test`.
        tasks.register("testDebugUnitTest") { dependsOn("test") }
        configureKotlinJvmTarget()
    }
}
