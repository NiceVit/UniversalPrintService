plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ---- Release signing: everything comes from environment variables (set by GitHub Actions)
// or from -P Gradle properties. Nothing is stored in the repository.
fun cfg(name: String): String? =
    System.getenv(name)?.takeIf { it.isNotBlank() } ?: (findProperty(name) as String?)?.takeIf { it.isNotBlank() }

val ksFile: String? = cfg("KEYSTORE_FILE")
val ksPassword: String? = cfg("KEYSTORE_PASSWORD")
val ksAlias: String? = cfg("KEY_ALIAS")
val ksKeyPassword: String? = cfg("KEY_PASSWORD")
val hasSigning = ksFile != null && file(ksFile).exists() &&
    ksPassword != null && ksAlias != null && ksKeyPassword != null

if (!hasSigning) {
    logger.warn("Release signing is NOT configured (KEYSTORE_FILE/KEYSTORE_PASSWORD/KEY_ALIAS/KEY_PASSWORD): release APK will be unsigned.")
}

android {
    namespace = "dev.universalprint.service"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "dev.universalprint.service"
        minSdk = 24
        targetSdk = 36
        versionCode = cfg("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = cfg("VERSION_NAME") ?: "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += listOf("-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        if (hasSigning) {
            create("release") {
                storeFile = file(ksFile!!)
                storePassword = ksPassword
                keyAlias = ksAlias
                keyPassword = ksKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false // keep JNI names intact
            signingConfig = if (hasSigning) signingConfigs.getByName("release") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}
