plugins {
    alias(libs.plugins.aether.jvm.library)
    alias(libs.plugins.protobuf)
}

// The single source of truth for the wire schema lives at the repository root (`proto/`), shared with the Go backend.
sourceSets {
    main {
        proto {
            srcDir("../../proto")
        }
    }
}

protobuf {
    protoc {
        artifact = libs.protobuf.protoc.get().toString()
    }
    generateProtoTasks {
        all().configureEach {
            builtins {
                named("java") { option("lite") }
                register("kotlin") { option("lite") }
            }
        }
    }
}

dependencies {
    implementation(projects.core.common)
    api(libs.protobuf.kotlin.lite)
}
