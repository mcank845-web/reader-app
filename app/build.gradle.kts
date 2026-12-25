plugins {
    id("com.android.application")
}

val devDebugEnabled: Boolean = providers.gradleProperty("devDebug").orNull == "true"
val devDebugJavaDir = file("src/devDebug/java")
val devDebugManifest = file("src/devDebug/AndroidManifest.xml")

android {
    namespace = "io.github.mcank845.reader"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.mcank845.reader"
        minSdk = 26
        targetSdk = 35
        versionCode = 20
        versionName = "1.12.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    sourceSets {
        getByName("main") {
            // Removable local debug module: only compiled when -PdevDebug=true AND dir exists.
            if (devDebugEnabled && devDebugJavaDir.exists()) {
                java.srcDir(devDebugJavaDir)
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Unsigned release APK as required; signing is performed by the requester.
        }
        getByName("debug") {
            isDebuggable = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            // Required so libtomato.so is extracted into nativeLibraryDir and executable.
            useLegacyPackaging = true
        }
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    lint {
        abortOnError = false
    }
}

androidComponents {
    onVariants { variant ->
        if (devDebugEnabled && devDebugManifest.exists()) {
            variant.sources.manifests.addStaticManifestFile("src/devDebug/AndroidManifest.xml")
        }
    }
}

configurations.all {
    resolutionStrategy {
        force(
            "org.jetbrains.kotlin:kotlin-stdlib:1.8.22",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.8.22",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.8.22"
        )
    }
}

dependencies {
    implementation(project(":epubkit"))
    implementation(project(":pdfkit"))

    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core:1.13.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.google.android.material:material:1.12.0")

    testImplementation("junit:junit:4.13.2")
}
