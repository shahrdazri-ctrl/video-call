plugins {
    alias(libs.plugins.aether.android.library)
    alias(libs.plugins.aether.android.hilt)
}

android {
    namespace = "com.aether.core.crypto"
}

dependencies {
    implementation(projects.core.common)
    implementation(libs.bouncycastle.prov)
}
