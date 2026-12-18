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
    implementation(libs.androidx.work.runtime)
    implementation(libs.firebase.messaging)
    // The UnifiedPush connector depends on JVM Tink, which pulls in full protobuf-java 4.x. That clashes with the
    // protobuf-javalite 3.25.5 runtime pinned for LiveKit. Use Tink's Android artifact, which shades its protobuf.
    implementation(libs.unifiedpush.connector) {
        exclude(group = "com.google.crypto.tink", module = "tink")
    }
    implementation(libs.tink.android)
    implementation(libs.playServices.nearby)
    implementation(libs.kotlinx.coroutines.playServices)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.core.ktx)
    ksp(libs.androidx.hilt.compiler)

    testImplementation(libs.androidx.sqlite.framework)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.zstd.jni)
    testImplementation(libs.bouncycastle.prov)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
}
