plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "org.servobrowser.engine"
    compileSdk = 37

    defaultConfig {
        minSdk = 29
        consumerProguardFiles("consumer-rules.pro")
    }

    flavorDimensions += "engine"
    productFlavors {
        create("unpatched") {
            dimension = "engine"
        }
        create("patched") {
            dimension = "engine"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":engine-api"))
    "unpatchedImplementation"(files("libs/servo-browser-unpatched.aar"))
    "patchedImplementation"(files("libs/servo-browser-patched.aar"))
}
