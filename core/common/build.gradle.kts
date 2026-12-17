plugins {
    alias(libs.plugins.aether.jvm.library)
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.collections.immutable)
    api(libs.javax.inject)
}
