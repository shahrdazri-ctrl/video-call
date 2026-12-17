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
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.lifecycle.process)
    implementation(variantOf(libs.zstd.jni) { artifactType("aar") })

    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.zstd.jni)
}
