plugins {
    alias(libs.plugins.aether.android.library)
    alias(libs.plugins.aether.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.aether.core.sync"
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.proto)
    implementation(projects.core.database)
    implementation(projects.core.network)
    implementation(projects.core.crypto)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.androidx.sqlite.framework)
    testImplementation(libs.androidx.test.core)
}
