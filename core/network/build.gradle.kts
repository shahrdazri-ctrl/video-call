plugins {
    alias(libs.plugins.aether.android.library)
    alias(libs.plugins.aether.android.hilt)
}

android {
    namespace = "com.aether.core.network"
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.proto)
    // Android: the AAR ships libzstd-jni for every ABI. JVM unit tests: the plain jar carries host natives.
    implementation("${libs.zstd.jni.get()}@aar")
    testImplementation(libs.zstd.jni)
}
