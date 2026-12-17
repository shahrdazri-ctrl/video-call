plugins {
    alias(libs.plugins.aether.android.library)
    alias(libs.plugins.aether.android.hilt)
    alias(libs.plugins.room)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.aether.core.database"
    sourceSets {
        // Exported Room schemas feed MigrationTestHelper on both the JVM (Robolectric) and the emulator.
        getByName("test").assets.srcDir("$projectDir/schemas")
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

ksp {
    arg("room.generateKotlin", "true")
    arg("room.incremental", "true")
}

dependencies {
    implementation(projects.core.common)

    api(libs.room.runtime)
    api(libs.room.ktx)
    api(libs.room.paging)
    api(libs.androidx.sqlite)
    ksp(libs.room.compiler)
    implementation(libs.sqlcipher.android)
    // Shared user preferences (privacy, notifications, accessibility, …) read across modules (Phases 167–177).
    api(libs.androidx.datastore)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.room.testing)
    testImplementation(libs.androidx.paging.testing)
    testImplementation(libs.androidx.sqlite.framework)
    testImplementation(libs.sqlite.jdbc)

    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.androidx.paging.testing)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.sqlite.framework)
}
