// epubkit 模块：Android library（Java only），minSdk 26（java.time 原生可用，无需 desugaring）
plugins {
    id("com.android.library")
}

android {
    namespace = "io.github.mcank845.epubkit"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        targetSdk = 35
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    // vendored epubime (fun.lzwi.epubime) 只依赖 jsoup
    implementation("org.jsoup:jsoup:1.19.1")
    // vendored 源码里用了 @SuppressFBWarnings（spotbugs 注解，仅编译期）
    compileOnly("com.github.spotbugs:spotbugs-annotations:4.7.3")

    // JVM 单测（结构 / 元数据 / href / 错误码）
    testImplementation("junit:junit:4.13.2")

    // 渲染 / 分页 / 图片单测（Robolectric 提供真实 android.text.Html / StaticLayout / Bitmap）
    // 注：conscrypt 原生库只有 x86_64 构建；测试类用 @ConscryptMode(OFF) 跳过加载
    testImplementation("org.robolectric:robolectric:4.12.2")
}
