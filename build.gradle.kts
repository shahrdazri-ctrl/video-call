// Root build: plugin versions are declared once here (apply false) and consumed by modules/build-logic.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.room) apply false
    alias(libs.plugins.protobuf) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.baselineprofile) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.dependency.guard) apply false
    alias(libs.plugins.android.junit5) apply false
}

/**
 * Module boundary guard (Phase 003). Enforces strict unidirectional dependencies:
 *  - :core:common and :core:proto depend on no Aether module except (proto → common).
 *  - :core:* may only depend on the core modules listed in [allowedCore].
 *  - :feature:* may depend on :core:* only — never on another feature or :app.
 *  - Only :app (and :benchmark via targetProjectPath) may depend on features.
 */
val allowedCore = mapOf(
    ":core:common" to emptySet(),
    ":core:proto" to setOf(":core:common"),
    ":core:designsystem" to setOf(":core:common"),
    ":core:database" to setOf(":core:common"),
    ":core:crypto" to setOf(":core:common"),
    ":core:network" to setOf(":core:common", ":core:proto"),
    ":core:sync" to setOf(":core:common", ":core:proto", ":core:database", ":core:network", ":core:crypto"),
    ":core:media" to setOf(":core:common", ":core:crypto", ":core:network", ":core:database", ":core:designsystem"),
    ":core:webrtc" to setOf(":core:common", ":core:proto", ":core:network", ":core:crypto", ":core:database"),
)

val verifyModuleBoundaries by tasks.registering {
    group = "verification"
    description = "Fails the build if any module violates the Aether module dependency rules."
    val edges = provider {
        subprojects.flatMap { p ->
            p.configurations
                .filter { it.name in setOf("api", "implementation", "compileOnly", "runtimeOnly") }
                .flatMap { c -> c.dependencies.withType<ProjectDependency>().map { p.path to it.path } }
        }
    }
    doLast {
        val violations = edges.get().mapNotNull { (from, to) ->
            when {
                from == ":app" || from == ":benchmark" -> null
                from.startsWith(":feature:") && (to.startsWith(":feature:") || to == ":app") -> "$from → $to (feature isolation)"
                from.startsWith(":feature:") -> null
                from.startsWith(":core:") && to !in allowedCore.getValue(from) -> "$from → $to (not an allowed core edge)"
                else -> null
            }
        }.distinct()
        check(violations.isEmpty()) { "Module boundary violations:\n" + violations.joinToString("\n") { "  - $it" } }
        logger.lifecycle("Module boundaries OK (${edges.get().size} project edges checked)")
    }
}

/*
 * Phase 194 — reproducible builds. Every JAR/ZIP the build produces (library class jars, AAR contents, source and
 * test archives) gets fixed timestamps and a stable entry order, so release artifacts depend only on the commit.
 * AGP already writes APK/AAB entries with fixed timestamps; scripts/verify_reproducible_build.sh checks the result.
 */
subprojects {
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}
