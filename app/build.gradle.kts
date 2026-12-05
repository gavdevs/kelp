plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.light.sdk)
}

android {
    compileSdk = 36

    signingConfigs {
        // Light's shared development key is required for local SDK-built APKs.
        create("lightsdkDev") {
            storeFile = rootProject.file(
                providers.gradleProperty("kelp.sdkPath").getOrElse("../light-sdk"),
            ).resolve("sdk/keys/lightsdk-dev.jks")
            storePassword = "android"
            keyAlias = "lightsdk-dev"
            keyPassword = "android"
            enableV3Signing = true
            enableV4Signing = true
        }
        // GitHub Releases are signed with a dedicated release key supplied via
        // environment (keystore decoded from Actions secrets in CI).
        if (!providers.environmentVariable("TIDE_RELEASE_KEYSTORE").getOrElse("").isBlank()) {
            create("release") {
                storeFile = file(providers.environmentVariable("TIDE_RELEASE_KEYSTORE").get())
                storePassword = providers.environmentVariable("TIDE_RELEASE_STORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("TIDE_RELEASE_KEY_ALIAS")
                    .getOrElse("tide-release")
                keyPassword = providers.environmentVariable("TIDE_RELEASE_KEY_PASSWORD").get()
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    val hasReleaseKey = !providers.environmentVariable("TIDE_RELEASE_KEYSTORE")
        .getOrElse("")
        .isBlank()

    defaultConfig {
        minSdk = 34
        targetSdk = 36
        manifestPlaceholders["sdkVersion"] = property("sdkVersion") as String
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("lightsdkDev")
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = if (hasReleaseKey) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("lightsdkDev")
            }
        }
    }

    lint {
        warningsAsErrors = false
        error += "RestrictedApi"
    }

    packaging {
        resources {
            // Legacy jar indexes and version manifests from the SDK server's
            // Netty/ktor stack; nothing reads them at runtime.
            excludes += "META-INF/INDEX.LIST"
            pickFirsts += "META-INF/io.netty.versions.properties"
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
    implementation(project(":protocol"))
    implementation(libs.sdk.client) {
        exclude(group = "com.google.mlkit")
        exclude(group = "androidx.camera")
        exclude(group = "com.google.crypto.tink", module = "tink")
    }
    implementation(libs.kotlinx.coroutines)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)

    // Merge the unrestricted server into the single tool APK without putting
    // server or official TIDAL SDK types on the app's compile classpath.
    debugRuntimeOnly(project(":server"))
    releaseRuntimeOnly(project(":server"))
}
