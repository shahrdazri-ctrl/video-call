plugins {
    alias(libs.plugins.aether.android.library)
    alias(libs.plugins.aether.android.hilt)
}

android {
    namespace = "com.aether.core.media"
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.crypto)
    implementation(projects.core.network)
    implementation(projects.core.database)
}
