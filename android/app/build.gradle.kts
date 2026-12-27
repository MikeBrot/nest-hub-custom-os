import java.io.ByteArrayOutputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

fun resolveGitCommitSha(): String {
    return try {
        val out = ByteArrayOutputStream()
        exec {
            commandLine("git", "rev-parse", "HEAD")
            standardOutput = out
            isIgnoreExitValue = true
        }
        out.toString().trim().ifEmpty { "unknown" }
    } catch (_: Exception) {
        "unknown"
    }
}

val gitCommitSha = resolveGitCommitSha()

android {
    namespace = "de.mikebrot.nesthubos"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.mikebrot.nesthubos"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "1.9.1"

        buildConfigField("String", "GIT_COMMIT_SHA", "\"$gitCommitSha\"")
        buildConfigField("String", "REPO_OWNER", "\"MikeBrot\"")
        buildConfigField("String", "REPO_NAME", "\"nest-hub-custom-os\"")
        buildConfigField("String", "REPO_BRANCH", "\"main\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Sign with debug key by default so the APK is immediately installable on devices.
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ""
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
