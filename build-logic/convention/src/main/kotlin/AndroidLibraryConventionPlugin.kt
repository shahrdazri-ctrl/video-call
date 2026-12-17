import com.aether.buildlogic.configureJUnit5
import com.aether.buildlogic.configureKotlinAndroid
import com.aether.buildlogic.libs
import com.aether.buildlogic.version
import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies

class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.library")
        pluginManager.apply("org.jetbrains.kotlin.android")
        pluginManager.apply("aether.quality")
        extensions.configure<LibraryExtension> {
            configureKotlinAndroid(this)
            testOptions.targetSdk = libs.version("targetSdk").toInt()
            lint.targetSdk = libs.version("targetSdk").toInt()
            defaultConfig.consumerProguardFiles("consumer-rules.pro")
            // Library resources are namespaced by module path to avoid collisions in :app.
            resourcePrefix = null
        }
        dependencies {
            add("implementation", libs.findLibrary("kotlinx-coroutines-android").get())
            add("androidTestImplementation", libs.findLibrary("androidx-test-runner").get())
            add("androidTestImplementation", libs.findLibrary("androidx-test-ext-junit").get())
            add("androidTestImplementation", libs.findLibrary("kotlinx-coroutines-test").get())
        }
        configureJUnit5(android = true)
    }
}
