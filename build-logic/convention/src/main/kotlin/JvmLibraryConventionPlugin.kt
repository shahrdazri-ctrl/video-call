import com.aether.buildlogic.configureJUnit5
import com.aether.buildlogic.configureKotlinJvm
import org.gradle.api.Plugin
import org.gradle.api.Project

class JvmLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.jvm")
        pluginManager.apply("aether.quality")
        configureKotlinJvm()
        configureJUnit5(android = false)
    }
}
