// 阅读器 App 模块（全原生 Java）
plugins {
    id("com.android.application")
}

android {
    namespace = "com.example.newbiechen.ireader"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.mcank845.reader"
        // pdfkit / epubkit 模块 minSdk=26（java.time 原生），app 需 ≥26
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            // Tomato 是被 ProcessBuilder 执行的独立可执行文件（不是 dlopen 的库），
            // 必须解压到 nativeLibraryDir 才能 new File(...).exists() → 启动子进程。
            // AGP 8 默认 extractNativeLibs=false，libtomato.so 不会落盘 → ERR_CONNECTION_REFUSED。
            useLegacyPackaging = true
        }
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    implementation(fileTree("libs"))

    implementation("androidx.appcompat:appcompat:1.3.0")
    implementation("com.google.android.material:material:1.3.0")
    implementation("androidx.constraintlayout:constraintlayout:2.0.4")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.2")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.4.0")

    /** 图片请求库 */
    implementation("com.github.bumptech.glide:glide:4.12.0")

    /** JSON（CollBookBean 的 @SerializedName 注解） */
    implementation("com.google.code.gson:gson:2.10.1")

    // View 注入（ButterKnife，Java 注解处理）

    // RxJava
    implementation("io.reactivex.rxjava3:rxjava:3.1.5")
    implementation("io.reactivex.rxjava3:rxandroid:3.0.0")

    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.0.0")

    // 引擎模块
    implementation(project(":pdfkit"))
    implementation(project(":epubkit"))
}
