plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The Play upload key is private and never committed: it comes from the environment or Gradle properties.
fun secret(name: String): String? = (findProperty(name) as String?) ?: System.getenv(name)
val uploadKeystore = secret("UPLOAD_KEYSTORE_FILE")

android {
    // Code lives under this package; the installed app's id (below) is separate and permanent once on Play.
    namespace = "com.androidremote"
    compileSdk = 36

    defaultConfig {
        applicationId = (findProperty("appId") as String?) ?: "io.github.dolujic80.androidremote"
        minSdk = 26
        targetSdk = 36
        versionCode = 13
        versionName = "1.12"
    }

    signingConfigs {
        // Shared, non-secret key so every build (local or CI) can update an
        // already-installed copy. Replace with your own key for distribution.
        create("shared") {
            storeFile = file("androidremote-shared.keystore")
            storePassword = "androidremote"
            keyAlias = "androidremote"
            keyPassword = "androidremote"
        }
        if (uploadKeystore != null) {
            create("upload") {
                storeFile = file(uploadKeystore)
                storePassword = secret("UPLOAD_KEYSTORE_PASSWORD")
                keyAlias = secret("UPLOAD_KEY_ALIAS") ?: "upload"
                keyPassword = secret("UPLOAD_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // With the private upload key available the build is signed for Play; otherwise the shared key keeps
            // local and CI builds working.
            signingConfig = signingConfigs.getByName(if (uploadKeystore != null) "upload" else "shared")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
    }
}

// A bundle for Google Play must be signed with the private upload key, never with the shared public one.
tasks.configureEach {
    if (name == "bundleRelease") {
        doFirst {
            check(uploadKeystore != null) {
                "bundleRelease needs the Play upload key: set UPLOAD_KEYSTORE_FILE, UPLOAD_KEYSTORE_PASSWORD, " +
                    "UPLOAD_KEY_PASSWORD and UPLOAD_KEY_ALIAS (see play/CI_TAJNE.md)."
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
    testImplementation("junit:junit:4.13.2")
}
