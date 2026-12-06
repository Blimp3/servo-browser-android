plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "org.servobrowser.browser"
    compileSdk = 37
    testBuildType = "dev"

    defaultConfig {
        applicationId = "org.servobrowser.browser"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        getByName("debug") {
            // Uses default Android debug keystore for dev and local release installs.
        }
    }

    flavorDimensions += "engine"
    productFlavors {
        create("unpatched") {
            dimension = "engine"
            applicationIdSuffix = ".unpatched"
            versionNameSuffix = "-unpatched"
            buildConfigField("String", "ENGINE_FLAVOR", "\"unpatched\"")
            manifestPlaceholders["appLabel"] = "Servo Browser Unpatched"
        }
        create("patched") {
            dimension = "engine"
            buildConfigField("String", "ENGINE_FLAVOR", "\"patched\"")
            manifestPlaceholders["appLabel"] = "Servo Browser"
        }
    }

    buildTypes {
        create("dev") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            isDebuggable = true
            isMinifyEnabled = false
            buildConfigField("boolean", "IS_DEV_BUILD", "true")
            matchingFallbacks += listOf("debug")
        }
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("boolean", "IS_DEV_BUILD", "false")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    onVariants { variant ->
        val label = when (variant.name) {
            "unpatchedDev" -> "Servo Browser (Unpatched Dev)"
            "patchedDev" -> "Servo Browser (Patched Dev)"
            "unpatchedRelease" -> "Servo Browser (Unpatched)"
            else -> "Servo Browser"
        }
        variant.manifestPlaceholders.put("appLabel", label)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":engine-api"))
    implementation(project(":engine-service"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    testImplementation(libs.junit)
}
