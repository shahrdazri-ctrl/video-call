import com.aether.buildlogic.libs
import io.gitlab.arturbosch.detekt.Detekt
import io.gitlab.arturbosch.detekt.extensions.DetektExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.withType
import org.jlleitschuh.gradle.ktlint.KtlintExtension

/** Detekt (incl. security/logging rules from config/detekt) + Ktlint for every module. */
class QualityConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("io.gitlab.arturbosch.detekt")
        pluginManager.apply("org.jlleitschuh.gradle.ktlint")
        extensions.configure<DetektExtension> {
            buildUponDefaultConfig = true
            allRules = false
            parallel = true
            config.setFrom(rootProject.files("config/detekt/detekt.yml"))
            baseline = file("detekt-baseline.xml").takeIf { it.exists() }
        }
        dependencies {
            add("detektPlugins", libs.findLibrary("detekt-formatting").get())
        }
        tasks.withType<Detekt>().configureEach {
            jvmTarget = "17"
            exclude("**/build/**", "**/generated/**")
            reports {
                html.required.set(true)
                sarif.required.set(true)
                xml.required.set(false)
                txt.required.set(false)
            }
        }
        extensions.configure<KtlintExtension> {
            version.set("1.5.0")
            android.set(true)
            ignoreFailures.set(false)
            filter {
                exclude { it.file.path.contains("/build/") || it.file.path.contains("/generated/") }
            }
        }
    }
}
